package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ExecutionModeDrainSnapshot;
import com.cmagent.core.domain.PlatformSettingOverride;
import com.cmagent.core.domain.PlatformSettingsState;
import com.cmagent.core.domain.WorkspaceImportLimits;
import com.cmagent.core.repository.PlatformSettingRepository;
import com.cmagent.core.repository.PlatformSettingsVersionConflictException;
import com.cmagent.core.repository.RuntimeExecutionModeRepository;
import com.cmagent.core.runtime.SkillArtifactStorage;
import com.cmagent.core.runtime.WorkspaceImportStorage;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.AgentScopeRuntimeProperties;
import com.cmagent.server.config.AgentScopeStudioProperties;
import com.cmagent.server.config.ApprovalExpiryProperties;
import com.cmagent.server.config.ClientProjectProperties;
import com.cmagent.server.config.CmAgentPersistenceProperties;
import com.cmagent.server.config.LocalClientProperties;
import com.cmagent.server.config.LocalProjectCommandProperties;
import com.cmagent.server.config.LocalProjectProperties;
import com.cmagent.server.config.ModelCatalogDiscoveryProperties;
import com.cmagent.server.config.ModelCredentialProperties;
import com.cmagent.server.config.SkillProperties;
import com.cmagent.server.config.WorkspaceContextProperties;
import com.cmagent.server.mcp.McpServerProperties;
import com.cmagent.server.runtime.http.HttpToolProperties;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.service.PlatformSettingsModels.CategoryView;
import com.cmagent.server.service.PlatformSettingsModels.ExecutionModeDiagnosticView;
import com.cmagent.server.service.PlatformSettingsModels.PlatformSettingsView;
import com.cmagent.server.service.PlatformSettingsModels.SecurityReadinessView;
import com.cmagent.server.service.PlatformSettingsModels.SettingApplyMode;
import com.cmagent.server.service.PlatformSettingsModels.SettingItemView;
import com.cmagent.server.service.PlatformSettingsModels.SettingValueType;
import com.cmagent.server.service.PlatformSettingsModels.UpdateCommand;
import com.cmagent.starter.CmAgentProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 平台系统配置一期编排服务：管理白名单热生效运行策略的校验、持久化覆盖、多实例同步与脱敏只读诊断。
 *
 * <p>核心安全与生命周期契约：</p>
 * <ul>
 *     <li>配置生效优先级为：硬编码安全上限 &gt; 严格 Profile 禁令 &gt; 持久化白名单热覆盖 &gt; 部署 YAML/环境变量 &gt; 默认值；</li>
 *     <li>严格生产 Profile（{@code production}/{@code prod}/{@code supabase}）下强制拒绝开启明文 HTTP 等降级项，
 *         即使数据库中存在历史残留覆盖也会在启动加载与刷新时被忽略并告警；</li>
 *     <li>写路径与严格审计 {@link AuditAppender} 协同：JDBC 模式共处同一短事务，审计失败自动回滚配置表修改且不写入内存；
 *         memory 模式先完成审计写入再更新内存仓储与属性对象；</li>
 *     <li>绝不在任何返回值、审计摘要或诊断日志中输出密钥、密码、完整 JDBC URL 或宿主机绝对路径。</li>
 * </ul>
 */
@Service
public class PlatformSettingsService implements SmartInitializingSingleton {

    /** 读取系统配置及脱敏运行诊断所需的平台级权限码。 */
    public static final String READ_PERMISSION = "settings:read";
    /** 在线修改白名单热生效系统配置及恢复部署默认值所需的平台级权限码。 */
    public static final String WRITE_PERMISSION = "settings:write";

    private static final Logger log = LoggerFactory.getLogger(PlatformSettingsService.class);
    private static final Set<String> STRICT_PROFILES = Set.of("production", "prod", "supabase");
    private static final Pattern RESOURCE_EXTENSION_PATTERN = Pattern.compile("\\.[A-Za-z0-9_-]{1,16}");
    private static final Pattern SANDBOX_HOST_PATTERN = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9.:-]{0,252}");
    private static final int MAX_LIST_ENTRIES = 128;
    private static final int MAX_LIST_ITEM_LENGTH = 255;

    private static final List<CategoryView> CATEGORIES = List.of(
            new CategoryView("runtime", "运行时与审批",
                    "在线热调整 AgentScope 模型/工具超时、重试、HIGH 审批与过期扫描批次；核查全库执行策略排空状态。"),
            new CategoryView("outbound", "出站网络与发现",
                    "在线热管理动态 HTTP 工具与模型目录发现的协议开关、精确主机白名单、超时与响应上限。"),
            new CategoryView("mcp", "MCP 服务发布",
                    "在线热维护 MCP Origin/Host 白名单；端点总开关与路径由启动期 Servlet 装配（只读诊断）。"),
            new CategoryView("skills", "技能与脚本沙箱",
                    "在线热调节技能容量与运行预算、扩展名、沙箱超时与远程目标白名单及产物保留期；镜像、主密钥与卷路径仅只读诊断。"),
            new CategoryView("workspace", "工作区与本机导入",
                    "在线热维护参考资料与本机导入的文件/字节预算、配额与 TTL；私有根路径与导入密文卷仅只读诊断。"),
            new CategoryView("clients", "本机客户端与项目",
                    "在线热调整配对与项目任务的 TTL/超时；开关、节点身份、状态卷与命令工具链仅只读诊断。"),
            new CategoryView("baseline", "部署与持久化基线",
                    "服务启动期绑定的 Profile、端口/监听地址、JDBC 状态、运行时装配与日志防泄露保护（只读诊断）。"),
            new CategoryView("security", "安全密钥与认证",
                    "展示 JWT、Bootstrap 管理员及独立 AES-256 主密钥的脱敏就绪状态；根密钥绝不在页面回显或修改。")
    );

    private final Environment environment;
    private final PlatformSettingRepository repository;
    private final AuditAppender auditAppender;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final RuntimeExecutionModeRepository executionModeRepository;

    private final CmAgentProperties cmAgentProperties;
    private final CmAgentPersistenceProperties persistenceProperties;
    private final BootstrapAdminProperties bootstrapAdminProperties;
    private final ModelCredentialProperties modelCredentialProperties;
    private final AgentScopeRuntimeProperties agentScopeRuntimeProperties;
    private final AgentScopeStudioProperties agentScopeStudioProperties;
    private final ApprovalExpiryProperties approvalExpiryProperties;
    private final HttpToolProperties httpToolProperties;
    private final ModelCatalogDiscoveryProperties modelCatalogDiscoveryProperties;
    private final McpServerProperties mcpServerProperties;
    private final SkillProperties skillProperties;
    private final WorkspaceContextProperties workspaceContextProperties;
    private final LocalClientProperties localClientProperties;
    private final LocalProjectProperties localProjectProperties;
    private final LocalProjectCommandProperties localProjectCommandProperties;
    private final ClientProjectProperties clientProjectProperties;
    private final ObjectProvider<WorkspaceImportStorage> workspaceImportStorageProvider;
    private final ObjectProvider<SkillArtifactStorage> skillArtifactStorageProvider;

    /** 串行化初始化基线捕获、多实例刷新与配置写操作，防止并发覆盖与中间态泄露。 */
    private final Object syncLock = new Object();
    /** 有序白名单热生效配置定义表，键为完整 Spring 属性路径。 */
    private final Map<String, HotSettingDescriptor> hotDescriptors = new LinkedHashMap<>();
    /** 启动阶段捕获的不可变部署基线值，用于计算覆盖状态与恢复部署默认值。 */
    private final Map<String, Object> baselineValues = new LinkedHashMap<>();
    private volatile long appliedVersion = -1L;
    private volatile boolean initialized = false;

    public PlatformSettingsService(
            Environment environment,
            PlatformSettingRepository repository,
            AuditAppender auditAppender,
            ObjectMapper objectMapper,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<RuntimeExecutionModeRepository> executionModeRepositoryProvider,
            ObjectProvider<CmAgentProperties> cmAgentPropertiesProvider,
            CmAgentPersistenceProperties persistenceProperties,
            BootstrapAdminProperties bootstrapAdminProperties,
            ObjectProvider<ModelCredentialProperties> modelCredentialPropertiesProvider,
            ObjectProvider<AgentScopeRuntimeProperties> agentScopeRuntimePropertiesProvider,
            ObjectProvider<AgentScopeStudioProperties> agentScopeStudioPropertiesProvider,
            ApprovalExpiryProperties approvalExpiryProperties,
            HttpToolProperties httpToolProperties,
            ModelCatalogDiscoveryProperties modelCatalogDiscoveryProperties,
            ObjectProvider<McpServerProperties> mcpServerPropertiesProvider,
            SkillProperties skillProperties,
            WorkspaceContextProperties workspaceContextProperties,
            LocalClientProperties localClientProperties,
            LocalProjectProperties localProjectProperties,
            ObjectProvider<LocalProjectCommandProperties> localProjectCommandPropertiesProvider,
            ClientProjectProperties clientProjectProperties,
            ObjectProvider<WorkspaceImportStorage> workspaceImportStorageProvider,
            ObjectProvider<SkillArtifactStorage> skillArtifactStorageProvider
    ) {
        this.environment = Objects.requireNonNull(environment, "environment 不能为空");
        this.repository = Objects.requireNonNull(repository, "repository 不能为空");
        this.auditAppender = Objects.requireNonNull(auditAppender, "auditAppender 不能为空");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper 不能为空");
        this.clock = Clock.systemUTC();
        this.transactionTemplate = transactionTemplateProvider.getIfAvailable();
        this.executionModeRepository = executionModeRepositoryProvider.getIfAvailable();
        this.cmAgentProperties = cmAgentPropertiesProvider.getIfAvailable(CmAgentProperties::new);
        this.persistenceProperties = Objects.requireNonNull(persistenceProperties, "persistenceProperties 不能为空");
        this.bootstrapAdminProperties = Objects.requireNonNull(bootstrapAdminProperties, "bootstrapAdminProperties 不能为空");
        this.modelCredentialProperties = modelCredentialPropertiesProvider.getIfAvailable();
        this.agentScopeRuntimeProperties = agentScopeRuntimePropertiesProvider.getIfAvailable();
        this.agentScopeStudioProperties = agentScopeStudioPropertiesProvider.getIfAvailable();
        this.approvalExpiryProperties = Objects.requireNonNull(approvalExpiryProperties, "approvalExpiryProperties 不能为空");
        this.httpToolProperties = Objects.requireNonNull(httpToolProperties, "httpToolProperties 不能为空");
        this.modelCatalogDiscoveryProperties = Objects.requireNonNull(modelCatalogDiscoveryProperties, "modelCatalogDiscoveryProperties 不能为空");
        this.mcpServerProperties = mcpServerPropertiesProvider.getIfAvailable();
        this.skillProperties = Objects.requireNonNull(skillProperties, "skillProperties 不能为空");
        this.workspaceContextProperties = Objects.requireNonNull(workspaceContextProperties, "workspaceContextProperties 不能为空");
        this.localClientProperties = Objects.requireNonNull(localClientProperties, "localClientProperties 不能为空");
        this.localProjectProperties = Objects.requireNonNull(localProjectProperties, "localProjectProperties 不能为空");
        this.localProjectCommandProperties = localProjectCommandPropertiesProvider.getIfAvailable();
        this.clientProjectProperties = Objects.requireNonNull(clientProjectProperties, "clientProjectProperties 不能为空");
        this.workspaceImportStorageProvider = Objects.requireNonNull(workspaceImportStorageProvider, "workspaceImportStorageProvider 不能为空");
        this.skillArtifactStorageProvider = Objects.requireNonNull(skillArtifactStorageProvider, "skillArtifactStorageProvider 不能为空");
        registerHotDescriptors();
    }

    @Override
    public void afterSingletonsInstantiated() {
        ensureInitialized();
    }

    /**
     * 确保部署基线已捕获并将持久化仓储中已有的合法热覆盖同步到运行时属性对象。
     */
    public void ensureInitialized() {
        if (initialized) {
            return;
        }
        synchronized (syncLock) {
            if (initialized) {
                return;
            }
            for (HotSettingDescriptor descriptor : hotDescriptors.values()) {
                baselineValues.put(descriptor.key(), copyValue(descriptor.readCurrent()));
            }
            PlatformSettingsState state = repository.loadState();
            applyStateToPropertiesLocked(state);
            appliedVersion = state.version();
            initialized = true;
            if (!state.overrides().isEmpty()) {
                log.info("已加载平台热生效系统配置覆盖。version={}, overrideCount={}",
                        state.version(), state.overrides().size());
            }
        }
    }

    /**
     * 读取当前平台系统配置完整视图（包含脱敏基线诊断、排空计数、热配置有效值与覆盖状态）。
     *
     * <p>读前会检查持久化仓储版本号，若多实例部署下其他节点已提交更新，本节点会自动同步最新覆盖。</p>
     *
     * @param writable 当前认证主体是否拥有 {@code settings:write} 权限
     * @return 面向 V3 系统配置页的不可变完整视图
     */
    public PlatformSettingsView getView(boolean writable) {
        ensureInitialized();
        PlatformSettingsState state;
        synchronized (syncLock) {
            long latestVersion = repository.currentVersion();
            state = repository.loadState();
            if (latestVersion != appliedVersion || state.version() != appliedVersion) {
                applyStateToPropertiesLocked(state);
                appliedVersion = state.version();
            }
            return buildViewLocked(state, writable);
        }
    }

    /**
     * 校验并在严格审计保护下提交一批热生效配置变更或恢复部署默认值。
     *
     * @param principal 已认证且已通过 {@code settings:write} 权限检查的可信主体
     * @param command 批量更新与恢复默认命令
     * @return 更新生效后的最新平台系统配置视图
     * @throws PlatformSettingsException 当键未知、值越界、违反交叉约束、命中严格生产门禁或版本冲突时抛出
     */
    public PlatformSettingsView updateSettings(PrincipalRef principal, UpdateCommand command) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(command, "command 不能为空");
        ensureInitialized();

        String reason = validateReason(command.reason());
        if (command.expectedVersion() < 0) {
            throw invalid("配置条件版本号必须是非负整数");
        }
        if (command.updates().isEmpty() && command.resetKeys().isEmpty()) {
            throw invalid("请至少提交一项配置变更或恢复默认项");
        }

        boolean strict = isStrictProfile();
        synchronized (syncLock) {
            // 先拉取权威快照确保交叉校验基于最新全量有效状态。
            PlatformSettingsState currentState = repository.loadState();
            if (currentState.version() != appliedVersion) {
                applyStateToPropertiesLocked(currentState);
                appliedVersion = currentState.version();
            }
            if (currentState.version() != command.expectedVersion()) {
                throw new PlatformSettingsException(HttpStatus.CONFLICT, ApiErrorCode.SYSTEM_SETTINGS_CONFLICT,
                        "系统配置版本已变化，请刷新页面核对最新配置后再保存");
            }

            for (String resetKey : command.resetKeys()) {
                if (command.updates().containsKey(resetKey)) {
                    throw invalid("同一配置项不能同时提交更新与恢复默认：" + resetKey);
                }
            }

            Map<String, Object> candidateEffective = new LinkedHashMap<>();
            for (HotSettingDescriptor descriptor : hotDescriptors.values()) {
                candidateEffective.put(descriptor.key(), copyValue(descriptor.readCurrent()));
            }

            Map<String, String> upserts = new LinkedHashMap<>();
            Set<String> resets = new LinkedHashSet<>();

            for (String resetKey : command.resetKeys()) {
                HotSettingDescriptor descriptor = requireEditableDescriptor(resetKey);
                Object baseline = copyValue(baselineValues.get(resetKey));
                if (strict && descriptor.prodForbiddenWhenTrue() && Boolean.TRUE.equals(baseline)) {
                    throw new PlatformSettingsException(HttpStatus.FORBIDDEN,
                            ApiErrorCode.SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE,
                            "当前严格生产 Profile 门禁禁止开启 " + resetKey);
                }
                candidateEffective.put(resetKey, baseline);
                resets.add(resetKey);
            }

            for (Map.Entry<String, Object> entry : command.updates().entrySet()) {
                String key = entry.getKey();
                HotSettingDescriptor descriptor = requireEditableDescriptor(key);
                Object parsed = parseAndValidateSingle(descriptor, entry.getValue(), strict);
                candidateEffective.put(key, parsed);
                Object baseline = baselineValues.get(key);
                if (Objects.equals(parsed, baseline)) {
                    // 若新值与部署基线完全一致，则清理覆盖记录使状态自然回归“未覆盖”。
                    resets.add(key);
                } else {
                    upserts.put(key, serializeJson(parsed));
                }
            }

            validateCrossConstraints(candidateEffective);

            Instant now = clock.instant();
            String auditSummary = buildAuditSummary(command.expectedVersion(), upserts.keySet(), resets, reason);
            PlatformSettingsState persisted;
            try {
                if (transactionTemplate != null) {
                    // JDBC 模式下配置落库与严格审计共享同一短事务，审计失败自动回滚配置表修改。
                    persisted = transactionTemplate.execute(status -> {
                        PlatformSettingsState saved = repository.applyChanges(
                                command.expectedVersion(), upserts, resets, principal.principalId(), now);
                        auditAppender.appendControlled(principal.tenantId(), principal.principalId(),
                                "SETTINGS_UPDATE", "PLATFORM_SETTINGS", "global", "SUCCEEDED", auditSummary);
                        return saved;
                    });
                } else {
                    // memory 模式无数据库事务：先完成严格审计再写入内存仓储，确保审计失败不改变运行态。
                    if (repository.currentVersion() != command.expectedVersion()) {
                        throw new PlatformSettingsVersionConflictException(
                                command.expectedVersion(), repository.currentVersion());
                    }
                    auditAppender.appendControlled(principal.tenantId(), principal.principalId(),
                            "SETTINGS_UPDATE", "PLATFORM_SETTINGS", "global", "SUCCEEDED", auditSummary);
                    persisted = repository.applyChanges(
                            command.expectedVersion(), upserts, resets, principal.principalId(), now);
                }
            } catch (PlatformSettingsVersionConflictException conflict) {
                throw new PlatformSettingsException(HttpStatus.CONFLICT, ApiErrorCode.SYSTEM_SETTINGS_CONFLICT,
                        conflict.getMessage());
            }

            applyStateToPropertiesLocked(persisted);
            appliedVersion = persisted.version();
            log.info("平台热生效系统配置更新完成。version={}, actor={}, updatedKeys={}, resetKeys={}",
                    persisted.version(), principal.principalId(), upserts.keySet(), resets);
            return buildViewLocked(persisted, true);
        }
    }

    /**
     * 判断当前运行环境是否激活了严格生产 Profile。
     *
     * @return 激活 {@code production}、{@code prod} 或 {@code supabase} 时返回 {@code true}
     */
    public boolean isStrictProfile() {
        return Arrays.stream(environment.getActiveProfiles())
                .map(profile -> profile.toLowerCase(Locale.ROOT))
                .anyMatch(STRICT_PROFILES::contains);
    }

    private void registerHotDescriptors() {
        // 1. 运行时与审批（AgentScope 仅在装配了 AgentScopeRuntimeProperties 时可编辑）
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.agentscope.model-timeout", "runtime", "单次模型调用超时",
                "控制每次上游 LLM 推理阶段的最长等待时间；新发起的 Run 即时生效，在途 Run 维持原快照。",
                1L, 600L, "正整数：1 – 600 秒",
                () -> agentScopeRuntimeProperties != null, "当前未启用 AgentScope 真实运行时（cm-agent.agentscope.enabled=false）",
                () -> agentScopeRuntimeProperties != null
                        ? agentScopeRuntimeProperties.getModelTimeout()
                        : environment.getProperty("cm-agent.agentscope.model-timeout", Duration.class, Duration.ofSeconds(60)),
                d -> agentScopeRuntimeProperties.setModelTimeout(d)
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.agentscope.tool-timeout", "runtime", "AgentScope 工具执行超时",
                "单次受治理工具执行预算；启用技能沙箱时应大于沙箱超时。",
                1L, 300L, "正整数：1 – 300 秒（建议大于沙箱超时）",
                () -> agentScopeRuntimeProperties != null, "当前未启用 AgentScope 真实运行时（cm-agent.agentscope.enabled=false）",
                () -> agentScopeRuntimeProperties != null
                        ? agentScopeRuntimeProperties.getToolTimeout()
                        : environment.getProperty("cm-agent.agentscope.tool-timeout", Duration.class, Duration.ofSeconds(30)),
                d -> agentScopeRuntimeProperties.setToolTimeout(d)
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.agentscope.model-max-attempts", "runtime", "模型最大尝试次数",
                "上游模型瞬时故障时的最大调用尝试次数；工具固定单次尝试不重试。",
                "次", 1, 5, "硬限制：1 – 5 次",
                () -> agentScopeRuntimeProperties != null, "当前未启用 AgentScope 真实运行时（cm-agent.agentscope.enabled=false）",
                () -> agentScopeRuntimeProperties != null
                        ? agentScopeRuntimeProperties.getModelMaxAttempts()
                        : environment.getProperty("cm-agent.agentscope.model-max-attempts", Integer.class, 2),
                v -> agentScopeRuntimeProperties.setModelMaxAttempts(v)
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.agentscope.permission-enabled", "runtime", "启用 HIGH 风险工具逐调用审批",
                "开启后持久化会话中的 HIGH 工具进入待审批状态，无会话调用显式拒绝；在途 Run 维持原策略。",
                "本地项目开发能力开启时建议保持开启", false,
                () -> agentScopeRuntimeProperties != null, "当前未启用 AgentScope 真实运行时（cm-agent.agentscope.enabled=false）",
                () -> agentScopeRuntimeProperties != null
                        ? agentScopeRuntimeProperties.isPermissionEnabled()
                        : environment.getProperty("cm-agent.agentscope.permission-enabled", Boolean.class, false),
                v -> agentScopeRuntimeProperties.setPermissionEnabled(v)
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.agentscope.approval-ttl", "runtime", "审批请求与检查点有效期",
                "超过有效期的待审批请求将由扫描器标记 EXPIRED 并清理加密检查点。",
                1L, 1440L, "硬限制：1 分钟 – 1440 分钟（24 小时）",
                () -> agentScopeRuntimeProperties != null, "当前未启用 AgentScope 真实运行时（cm-agent.agentscope.enabled=false）",
                () -> agentScopeRuntimeProperties != null
                        ? agentScopeRuntimeProperties.getApprovalTtl()
                        : environment.getProperty("cm-agent.agentscope.approval-ttl", Duration.class, Duration.ofMinutes(15)),
                d -> agentScopeRuntimeProperties.setApprovalTtl(d)
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.approval-expiry.enabled", "runtime", "审批主动过期扫描开关",
                "独立于审批开关；关闭新审批后仍建议保持开启以收口历史待审批项。",
                "即时控制下一轮定时扫描是否执行", false,
                () -> true, "",
                approvalExpiryProperties::isEnabled,
                approvalExpiryProperties::setEnabled
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.approval-expiry.batch-size", "runtime", "过期扫描单批处理上限",
                "每轮主动过期扫描最多处理的审批条数，防止长事务阻塞。",
                "条/批", 1, 100, "硬限制：1 – 100 条/批",
                () -> true, "",
                approvalExpiryProperties::getBatchSize,
                approvalExpiryProperties::setBatchSize
        ));

        // 2. 出站网络与发现
        register(HotSettingDescriptor.bool(
                "cm-agent.http-tools.enabled", "outbound", "允许动态 HTTP 工具出站执行",
                "总开关；关闭后所有动态 HTTP 工具出站调用将立即被治理网关拒绝。",
                "开启后仍须在主机白名单中显式放行目标域名", false,
                () -> true, "",
                httpToolProperties::isEnabled,
                httpToolProperties::setEnabled
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.http-tools.allow-http", "outbound", "允许动态 HTTP 工具使用明文 HTTP",
                "仅用于受控开发联调；严格生产 Profile 强制锁定为关闭并仅允许 HTTPS。",
                "production/prod/supabase 强制锁定关闭", true,
                () -> true, "",
                httpToolProperties::isAllowHttp,
                httpToolProperties::setAllowHttp
        ));
        register(HotSettingDescriptor.stringList(
                "cm-agent.http-tools.allowed-hosts", "outbound", "动态 HTTP 工具目标主机白名单",
                "精确主机名白名单（为空时拒绝所有出站请求）；每跳重定向均复核 DNS 与内网防 SSRF 边界。",
                "精确主机名或受控前缀域名，每行一项，最多 128 项",
                () -> true, "",
                () -> List.copyOf(httpToolProperties.getAllowedHosts()),
                list -> httpToolProperties.setAllowedHosts(new LinkedHashSet<>(list)),
                this::validateHostList
        ));
        register(HotSettingDescriptor.durationMillis(
                "cm-agent.http-tools.min-timeout", "outbound", "单 HTTP 工具最小超时下限",
                "限制动态 HTTP 工具配置及执行的最小超时时间。",
                100L, 30_000L, "硬限制：100 – 30000 毫秒且不能大于最大超时",
                () -> true, "",
                httpToolProperties::getMinTimeout,
                httpToolProperties::setMinTimeout
        ));
        register(HotSettingDescriptor.durationMillis(
                "cm-agent.http-tools.max-timeout", "outbound", "单 HTTP 工具最大总超时",
                "单次调用的 Secret 解析、HTTP 请求与同源重定向共用该总时限。",
                100L, 30_000L, "硬限制：100 – 30000 毫秒且不小于最小超时",
                () -> true, "",
                httpToolProperties::getMaxTimeout,
                httpToolProperties::setMaxTimeout
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.http-tools.max-response-bytes", "outbound", "HTTP 响应体大小上限",
                "脱敏前后均受该上限约束，超出后返回固定受控失败。",
                1L, 262_144L, "硬上限：1 B – 256 KB（262,144 字节）",
                () -> true, "",
                httpToolProperties::getMaxResponseBytes,
                httpToolProperties::setMaxResponseBytes
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.http-tools.max-redirects", "outbound", "最大同源重定向次数",
                "允许跟随同源重定向的最大跳数；每跳重新校验协议、主机与 DNS 解析安全地址。",
                "次", 0, 3, "硬限制：0 – 3 次",
                () -> true, "",
                httpToolProperties::getMaxRedirects,
                httpToolProperties::setMaxRedirects
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.model-catalog-discovery.allow-http", "outbound", "模型目录发现允许明文 HTTP",
                "默认仅 HTTPS；生产环境强制关闭，避免明文传输模型 API Key。",
                "production/prod/supabase 强制锁定关闭", true,
                () -> true, "",
                modelCatalogDiscoveryProperties::isAllowHttp,
                modelCatalogDiscoveryProperties::setAllowHttp
        ));
        register(HotSettingDescriptor.stringList(
                "cm-agent.model-catalog-discovery.allowed-hosts", "outbound", "模型目录发现主机白名单",
                "控制台「获取模型列表」与「测试连接」允许访问的供应商精确域名；自建兼容网关须显式加入。",
                "精确主机名列表，不跟随重定向，最多 128 项",
                () -> true, "",
                () -> List.copyOf(modelCatalogDiscoveryProperties.getAllowedHosts()),
                list -> modelCatalogDiscoveryProperties.setAllowedHosts(new LinkedHashSet<>(list)),
                this::validateHostList
        ));
        register(HotSettingDescriptor.durationMillis(
                "cm-agent.model-catalog-discovery.timeout", "outbound", "模型目录发现超时",
                "单次供应商 /models 目录获取与连通性测试的超时时间。",
                100L, 30_000L, "硬限制：100 – 30000 毫秒",
                () -> true, "",
                modelCatalogDiscoveryProperties::getTimeout,
                modelCatalogDiscoveryProperties::setTimeout
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.model-catalog-discovery.max-response-bytes", "outbound", "模型目录响应大小上限",
                "供应商 /models 返回 JSON 体积上限，超出返回受控失败。",
                1L, 262_144L, "硬上限：1 B – 256 KB（262,144 字节）",
                () -> true, "",
                modelCatalogDiscoveryProperties::getMaxResponseBytes,
                modelCatalogDiscoveryProperties::setMaxResponseBytes
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.model-catalog-discovery.max-models", "outbound", "目录返回模型数量上限",
                "单次去重排序后返回给控制台下拉候选的最大模型条数。",
                "个", 1, 500, "硬限制：1 – 500 个",
                () -> true, "",
                modelCatalogDiscoveryProperties::getMaxModels,
                modelCatalogDiscoveryProperties::setMaxModels
        ));

        // 3. MCP 服务发布（仅在启动期启用 MCP 时允许在线热调白名单）
        register(HotSettingDescriptor.stringList(
                "cm-agent.mcp.allowed-origins", "mcp", "MCP 允许的 Origin 白名单",
                "校验 MCP Streamable HTTP 请求 Origin 头；MCP 启用时列表不可为空。",
                "精确 Origin（如 https://client.example.com），不含逗号与换行",
                () -> mcpServerProperties != null && mcpServerProperties.isEnabled(),
                "当前未在部署期启用 MCP 端点（cm-agent.mcp.enabled=false）",
                () -> mcpServerProperties != null
                        ? mcpServerProperties.getAllowedOrigins()
                        : readListProperty("cm-agent.mcp.allowed-origins"),
                list -> mcpServerProperties.setAllowedOrigins(list),
                this::validateMcpHeaderList
        ));
        register(HotSettingDescriptor.stringList(
                "cm-agent.mcp.allowed-hosts", "mcp", "MCP 允许的 Host 白名单",
                "防止 Host 头伪造，校验 MCP 请求 HTTP Host 精确匹配；MCP 启用时列表不可为空。",
                "精确 Host[:port] 列表，不含逗号与换行",
                () -> mcpServerProperties != null && mcpServerProperties.isEnabled(),
                "当前未在部署期启用 MCP 端点（cm-agent.mcp.enabled=false）",
                () -> mcpServerProperties != null
                        ? mcpServerProperties.getAllowedHosts()
                        : readListProperty("cm-agent.mcp.allowed-hosts"),
                list -> mcpServerProperties.setAllowedHosts(list),
                this::validateMcpHeaderList
        ));

        // 4. 技能与脚本沙箱
        register(HotSettingDescriptor.bool(
                "cm-agent.skills.enabled", "skills", "启用技能管理写入能力",
                "控制是否允许导入、升级、启停和绑定技能；关闭后保留历史读取与解绑，便于受控停写。",
                "支持在线停写与恢复", false,
                () -> true, "",
                skillProperties::isEnabled,
                skillProperties::setEnabled
        ));
        register(HotSettingDescriptor.stringList(
                "cm-agent.skills.allowed-resource-types", "skills", "Skill ZIP 允许的文本资源扩展名",
                "ZIP 包内除 SKILL.md 外允许导入的文本扩展名；沙箱启用时系统自动追加 .py。",
                "非空，每项必须以点号开头（如 .md、.txt、.json）",
                () -> true, "",
                skillProperties::getConfiguredAllowedResourceTypes,
                skillProperties::setAllowedResourceTypes,
                this::validateResourceExtensions
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-zip-bytes", "skills", "Skill ZIP 上传大小上限",
                "上传压缩包大小上限；扩大时需同时核对 spring.servlet.multipart 上限。",
                1L, 16L * 1024 * 1024, "硬上限：1 B – 16 MB（16,777,216 字节）",
                () -> true, "",
                skillProperties::getMaxZipBytes,
                skillProperties::setMaxZipBytes
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-expanded-bytes", "skills", "Skill 解压文本总量上限",
                "单次导入 ZIP 全部文本文件解压后的累计大小上限。",
                1L, 4L * 1024 * 1024, "硬上限：1 B – 4 MB（4,194,304 字节）",
                () -> true, "",
                skillProperties::getMaxExpandedBytes,
                skillProperties::setMaxExpandedBytes
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.skills.max-files", "skills", "Skill ZIP 普通文件数上限",
                "单个技能包内允许包含的最大普通文件数量。",
                "个", 1, 512, "硬限制：1 – 512 个",
                () -> true, "",
                skillProperties::getMaxFiles,
                skillProperties::setMaxFiles
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-instruction-bytes", "skills", "SKILL.md 正文大小上限",
                "技能入口文件 SKILL.md 的最大 UTF-8 体积。",
                1L, 32L * 1024, "硬上限：1 B – 32 KB（32,768 字节）",
                () -> true, "",
                skillProperties::getMaxInstructionBytes,
                skillProperties::setMaxInstructionBytes
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-resource-bytes", "skills", "单个技能资源大小上限",
                "导入时单个辅助文本资源文件的大小上限。",
                1L, 1024L * 1024, "硬上限：1 B – 1 MB（1,048,576 字节）",
                () -> true, "",
                skillProperties::getMaxResourceBytes,
                skillProperties::setMaxResourceBytes
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.skills.max-path-length", "skills", "技能资源相对路径长度上限",
                "技能包内资源相对路径允许的最大字符数。",
                "字符", 1, 240, "硬限制：1 – 240 字符",
                () -> true, "",
                skillProperties::getMaxPathLength,
                skillProperties::setMaxPathLength
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.skills.max-bound-skills", "skills", "单 Agent 绑定技能数上限",
                "单个 Agent 最多可绑定的技能数量。",
                "个", 1, 20, "硬限制：1 – 20 个",
                () -> true, "",
                skillProperties::getMaxBoundSkills,
                skillProperties::setMaxBoundSkills
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-run-bytes", "skills", "单 Run 固定技能快照大小上限",
                "单次运行冻结技能指令与元数据快照的总大小上限。",
                1L, 8L * 1024 * 1024, "硬上限：1 B – 8 MB（8,388,608 字节）",
                () -> true, "",
                skillProperties::getMaxRunBytes,
                skillProperties::setMaxRunBytes
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.skills.max-load-attempts", "skills", "单 Run 技能读取/准备次数上限",
                "单次 Run 累计读取技能资源与沙箱资源准备的总尝试上限，超限返回 413。",
                "次", 1, 32, "硬限制：1 – 32 次",
                () -> true, "",
                skillProperties::getMaxLoadAttempts,
                skillProperties::setMaxLoadAttempts
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.max-loaded-bytes", "skills", "单 Run 累计加载与沙箱准备大小预算",
                "单次 Run 向模型交付原文及沙箱准备资源的累计大小预算。",
                1L, 16L * 1024 * 1024, "硬上限：1 B – 16 MB（16,777,216 字节）",
                () -> true, "",
                skillProperties::getMaxLoadedBytes,
                skillProperties::setMaxLoadedBytes
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.skills.sandbox.timeout", "skills", "技能沙箱单次执行超时",
                "容器启动、stdin 输入与脚本执行总预算；应小于 AgentScope 工具超时。",
                1L, 20L, "硬限制：1 – 20 秒",
                () -> true, "",
                () -> skillProperties.getSandbox().getTimeout(),
                d -> skillProperties.getSandbox().setTimeout(d)
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.sandbox.max-input-bytes", "skills", "技能沙箱 stdin 大小上限",
                "模型传递给 Python 脚本标准输入的最大 UTF-8 体积。",
                1L, 32L * 1024, "硬上限：1 B – 32 KB（32,768 字节）",
                () -> true, "",
                () -> skillProperties.getSandbox().getMaxInputBytes(),
                v -> skillProperties.getSandbox().setMaxInputBytes(v)
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.skills.sandbox.max-output-bytes", "skills", "技能沙箱 stdout/stderr 大小上限",
                "单次脚本执行标准输出与错误输出合计最大体积。",
                1L, 32L * 1024, "硬上限：1 B – 32 KB（32,768 字节）",
                () -> true, "",
                () -> skillProperties.getSandbox().getMaxOutputBytes(),
                v -> skillProperties.getSandbox().setMaxOutputBytes(v)
        ));
        register(HotSettingDescriptor.stringList(
                "cm-agent.skills.sandbox.allowed-targets", "skills", "远程沙箱主机白名单 (host:port)",
                "租户在「技能管理 → 沙箱端点」配置的远程 Docker 地址必须精确命中此列表；空列表拒绝全部远程端点。",
                "精确 host:port 格式（如 sandbox.internal:22），不接受通配符或 CIDR",
                () -> true, "",
                () -> skillProperties.getSandbox().getAllowedTargets(),
                list -> skillProperties.getSandbox().setAllowedTargets(list),
                this::validateSandboxTargets
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.skills.sandbox.artifacts.retention", "skills", "技能文件产物保留期限",
                "沙箱收集并发布的文件产物有效期，到期由清理任务物理回收。",
                1L, 30L * 24L * 60L, "硬限制：1 分钟 – 43,200 分钟（30 天）",
                () -> true, "",
                () -> skillProperties.getSandbox().getArtifacts().getRetention(),
                d -> skillProperties.getSandbox().getArtifacts().setRetention(d)
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.skills.sandbox.artifacts.collection-timeout", "skills", "技能文件产物收集超时",
                "容器退出前回传 /workspace/output 产物的额外预算，不延长原脚本超时。",
                1L, 5L, "硬限制：1 – 5 秒",
                () -> true, "",
                () -> skillProperties.getSandbox().getArtifacts().getCollectionTimeout(),
                d -> skillProperties.getSandbox().getArtifacts().setCollectionTimeout(d)
        ));

        // 5. 工作区与本机导入（所有硬上限直接引用 WorkspaceImportLimits 常量，与领域层及数据库约束保持单一真相）
        register(HotSettingDescriptor.integer(
                "cm-agent.workspace-context.max-files", "workspace", "单次 Run 最大参考文件数",
                "同时约束服务器登记参考资料与本机导入资料的单次注入文件数量。",
                "个", 1, WorkspaceImportLimits.MAX_FILES, "硬限制：1 – 16 个",
                () -> true, "",
                workspaceContextProperties::getMaxFiles,
                workspaceContextProperties::setMaxFiles
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.workspace-context.max-file-bytes", "workspace", "单个参考文件大小上限",
                "只读 UTF-8 参考文本单文件最大体积。",
                1L, WorkspaceImportLimits.MAX_FILE_BYTES, "硬上限：1 B – 256 KB（262,144 字节），须 ≤ 累计上限",
                () -> true, "",
                workspaceContextProperties::getMaxFileBytes,
                workspaceContextProperties::setMaxFileBytes
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.workspace-context.max-total-bytes", "workspace", "单次 Run 参考资料累计大小上限",
                "防止注入过多参考文本挤占模型上下文窗口；请结合所配模型的上下文长度合理设定。",
                1L, WorkspaceImportLimits.MAX_TOTAL_BYTES, "硬上限：1 B – 512 KB（524,288 字节），须 ≥ 单文件上限",
                () -> true, "",
                workspaceContextProperties::getMaxTotalBytes,
                workspaceContextProperties::setMaxTotalBytes
        ));
        register(HotSettingDescriptor.durationMillis(
                "cm-agent.workspace-context.read-timeout", "workspace", "参考文件读取协作超时",
                "本地只读参考文件读取与 Windows ACL 核验的协作超时预算。",
                10L, WorkspaceContextProperties.MAX_READ_TIMEOUT.toMillis(), "硬限制：10 – 10,000 毫秒（10 秒）",
                () -> true, "",
                workspaceContextProperties::getReadTimeout,
                workspaceContextProperties::setReadTimeout
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.workspace-context.imports.enabled", "workspace", "允许本机只读资料上传导入",
                "仅当顶层工作区启用且私有加密导入卷已就绪时允许开启；关闭后保留既有查询、撤销与清理。",
                "前置条件：顶层工作区已启用且私有导入存储已装配", false,
                () -> workspaceContextProperties.isEnabled() && workspaceImportStorageProvider.getIfAvailable() != null,
                "顶层参考工作区未启用或私有导入存储卷未在部署期装配",
                () -> workspaceContextProperties.getImports().isEnabled(),
                v -> workspaceContextProperties.getImports().setEnabled(v)
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.workspace-context.imports.max-imports-per-owner", "workspace", "单主体导入批次配额",
                "单主体跨 Agent 未完成物理清理的导入批次数上限。",
                "批", 1, WorkspaceImportLimits.MAX_OWNER_IMPORTS, "硬限制：1 – 128，须 ≤ 租户批次配额",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getMaxImportsPerOwner(),
                v -> workspaceContextProperties.getImports().setMaxImportsPerOwner(v)
        ));
        register(HotSettingDescriptor.integer(
                "cm-agent.workspace-context.imports.max-imports-per-tenant", "workspace", "单租户导入批次配额",
                "单租户未完成物理清理的导入批次总数上限。",
                "批", 1, WorkspaceImportLimits.MAX_TENANT_IMPORTS, "硬限制：1 – 1,024，须 ≥ 主体批次配额",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getMaxImportsPerTenant(),
                v -> workspaceContextProperties.getImports().setMaxImportsPerTenant(v)
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.workspace-context.imports.max-bytes-per-owner", "workspace", "单主体导入明文大小配额",
                "单主体未物理清理的导入明文累计大小上限。",
                1L, WorkspaceImportLimits.MAX_OWNER_BYTES, "硬上限：1 B – 16 MB（16,777,216 字节），须 ≥ 单次 Run 累计上限且 ≤ 租户配额",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getMaxBytesPerOwner(),
                v -> workspaceContextProperties.getImports().setMaxBytesPerOwner(v)
        ));
        register(HotSettingDescriptor.dataSizeBytes(
                "cm-agent.workspace-context.imports.max-bytes-per-tenant", "workspace", "单租户导入明文大小配额",
                "单租户未物理清理的导入明文累计大小上限。",
                1L, WorkspaceImportLimits.MAX_TENANT_BYTES, "硬上限：1 B – 256 MB（268,435,456 字节），须 ≥ 主体配额",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getMaxBytesPerTenant(),
                v -> workspaceContextProperties.getImports().setMaxBytesPerTenant(v)
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.workspace-context.imports.draft-ttl", "workspace", "本机导入草稿有效期",
                "DRAFT 批次完成上传的最长窗口，不随分片上传续期。",
                1L, WorkspaceImportLimits.MAX_DRAFT_TTL.toMinutes(), "硬限制：1 – 60 分钟（1 小时）",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getDraftTtl(),
                d -> workspaceContextProperties.getImports().setDraftTtl(d)
        ));
        register(HotSettingDescriptor.durationDays(
                "cm-agent.workspace-context.imports.ready-ttl", "workspace", "本机导入就绪资料有效期",
                "导入完成进入 READY 状态后的固定保留天数。",
                1L, WorkspaceImportLimits.MAX_READY_TTL.toDays(), "硬限制：1 – 90 天",
                () -> true, "",
                () -> workspaceContextProperties.getImports().getReadyTtl(),
                d -> workspaceContextProperties.getImports().setReadyTtl(d)
        ));

        // 6. 本机客户端与项目
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.local-client.pairing-ttl", "clients", "客户端配对确认有效期",
                "浏览器确认新设备配对码的最长有效窗口。",
                1L, 30L, "硬限制：1 – 30 分钟",
                () -> true, "",
                localClientProperties::getPairingTtl,
                localClientProperties::setPairingTtl
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.local-client.challenge-ttl", "clients", "客户端签名挑战有效期",
                "每次签到签名的单次挑战令牌有效窗口。",
                1L, 120L, "硬限制：1 – 120 秒（2 分钟）",
                () -> true, "",
                localClientProperties::getChallengeTtl,
                localClientProperties::setChallengeTtl
        ));
        register(HotSettingDescriptor.durationHours(
                "cm-agent.local-client.run-grant-ttl", "clients", "客户端单轮运行授权最长有效期",
                "单轮 Run 绑定配对设备的授权上限，运行结束仍由 Run 状态复核。",
                1L, 24L, "硬限制：1 – 24 小时",
                () -> true, "",
                localClientProperties::getRunGrantTtl,
                localClientProperties::setRunGrantTtl
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.local-client.operation-timeout", "clients", "本机客户端操作等待超时",
                "Server 等待配对客户端执行并回报操作结果的最长时限。",
                1L, 300L, "硬限制：1 – 300 秒（5 分钟）",
                () -> true, "",
                localClientProperties::getOperationTimeout,
                localClientProperties::setOperationTimeout
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.local-projects.selection-ttl", "clients", "本地项目选目录票据有效期",
                "原生目录选择票据的一次性有效期，轮询不续期。",
                1L, 5L, "硬限制：1 – 5 分钟",
                () -> true, "",
                localProjectProperties::getSelectionTtl,
                localProjectProperties::setSelectionTtl
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.local-projects.expose-tool-trace-payload", "clients", "本地项目工具调用轨迹展示入参与返回值",
                "控制是否在工具调用轨迹中展示本地项目工具的入参与返回 JSON（默认开启，仍经基础敏感凭据脱敏与 12,000 字符截断）；关闭后折叠为受保护占位提示。",
                "支持随时在线热切换开启或关闭", false,
                () -> true, "",
                localProjectProperties::isExposeToolTracePayload,
                localProjectProperties::setExposeToolTracePayload
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.client-projects.selection-ttl", "clients", "设备项目根目录确认有效期",
                "用户在配对设备端确认项目根目录的最长时限。",
                1L, 5L, "硬限制：1 – 5 分钟",
                () -> true, "",
                clientProjectProperties::getSelectionTtl,
                clientProjectProperties::setSelectionTtl
        ));
        register(HotSettingDescriptor.bool(
                "cm-agent.client-projects.expose-tool-trace-payload", "clients", "设备项目工具调用轨迹展示入参与返回值",
                "控制是否在工具调用轨迹中展示设备项目工具的入参与返回 JSON（默认开启，仍经基础敏感凭据脱敏与 12,000 字符截断）；关闭后折叠为受保护占位提示。",
                "支持随时在线热切换开启或关闭", false,
                () -> true, "",
                clientProjectProperties::isExposeToolTracePayload,
                clientProjectProperties::setExposeToolTracePayload
        ));
        register(HotSettingDescriptor.durationSeconds(
                "cm-agent.client-projects.query-ttl", "clients", "设备项目只读查询任务超时",
                "项目级文件列表、预览或搜索等只读设备任务的完成时限。",
                1L, 120L, "硬限制：1 – 120 秒（2 分钟）",
                () -> true, "",
                clientProjectProperties::getQueryTtl,
                clientProjectProperties::setQueryTtl
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.client-projects.status-retention", "clients", "设备项目任务状态保留期",
                "供浏览器轮询确认的短时设备任务状态保留时间。",
                1L, 60L, "硬限制：1 – 60 分钟（1 小时）",
                () -> true, "",
                clientProjectProperties::getStatusRetention,
                clientProjectProperties::setStatusRetention
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.client-projects.command-task-ttl", "clients", "设备项目命令任务期限",
                "单条设备端命令计划、启动、状态和停止任务的领取/完成期限。",
                1L, 40L, "硬限制：1 – 40 分钟",
                () -> true, "",
                clientProjectProperties::getCommandTaskTtl,
                clientProjectProperties::setCommandTaskTtl
        ));
        register(HotSettingDescriptor.durationMinutes(
                "cm-agent.client-projects.command-barrier-timeout", "clients", "设备项目命令收敛屏障超时",
                "模型回答结束后等待已派发设备命令收敛的独立屏障期限。",
                1L, 30L, "硬限制：1 – 30 分钟",
                () -> true, "",
                clientProjectProperties::getCommandBarrierTimeout,
                clientProjectProperties::setCommandBarrierTimeout
        ));
    }

    private void register(HotSettingDescriptor descriptor) {
        hotDescriptors.put(descriptor.key(), descriptor);
    }

    private void applyStateToPropertiesLocked(PlatformSettingsState state) {
        boolean strict = isStrictProfile();
        // 先还原至部署基线，保证已清除的覆盖项与多实例同步后均能准确回到部署值。
        for (HotSettingDescriptor descriptor : hotDescriptors.values()) {
            if (!descriptor.available().get()) {
                continue;
            }
            Object baseline = baselineValues.get(descriptor.key());
            if (baseline != null) {
                descriptor.applyValue(copyValue(baseline));
            }
        }
        for (PlatformSettingOverride override : state.overrides().values()) {
            HotSettingDescriptor descriptor = hotDescriptors.get(override.settingKey());
            if (descriptor == null || !descriptor.available().get()) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(override.valueJson());
                Object parsed = parseFromJsonNode(descriptor, node, strict);
                descriptor.applyValue(parsed);
            } catch (JsonProcessingException | RuntimeException failure) {
                // 历史残留覆盖若违反当前更严格的 Profile 门禁或已不合法，保守忽略并保留安全基线。
                log.warn("已跳过不符合当前安全门禁或格式失效的历史配置覆盖。settingKey={}, reason={}",
                        override.settingKey(), failure.getMessage());
            }
        }
    }

    private PlatformSettingsView buildViewLocked(PlatformSettingsState state, boolean writable) {
        boolean strict = isStrictProfile();
        List<String> activeProfiles = List.of(environment.getActiveProfiles());
        List<SettingItemView> items = new ArrayList<>();
        int overriddenCount = 0;
        int hotEditableCount = 0;

        for (HotSettingDescriptor descriptor : hotDescriptors.values()) {
            boolean moduleReady = descriptor.available().get();
            boolean prodLocked = strict && descriptor.prodForbiddenWhenTrue();
            boolean canEdit = writable && moduleReady && !prodLocked;
            if (moduleReady && !prodLocked) {
                hotEditableCount++;
            }
            PlatformSettingOverride override = state.overrides().get(descriptor.key());
            Object baseline = baselineValues.get(descriptor.key());
            Object effective = prodLocked ? Boolean.FALSE : copyValue(descriptor.readCurrent());
            boolean isOverridden = override != null && !Objects.equals(effective, baseline);
            if (isOverridden) {
                overriddenCount++;
            }
            String lockReason = "";
            SettingApplyMode mode = SettingApplyMode.HOT;
            if (prodLocked) {
                lockReason = "严格生产 Profile 门禁已强制锁定关闭";
            } else if (!moduleReady) {
                mode = SettingApplyMode.READONLY_DEPLOY;
                lockReason = descriptor.unavailableReason();
            } else if (!writable) {
                lockReason = "当前账号仅拥有 settings:read 只读权限";
            }
            items.add(new SettingItemView(
                    descriptor.key(),
                    descriptor.category(),
                    descriptor.label(),
                    descriptor.description(),
                    descriptor.valueType(),
                    mode,
                    canEdit,
                    prodLocked,
                    lockReason,
                    descriptor.unit(),
                    descriptor.minValue(),
                    descriptor.maxValue(),
                    descriptor.constraintText(),
                    baseline,
                    effective,
                    isOverridden,
                    isOverridden ? override.updatedBy() : null,
                    isOverridden ? override.updatedAt() : null
            ));
        }

        // 追加各分组的部署期与安全密钥脱敏只读诊断项
        items.addAll(buildReadonlyDiagnostics(strict, activeProfiles));

        ExecutionModeDiagnosticView executionModeView = buildExecutionModeView();
        SecurityReadinessView securityReadiness = buildSecurityReadinessView();
        String persistenceMode = persistenceProperties.getMode().name();
        String persistenceSummary = buildPersistenceSummary();

        return new PlatformSettingsView(
                state.version(),
                activeProfiles,
                strict,
                persistenceMode,
                persistenceSummary,
                writable,
                overriddenCount,
                hotEditableCount,
                state.updatedBy(),
                state.updatedAt(),
                executionModeView,
                securityReadiness,
                CATEGORIES,
                List.copyOf(items)
        );
    }

    private List<SettingItemView> buildReadonlyDiagnostics(boolean strict, List<String> activeProfiles) {
        List<SettingItemView> list = new ArrayList<>();

        // runtime 只读项
        list.add(readonlyItem("cm-agent.approval-expiry.interval", "runtime",
                "审批过期扫描轮询间隔",
                "每批处理结束后的等待间隔，由 Spring @Scheduled 在启动期固定绑定。",
                SettingApplyMode.READONLY_DEPLOY, "部署期配置 · 需修改 YAML 并重启",
                formatDuration(approvalExpiryProperties.getInterval()) + "（允许范围 1s – 1h）"));
        boolean studioEnabled = agentScopeStudioProperties != null && agentScopeStudioProperties.isEnabled();
        String studioSummary = studioEnabled
                ? "已启用（项目：" + agentScopeStudioProperties.getProject() + "，Run：" + agentScopeStudioProperties.getRunName() + "）"
                : (strict ? "已禁用（生产 Profile 强制锁定关闭）" : "关闭（开发期本地调试可于部署配置显式开启）");
        list.add(readonlyItem("cm-agent.agentscope.studio.*", "runtime",
                "AgentScope Studio 本地调试集成",
                "AgentScope 2.0.2 进程级静态全局 Hook，一个 JVM 仅初始化一次；严格生产环境强制禁止。",
                SettingApplyMode.READONLY_DEPLOY, "部署期配置 · 生产环境严禁开启", studioSummary));

        // outbound 只读项
        list.add(readonlyItem("cm-agent.http-tools.secrets", "outbound",
                "动态 HTTP 工具 Secret 引用映射状态",
                "仅展示外部 SecretProvider 已登记的引用条目数，绝不回显任何 Secret 明文值。",
                SettingApplyMode.READONLY_SECRET, "安全红线 · 仅部署 SecretProvider 注入",
                "已登记静态引用：" + httpToolProperties.getSecrets().size() + " 项（明文永不回显）"));

        // mcp 只读项
        boolean mcpEnabled = mcpServerProperties != null && mcpServerProperties.isEnabled();
        String mcpEndpoint = mcpServerProperties != null
                ? mcpServerProperties.getEndpoint()
                : environment.getProperty("cm-agent.mcp.endpoint", "/mcp");
        list.add(readonlyItem("cm-agent.mcp.enabled / endpoint", "mcp",
                "MCP Streamable HTTP 端点装配状态",
                "由启动期 ServletRegistrationBean 决定是否注册及挂载路径；端点仍受 JWT 与 tool:mcp:invoke 保护。",
                SettingApplyMode.READONLY_DEPLOY, "部署期配置 · 需重启变更",
                (mcpEnabled ? "已启用" : "未启用") + " · 路径：" + mcpEndpoint));

        // skills 只读项
        var sandbox = skillProperties.getSandbox();
        String connMode = sandbox.getConnection().getMode();
        String sandboxSummary = (sandbox.isEnabled() ? "已启用" : "未启用")
                + " · 后端：" + sandbox.getBackend()
                + " · 镜像：" + sandbox.getImage()
                + " · 单实例并发上限：" + sandbox.getMaxConcurrent()
                + " · 部署默认连接：" + (connMode == null || connMode.isBlank() ? "兼容本机环境" : connMode + "（宿主凭据路径已脱敏）");
        list.add(readonlyItem("cm-agent.skills.sandbox.enabled / image / runtime / connection", "skills",
                "沙箱启停、可信镜像与部署默认连接",
                "包含预拉取可信镜像、OCI Runtime 及宿主 Secret 文件路径，严禁通过 Web 表单提交。",
                SettingApplyMode.READONLY_SECRET, "安全红线 + 部署期配置", sandboxSummary));
        var artifacts = sandbox.getArtifacts();
        boolean skillArtifactStorageReady = skillArtifactStorageProvider.getIfAvailable() != null;
        String artifactsSummary = (artifacts.isEnabled() ? "已启用" : "未启用")
                + " · 存储后端：" + artifacts.getStorage()
                + " · 单文件/租户上限：" + formatDataSize(artifacts.getMaxFileBytes())
                + " / " + formatDataSize(artifacts.getMaxStoredBytesPerTenant())
                + " · 清理周期：" + formatDuration(artifacts.getCleanupInterval())
                + " · 存储卷：" + (skillArtifactStorageReady ? "已就绪（路径已脱敏）" : "未装配");
        list.add(readonlyItem("cm-agent.skills.sandbox.artifacts.enabled / root-directory / cleanup-interval", "skills",
                "技能文件产物装配与加密持久卷状态",
                "私有持久卷与清理周期在启动期绑定，独立 AES-256 加密保护。",
                SettingApplyMode.READONLY_DEPLOY, "部署期配置 · 路径已脱敏", artifactsSummary));

        // workspace 只读项
        boolean workspaceImportStorageReady = workspaceImportStorageProvider.getIfAvailable() != null;
        String workspaceSummary = (workspaceContextProperties.isEnabled() ? "参考资料已启用" : "参考资料未启用")
                + " · 登记目录：" + workspaceContextProperties.getCatalog().size() + " 项"
                + " · 固定绑定：" + workspaceContextProperties.getBindings().size() + " 项"
                + " · 私有参考根：" + (isBlank(workspaceContextProperties.getRootDirectory()) ? "未配置" : "已配置（路径已脱敏）")
                + " · 导入密文卷：" + (workspaceImportStorageReady ? "已就绪（清理周期 " + formatDuration(workspaceContextProperties.getImports().getCleanupInterval()) + "）" : "未装配");
        list.add(readonlyItem("cm-agent.workspace-context.enabled / root-directory / catalog / imports.root-directory", "workspace",
                "参考资料私有根、登记目录与导入密文卷",
                "宿主机私有目录路径必须由部署者预先建立并限定私有 ACL，禁止通过 Web 提交。",
                SettingApplyMode.READONLY_SECRET, "安全红线 · 路径已脱敏", workspaceSummary));

        // clients 只读项
        list.add(readonlyItem("cm-agent.local-client.enabled / audience", "clients",
                "本机客户端通道开关与规范来源 (Audience)",
                "固定客户端签名校验的服务端规范来源，不能由请求 Host 头推断。",
                SettingApplyMode.READONLY_DEPLOY, "部署期配置 · 需重启变更",
                (localClientProperties.isEnabled() ? "已启用" : "未启用")
                        + " · Audience：" + (localClientProperties.isEnabled() ? localClientProperties.getAudience() : "未激活")));
        int toolchainCount = localProjectCommandProperties == null ? 0 : localProjectCommandProperties.getTools().size();
        String projectsSummary = "服务端本地项目：" + (localProjectProperties.isEnabled()
                ? "已启用（节点：" + localProjectProperties.getNodeId() + "，非回环：" + (localProjectProperties.isAllowNonLoopback() ? "允许" : "禁止")
                + "，工具链：" + toolchainCount + " 个，状态卷与可执行路径已脱敏）"
                : "未启用")
                + " · 配对设备项目：" + (clientProjectProperties.isEnabled() ? "已启用" : "未启用");
        list.add(readonlyItem("cm-agent.local-projects.* / client-projects.enabled", "clients",
                "本机/设备项目装配、节点身份与命令工具链",
                "含本机节点独占锁、私有状态卷与 .exe 命令工具链，严禁通过 Web 修改。",
                SettingApplyMode.READONLY_SECRET, "强安全红线 · 禁 Web 注册可执行文件", projectsSummary));

        // baseline 只读项
        list.add(readonlyItem("spring.profiles.active", "baseline",
                "激活运行 Profile",
                "决定严格生产安全门禁是否生效；生产 Profile 禁止混入 local/test/mysql/postgres。",
                SettingApplyMode.READONLY_DEPLOY, "仅启动参数或 CM_AGENT_PROFILE 决定",
                activeProfiles.isEmpty() ? "未指定" : String.join(", ", activeProfiles) + (strict ? "（严格生产模式）" : "（非严格模式）")));
        list.add(readonlyItem("server.port / server.address / forward-headers-strategy", "baseline",
                "HTTP 监听与代理转发策略",
                "嵌入式 Web 容器启动期绑定的监听地址、端口与反向代理转发头策略。",
                SettingApplyMode.READONLY_DEPLOY, "启动期容器绑定 · 需重启变更",
                "监听：" + environment.getProperty("server.address", "127.0.0.1") + ":"
                        + environment.getProperty("server.port", "8080")
                        + " · 转发头策略：" + environment.getProperty("server.forward-headers-strategy", "none")));
        list.add(readonlyItem("cm-agent.persistence.mode / jdbc.*", "baseline",
                "持久化模式与数据库连接状态",
                "生产 Profile 强制 JDBC；数据库账号、密码与完整 JDBC URL 永不回显。",
                SettingApplyMode.READONLY_SECRET, "不回显连接凭据与完整 JDBC URL", buildPersistenceSummary()));
        boolean agentScopeEnabled = agentScopeRuntimeProperties != null && agentScopeRuntimeProperties.isEnabled();
        boolean fakeEnabled = environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class,
                cmAgentProperties.isFakeRuntimeEnabled());
        list.add(readonlyItem("cm-agent.agentscope.enabled / fake-runtime-enabled / default-tenant-code", "baseline",
                "运行时装配与默认租户基线",
                "AgentScope 真实运行时与 Fake Runtime 严格互斥，在启动期由条件注解装配。",
                SettingApplyMode.READONLY_DEPLOY, "启动期条件装配",
                "AgentScope 真实运行时：" + (agentScopeEnabled ? "已启用" : "未启用")
                        + " · Fake Runtime：" + (fakeEnabled ? "已启用" : "关闭")
                        + " · 默认租户编码：" + cmAgentProperties.getDefaultTenantCode()));
        list.add(readonlyItem("logging.level.io.agentscope.*", "baseline",
                "敏感传输日志防泄露保护",
                "屏蔽 AgentScope 底层 HTTP 传输与原生 DashScope SSE 原文日志，防止 URL、凭据或正文外泄。",
                SettingApplyMode.READONLY_SECRET, "安全保护基线 · 禁止在生产放开原文日志",
                "JdkHttpTransport=" + environment.getProperty("logging.level.io.agentscope.core.model.transport.JdkHttpTransport", "默认")
                        + " · dashscope=" + environment.getProperty("logging.level.io.agentscope.extensions.model.dashscope", "默认")));

        // security 只读项（严格脱敏）
        boolean jwtConfigured = !isBlank(environment.getProperty("cm-agent.security.jwt-secret", ""));
        list.add(readonlyItem("cm-agent.security.jwt-secret", "security",
                "JWT HMAC 签名验证密钥",
                "用于签发与校验 Bearer JWT 及控制台会话 Cookie；生产须由外部身份系统或 Secret Manager 注入。",
                SettingApplyMode.READONLY_SECRET, "根信任凭据 · 永不回显或入库",
                jwtConfigured ? "已配置（密钥原文永不回显）" : "未配置"));
        boolean bootstrapEnabled = bootstrapAdminProperties.isBootstrapAdminEnabled();
        String bootstrapSummary = strict
                ? "已禁用（严格生产 Profile 强制禁止启用）"
                : (bootstrapEnabled
                ? "已启用（仅非生产联调 · 用户名：" + bootstrapAdminProperties.getBootstrapAdminUsername()
                + " · 附加配置权限：" + bootstrapAdminProperties.getBootstrapAdminSettingsPermissions() + " · 密码已脱敏）"
                : "未启用");
        list.add(readonlyItem("cm-agent.security.bootstrap-admin-*", "security",
                "Bootstrap 初始管理员状态",
                "仅限 local/test 非生产环境联调；生产环境由 ProfileSafetyValidator 强制拒绝启动。",
                SettingApplyMode.READONLY_SECRET, "生产强制关闭", bootstrapSummary));
        boolean publicApiDocs = environment.getProperty("cm-agent.security.public-api-docs-enabled", Boolean.class, true);
        list.add(readonlyItem("cm-agent.security.public-api-docs-enabled", "security",
                "OpenAPI / Swagger 公开访问状态",
                "由 SecurityFilterChain 在启动期装配，严格生产 Profile 始终强制关闭公开访问。",
                SettingApplyMode.READONLY_DEPLOY, "启动期安全过滤链装配",
                (!strict && publicApiDocs) ? "已开放（仅非生产环境）" : "已关闭（需认证或已收敛）"));
        list.add(readonlyItem("cm-agent.model-credentials.encryption-key", "security",
                "模型凭据与检查点 AES-256 主密钥",
                "加密保护数据库中的模型 API Key、运行检查点与本地项目根信封；不得写入数据库本身。",
                SettingApplyMode.READONLY_SECRET, "根信任密钥 · 仅环境变量/Secret 注入",
                isModelKeyReady() ? "已配置 · AES-256 校验通过" : "未配置或格式无效"));
        list.add(readonlyItem("cm-agent.skills.sandbox.encryption-key", "security",
                "沙箱端点凭据 AES-256 主密钥",
                "独立加密租户级远程 Docker SSH 私钥/密码与 TLS 客户端私钥，不与模型主密钥复用。",
                SettingApplyMode.READONLY_SECRET, "根信任密钥 · 更换需先重加密旧密文",
                isAes256Base64(skillProperties.getSandbox().getEncryptionKey()) ? "已配置 · AES-256 校验通过" : "未配置或格式无效"));
        boolean artifactKeyReady = isAes256Base64(skillProperties.getSandbox().getArtifacts().getEncryptionKey());
        boolean importKeyReady = isAes256Base64(workspaceContextProperties.getImports().getEncryptionKey());
        list.add(readonlyItem("cm-agent.skills.sandbox.artifacts / workspace-context.imports encryption-key", "security",
                "文件产物与本机导入独立 AES-256 主密钥",
                "分别保护技能文件产物加密卷与本机导入参考资料密文卷。",
                SettingApplyMode.READONLY_SECRET, "根信任密钥 · 仅部署 Secret 注入",
                "文件产物主密钥：" + (artifactKeyReady ? "已就绪" : "未配置")
                        + " · 本机导入主密钥：" + (importKeyReady ? "已就绪" : "未配置")));

        return list;
    }

    private SettingItemView readonlyItem(
            String key,
            String category,
            String label,
            String description,
            SettingApplyMode applyMode,
            String constraintText,
            String summaryValue
    ) {
        String lockReason = applyMode == SettingApplyMode.READONLY_SECRET
                ? "安全红线项仅支持只读脱敏诊断"
                : "部署期启动绑定项，请通过外部配置与重启调整";
        return new SettingItemView(
                key, category, label, description,
                SettingValueType.READONLY_TEXT, applyMode,
                false, false, lockReason,
                "", null, null, constraintText,
                summaryValue, summaryValue, false, null, null
        );
    }

    private ExecutionModeDiagnosticView buildExecutionModeView() {
        String configuredMode = agentScopeRuntimeProperties != null
                ? agentScopeRuntimeProperties.getExecutionMode()
                : environment.getProperty("cm-agent.agentscope.execution-mode", "react");
        if (executionModeRepository == null) {
            return new ExecutionModeDiagnosticView(configuredMode, configuredMode, false, false, -1L, -1L, -1L);
        }
        try {
            ExecutionModeDrainSnapshot snapshot = executionModeRepository.drainSnapshot();
            return new ExecutionModeDiagnosticView(
                    snapshot.currentMode(),
                    configuredMode,
                    snapshot.available(),
                    snapshot.isDrained(),
                    snapshot.nonTerminalRuns(),
                    snapshot.nonTerminalTrials(),
                    snapshot.checkpoints()
            );
        } catch (RuntimeException failure) {
            log.warn("读取执行模式排空诊断失败，降级返回不可用状态。reason={}", failure.getClass().getSimpleName());
            return new ExecutionModeDiagnosticView(configuredMode, configuredMode, false, false, -1L, -1L, -1L);
        }
    }

    private SecurityReadinessView buildSecurityReadinessView() {
        int ready = 0;
        if (!isBlank(environment.getProperty("cm-agent.security.jwt-secret", ""))) {
            ready++;
        }
        if (isModelKeyReady()) {
            ready++;
        }
        if (isAes256Base64(skillProperties.getSandbox().getEncryptionKey())) {
            ready++;
        }
        boolean storageKeysReady = isAes256Base64(skillProperties.getSandbox().getArtifacts().getEncryptionKey())
                && isAes256Base64(workspaceContextProperties.getImports().getEncryptionKey());
        if (storageKeysReady) {
            ready++;
        }
        return new SecurityReadinessView(ready, 4, true);
    }

    private String buildPersistenceSummary() {
        if (persistenceProperties.getMode() == CmAgentPersistenceProperties.Mode.MEMORY) {
            return "MEMORY 内存模式（仅限本地/测试，重启后在线配置覆盖将还原为部署基线）";
        }
        String driver = persistenceProperties.getJdbc().getDriverClassName().toLowerCase(Locale.ROOT);
        String dbKind = driver.contains("postgres") ? "PostgreSQL"
                : driver.contains("mysql") ? "MySQL"
                : "JDBC 数据库";
        return "JDBC 持久化（" + dbKind + " · 连接串与凭据已脱敏）";
    }

    private boolean isModelKeyReady() {
        if (modelCredentialProperties != null) {
            return isAes256Base64(modelCredentialProperties.getEncryptionKey());
        }
        return isAes256Base64(environment.getProperty("cm-agent.model-credentials.encryption-key", ""));
    }

    private static boolean isAes256Base64(String raw) {
        if (isBlank(raw)) {
            return false;
        }
        try {
            return Base64.getDecoder().decode(raw.trim()).length == 32;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private HotSettingDescriptor requireEditableDescriptor(String key) {
        if (isBlank(key)) {
            throw invalid("配置键不能为空");
        }
        HotSettingDescriptor descriptor = hotDescriptors.get(key.trim());
        if (descriptor == null) {
            throw invalid("配置项不支持在线修改或不存在：" + key);
        }
        if (!descriptor.available().get()) {
            throw invalid("配置项当前不可在线编辑（" + descriptor.unavailableReason() + "）：" + key);
        }
        return descriptor;
    }

    private Object parseAndValidateSingle(HotSettingDescriptor descriptor, Object rawValue, boolean strict) {
        if (rawValue == null) {
            throw invalid("配置项值不能为空，如需恢复默认值请通过 resetKeys 提交：" + descriptor.key());
        }
        JsonNode node = objectMapper.valueToTree(rawValue);
        return parseFromJsonNode(descriptor, node, strict);
    }

    private Object parseFromJsonNode(HotSettingDescriptor descriptor, JsonNode node, boolean strict) {
        if (node == null || node.isNull()) {
            throw invalid("配置项值不能为空：" + descriptor.key());
        }
        return switch (descriptor.valueType()) {
            case BOOLEAN -> {
                if (!node.isBoolean()) {
                    throw invalid("配置项 " + descriptor.key() + " 必须为布尔值");
                }
                boolean value = node.booleanValue();
                if (strict && descriptor.prodForbiddenWhenTrue() && value) {
                    throw new PlatformSettingsException(HttpStatus.FORBIDDEN,
                            ApiErrorCode.SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE,
                            "严格生产 Profile 安全门禁禁止开启 " + descriptor.key());
                }
                yield value;
            }
            case INTEGER -> {
                if (!node.isIntegralNumber() || !node.canConvertToInt()) {
                    throw invalid("配置项 " + descriptor.key() + " 必须为整数");
                }
                int value = node.intValue();
                checkRange(descriptor, value);
                yield value;
            }
            case LONG, DATA_SIZE_BYTES, DURATION_MILLIS, DURATION_SECONDS, DURATION_MINUTES, DURATION_HOURS, DURATION_DAYS -> {
                if (!node.isIntegralNumber() || !node.canConvertToLong()) {
                    throw invalid("配置项 " + descriptor.key() + " 必须为整数");
                }
                long value = node.longValue();
                checkRange(descriptor, value);
                yield value;
            }
            case STRING_LIST -> {
                if (!node.isArray()) {
                    throw invalid("配置项 " + descriptor.key() + " 必须为字符串数组");
                }
                if (node.size() > MAX_LIST_ENTRIES) {
                    throw invalid("配置项 " + descriptor.key() + " 列表数量不能超过 " + MAX_LIST_ENTRIES);
                }
                LinkedHashSet<String> normalized = new LinkedHashSet<>();
                for (JsonNode element : node) {
                    if (!element.isTextual()) {
                        throw invalid("配置项 " + descriptor.key() + " 的列表项必须为字符串");
                    }
                    String trimmed = element.textValue().trim();
                    if (trimmed.isEmpty() || trimmed.length() > MAX_LIST_ITEM_LENGTH || containsControl(trimmed)) {
                        throw invalid("配置项 " + descriptor.key() + " 包含空白、超长或非法控制字符项");
                    }
                    normalized.add(trimmed);
                }
                List<String> list = List.copyOf(normalized);
                if (descriptor.listValidator() != null) {
                    descriptor.listValidator().accept(list);
                }
                yield list;
            }
            case READONLY_TEXT -> throw invalid("只读诊断项不允许修改：" + descriptor.key());
        };
    }

    private void checkRange(HotSettingDescriptor descriptor, long value) {
        if ((descriptor.minValue() != null && value < descriptor.minValue())
                || (descriptor.maxValue() != null && value > descriptor.maxValue())) {
            throw invalid("配置项 " + descriptor.key() + " 超出允许范围 ["
                    + descriptor.minValue() + ", " + descriptor.maxValue() + "]");
        }
    }

    private void validateCrossConstraints(Map<String, Object> candidate) {
        long httpMin = asLong(candidate.get("cm-agent.http-tools.min-timeout"));
        long httpMax = asLong(candidate.get("cm-agent.http-tools.max-timeout"));
        if (httpMin > httpMax) {
            throw invalid("HTTP 工具最小超时不能大于最大超时");
        }
        int wsFiles = asInt(candidate.get("cm-agent.workspace-context.max-files"));
        int wsFileBytes = asInt(candidate.get("cm-agent.workspace-context.max-file-bytes"));
        int wsTotalBytes = asInt(candidate.get("cm-agent.workspace-context.max-total-bytes"));
        if (wsFileBytes > wsTotalBytes) {
            throw invalid("参考资料单文件字节上限不能大于单次 Run 累计字节上限");
        }
        int impOwnerCount = asInt(candidate.get("cm-agent.workspace-context.imports.max-imports-per-owner"));
        int impTenantCount = asInt(candidate.get("cm-agent.workspace-context.imports.max-imports-per-tenant"));
        if (impOwnerCount > impTenantCount) {
            throw invalid("单主体导入批次配额不能大于单租户导入批次配额");
        }
        long impOwnerBytes = asLong(candidate.get("cm-agent.workspace-context.imports.max-bytes-per-owner"));
        long impTenantBytes = asLong(candidate.get("cm-agent.workspace-context.imports.max-bytes-per-tenant"));
        if (impOwnerBytes < wsTotalBytes) {
            throw invalid("单主体导入字节配额不能小于单次 Run 参考资料累计字节上限");
        }
        if (impOwnerBytes > impTenantBytes) {
            throw invalid("单主体导入字节配额不能大于单租户导入字节配额");
        }
        long impDraftMinutes = asLong(candidate.get("cm-agent.workspace-context.imports.draft-ttl"));
        long impReadyDays = asLong(candidate.get("cm-agent.workspace-context.imports.ready-ttl"));
        // 统一以领域不变量兜底校验，确保热更新写入的配置组合绝不会在运行期构造 WorkspaceImportLimits 时失败。
        try {
            new WorkspaceImportLimits(
                    wsFiles,
                    wsFileBytes,
                    wsTotalBytes,
                    impOwnerCount,
                    impTenantCount,
                    impOwnerBytes,
                    impTenantBytes,
                    Duration.ofMinutes(impDraftMinutes),
                    Duration.ofDays(impReadyDays)
            );
        } catch (IllegalArgumentException violation) {
            throw invalid("工作区与本机导入配置组合违反领域硬上限约束");
        }
        if (Boolean.TRUE.equals(candidate.get("cm-agent.workspace-context.imports.enabled"))
                && (!workspaceContextProperties.isEnabled() || workspaceImportStorageProvider.getIfAvailable() == null)) {
            throw invalid("启用本机导入前必须在部署期启用参考工作区并配置独立加密持久卷");
        }
        if (mcpServerProperties != null && mcpServerProperties.isEnabled()) {
            List<?> origins = (List<?>) candidate.get("cm-agent.mcp.allowed-origins");
            List<?> hosts = (List<?>) candidate.get("cm-agent.mcp.allowed-hosts");
            if (origins == null || origins.isEmpty()) {
                throw invalid("MCP 已启用时 cm-agent.mcp.allowed-origins 不能为空");
            }
            if (hosts == null || hosts.isEmpty()) {
                throw invalid("MCP 已启用时 cm-agent.mcp.allowed-hosts 不能为空");
            }
        }
    }

    private void validateHostList(List<String> hosts) {
        for (String host : hosts) {
            if (host.contains(",") || host.contains(" ") || host.contains("/") || host.contains("://")
                    || "*".equals(host)) {
                throw invalid("主机白名单项格式不合法，禁止协议前缀、路径或纯通配符：" + host);
            }
        }
    }

    private void validateMcpHeaderList(List<String> values) {
        for (String value : values) {
            if (value.contains(",") || value.contains("\r") || value.contains("\n")) {
                throw invalid("MCP 白名单项不能包含逗号或换行符");
            }
        }
    }

    private void validateResourceExtensions(List<String> extensions) {
        if (extensions.isEmpty()) {
            throw invalid("技能允许的资源扩展名列表不能为空");
        }
        for (String ext : extensions) {
            if (!RESOURCE_EXTENSION_PATTERN.matcher(ext).matches()) {
                throw invalid("技能资源扩展名必须以点号开头并仅含字母、数字、下划线或连字符：" + ext);
            }
        }
    }

    private void validateSandboxTargets(List<String> targets) {
        for (String target : targets) {
            int separator = target.lastIndexOf(':');
            if (separator <= 0 || separator == target.length() - 1 || target.contains("://") || target.contains("/")) {
                throw invalid("远程沙箱目标必须采用精确 host:port 格式：" + target);
            }
            String host = target.substring(0, separator);
            String portText = target.substring(separator + 1);
            if (!SANDBOX_HOST_PATTERN.matcher(host).matches()) {
                throw invalid("远程沙箱目标主机格式不合法：" + host);
            }
            try {
                int port = Integer.parseInt(portText);
                if (port < 1 || port > 65_535) {
                    throw invalid("远程沙箱目标端口必须在 1 到 65535 之间：" + target);
                }
            } catch (NumberFormatException failure) {
                throw invalid("远程沙箱目标端口必须为整数：" + target);
            }
        }
    }

    private String validateReason(String rawReason) {
        if (rawReason == null || rawReason.isBlank()) {
            throw invalid("请填写本次配置变更原因（将写入严格审计记录）");
        }
        String trimmed = rawReason.trim();
        if (trimmed.length() > 160 || containsControl(trimmed)) {
            throw invalid("配置变更原因长度不能超过 160 字符且不能包含控制字符");
        }
        return trimmed;
    }

    private String buildAuditSummary(long expectedVersion, Set<String> updatedKeys, Set<String> resetKeys, String reason) {
        return "version=" + expectedVersion + "->" + (expectedVersion + 1)
                + ", updated=" + updatedKeys
                + ", reset=" + resetKeys
                + ", reason=" + reason;
    }

    private String serializeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("系统配置值序列化失败", failure);
        }
    }

    private List<String> readListProperty(String key) {
        @SuppressWarnings("unchecked")
        List<String> list = environment.getProperty(key, List.class);
        return list == null ? List.of() : List.copyOf(list);
    }

    private static Object copyValue(Object value) {
        if (value instanceof List<?> list) {
            return List.copyOf(list);
        }
        return value;
    }

    private static int asInt(Object value) {
        return ((Number) Objects.requireNonNull(value)).intValue();
    }

    private static long asLong(Object value) {
        return ((Number) Objects.requireNonNull(value)).longValue();
    }

    private static boolean containsControl(String text) {
        return text.codePoints().anyMatch(Character::isISOControl);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String formatDataSize(DataSize size) {
        if (size == null) {
            return "未配置";
        }
        long bytes = size.toBytes();
        if (bytes > 0 && bytes % (1024L * 1024 * 1024) == 0) {
            return (bytes / (1024L * 1024 * 1024)) + " GB";
        }
        if (bytes > 0 && bytes % (1024L * 1024) == 0) {
            return (bytes / (1024L * 1024)) + " MB";
        }
        if (bytes > 0 && bytes % 1024L == 0) {
            return (bytes / 1024L) + " KB";
        }
        return bytes + " B";
    }

    private static String formatDuration(Duration duration) {
        if (duration == null) {
            return "未配置";
        }
        long seconds = duration.getSeconds();
        if (seconds == 0 && duration.toMillis() > 0) {
            return duration.toMillis() + "ms";
        }
        if (seconds % 86_400 == 0 && seconds > 0) {
            return (seconds / 86_400) + "d";
        }
        if (seconds % 3_600 == 0 && seconds > 0) {
            return (seconds / 3_600) + "h";
        }
        if (seconds % 60 == 0 && seconds > 0) {
            return (seconds / 60) + "m";
        }
        return seconds + "s";
    }

    private static PlatformSettingsException invalid(String message) {
        return new PlatformSettingsException(HttpStatus.BAD_REQUEST, ApiErrorCode.SYSTEM_SETTINGS_INVALID, message);
    }

    /**
     * 单个白名单热生效配置项的内部元数据与双向绑定描述符。
     */
    private record HotSettingDescriptor(
            String key,
            String category,
            String label,
            String description,
            SettingValueType valueType,
            String unit,
            Long minValue,
            Long maxValue,
            String constraintText,
            boolean prodForbiddenWhenTrue,
            Supplier<Boolean> available,
            String unavailableReason,
            Supplier<Object> getter,
            Consumer<Object> setter,
            Consumer<List<String>> listValidator
    ) {
        Object readCurrent() {
            return getter.get();
        }

        void applyValue(Object value) {
            setter.accept(value);
        }

        static HotSettingDescriptor bool(
                String key, String category, String label, String description, String constraint,
                boolean prodForbiddenWhenTrue, Supplier<Boolean> available, String unavailableReason,
                Supplier<Boolean> getter, Consumer<Boolean> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.BOOLEAN, "",
                    null, null, constraint, prodForbiddenWhenTrue, available, unavailableReason,
                    getter::get, v -> setter.accept((Boolean) v), null);
        }

        static HotSettingDescriptor integer(
                String key, String category, String label, String description, String unit,
                int min, int max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Integer> getter, Consumer<Integer> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.INTEGER, unit,
                    (long) min, (long) max, constraint, false, available, unavailableReason,
                    getter::get, v -> setter.accept(((Number) v).intValue()), null);
        }

        static HotSettingDescriptor longValue(
                String key, String category, String label, String description, String unit,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Long> getter, Consumer<Long> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.LONG, unit,
                    min, max, constraint, false, available, unavailableReason,
                    getter::get, v -> setter.accept(((Number) v).longValue()), null);
        }

        // 后端持久化与 API 契约保持精确字节整数，确保与既有 platform_setting_overrides 记录完全兼容，
        // 前端通过 DATA_SIZE_BYTES 渲染 B/KB/MB（1024 进制）单位切换与换算。
        static HotSettingDescriptor dataSizeBytes(
                String key, String category, String label, String description,
                long minBytes, long maxBytes, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<DataSize> getter, Consumer<DataSize> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DATA_SIZE_BYTES, "字节",
                    minBytes, maxBytes, constraint, false, available, unavailableReason,
                    () -> getter.get().toBytes(), v -> setter.accept(DataSize.ofBytes(((Number) v).longValue())), null);
        }

        static HotSettingDescriptor durationMillis(
                String key, String category, String label, String description,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Duration> getter, Consumer<Duration> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DURATION_MILLIS, "毫秒",
                    min, max, constraint, false, available, unavailableReason,
                    () -> getter.get().toMillis(), v -> setter.accept(Duration.ofMillis(((Number) v).longValue())), null);
        }

        static HotSettingDescriptor durationSeconds(
                String key, String category, String label, String description,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Duration> getter, Consumer<Duration> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DURATION_SECONDS, "秒",
                    min, max, constraint, false, available, unavailableReason,
                    () -> getter.get().toSeconds(), v -> setter.accept(Duration.ofSeconds(((Number) v).longValue())), null);
        }

        static HotSettingDescriptor durationMinutes(
                String key, String category, String label, String description,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Duration> getter, Consumer<Duration> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DURATION_MINUTES, "分钟",
                    min, max, constraint, false, available, unavailableReason,
                    () -> getter.get().toMinutes(), v -> setter.accept(Duration.ofMinutes(((Number) v).longValue())), null);
        }

        static HotSettingDescriptor durationHours(
                String key, String category, String label, String description,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Duration> getter, Consumer<Duration> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DURATION_HOURS, "小时",
                    min, max, constraint, false, available, unavailableReason,
                    () -> getter.get().toHours(), v -> setter.accept(Duration.ofHours(((Number) v).longValue())), null);
        }

        static HotSettingDescriptor durationDays(
                String key, String category, String label, String description,
                long min, long max, String constraint, Supplier<Boolean> available, String unavailableReason,
                Supplier<Duration> getter, Consumer<Duration> setter
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.DURATION_DAYS, "天",
                    min, max, constraint, false, available, unavailableReason,
                    () -> getter.get().toDays(), v -> setter.accept(Duration.ofDays(((Number) v).longValue())), null);
        }

        @SuppressWarnings("unchecked")
        static HotSettingDescriptor stringList(
                String key, String category, String label, String description, String constraint,
                Supplier<Boolean> available, String unavailableReason,
                Supplier<List<String>> getter, Consumer<List<String>> setter, Consumer<List<String>> validator
        ) {
            return new HotSettingDescriptor(key, category, label, description, SettingValueType.STRING_LIST, "",
                    null, null, constraint, false, available, unavailableReason,
                    () -> List.copyOf(getter.get()), v -> setter.accept((List<String>) v), validator);
        }
    }
}
