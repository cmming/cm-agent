package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.domain.PlatformSettingOverride;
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
import com.cmagent.server.runtime.http.HttpToolUrlPolicy;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.service.PlatformSettingsModels.PlatformSettingsView;
import com.cmagent.server.service.PlatformSettingsModels.SettingApplyMode;
import com.cmagent.server.service.PlatformSettingsModels.SettingItemView;
import com.cmagent.server.service.PlatformSettingsModels.SettingValueType;
import com.cmagent.server.service.PlatformSettingsModels.UpdateCommand;
import com.cmagent.server.store.InMemoryPlatformSettingRepository;
import com.cmagent.server.store.InMemoryPlatformStore;
import com.cmagent.server.store.InMemoryRuntimeCheckpointRepository;
import com.cmagent.server.store.InMemoryRuntimeExecutionModeRepository;
import com.cmagent.server.store.InMemorySkillStore;
import com.cmagent.starter.CmAgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.unit.DataSize;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 覆盖 {@link PlatformSettingsService} 白名单校验、硬限制、跨字段约束、严格生产 Profile 门禁、
 * 审计失败不污染状态、乐观锁冲突、热生效联动及响应脱敏。
 */
class PlatformSettingsServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final PrincipalRef WRITER = new PrincipalRef(
            TENANT_ID, "ops-admin", "平台运维", Set.of("settings:read", "settings:write"));
    private static final String TEST_AES_KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void 白名单校验拒绝非法键并支持热更新联动真实运行策略组件及恢复部署默认值() {
        Fixture f = createFixture("local", false);
        PlatformSettingsView initial = f.service.getView(true);
        assertThat(initial.version()).isZero();
        assertThat(initial.categories()).hasSize(8);
        assertThat(initial.items().stream().filter(i -> i.applyMode() == SettingApplyMode.HOT).count())
                .isGreaterThanOrEqualTo(45);

        // 非白名单安全敏感键和只读部署键必须拒绝。
        for (String forbiddenKey : List.of(
                "cm-agent.security.jwt-secret",
                "cm-agent.agentscope.execution-mode",
                "cm-agent.local-projects.commands.tools",
                "cm-agent.persistence.jdbc.password"
        )) {
            assertThatThrownBy(() -> f.service.updateSettings(WRITER,
                    new UpdateCommand(0L, "尝试修改非法键", Map.of(forbiddenKey, "x"), Set.of())))
                    .isInstanceOf(PlatformSettingsException.class)
                    .extracting(ex -> ((PlatformSettingsException) ex).errorCode())
                    .isEqualTo(ApiErrorCode.SYSTEM_SETTINGS_INVALID);
        }

        // 热更新模型超时、HTTP 工具主机白名单、技能扩展名。
        PlatformSettingsView updated = f.service.updateSettings(WRITER, new UpdateCommand(
                0L,
                "调整模型超时并放行内网受控接口主机",
                Map.of(
                        "cm-agent.agentscope.model-timeout", 120,
                        "cm-agent.http-tools.allowed-hosts", List.of("api.internal.example"),
                        "cm-agent.skills.allowed-resource-types", List.of(".md", ".txt", ".yaml")
                ),
                Set.of()
        ));
        assertThat(updated.version()).isEqualTo(1L);
        assertThat(updated.overriddenCount()).isEqualTo(3);
        assertThat(f.agentScopeProperties.getModelTimeout()).isEqualTo(Duration.ofSeconds(120));
        assertThat(f.httpToolProperties.getAllowedHosts()).containsExactly("api.internal.example");
        assertThat(f.skillProperties.getConfiguredAllowedResourceTypes()).containsExactly(".md", ".txt", ".yaml");

        // 验证下游动态读取策略组件即时生效（注入固定公网解析避免测试依赖外网 DNS）。
        HttpToolUrlPolicy urlPolicy = new HttpToolUrlPolicy(
                f.httpToolProperties,
                host -> List.of(InetAddress.getByAddress(host, new byte[]{93, (byte) 184, (byte) 216, 34})));
        assertThat(urlPolicy.validate(URI.create("https://api.internal.example/v1/orders")).getHost())
                .isEqualTo("api.internal.example");

        // 恢复部署默认值。
        PlatformSettingsView resetView = f.service.updateSettings(WRITER, new UpdateCommand(
                1L,
                "回滚模型超时与主机白名单至部署基线",
                Map.of(),
                Set.of("cm-agent.agentscope.model-timeout", "cm-agent.http-tools.allowed-hosts")
        ));
        assertThat(resetView.version()).isEqualTo(2L);
        assertThat(resetView.overriddenCount()).isEqualTo(1);
        assertThat(f.agentScopeProperties.getModelTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(f.httpToolProperties.getAllowedHosts()).isEmpty();

        // 校验严格审计已记录 SETTINGS_UPDATE。
        List<AuditEvent> events = f.store.listAuditEvents(TENANT_ID);
        assertThat(events).extracting(AuditEvent::eventType).contains("SETTINGS_UPDATE");
    }

    @Test
    void 跨字段约束与硬限制校验及版本冲突返回准确错误码() {
        Fixture f = createFixture("local", false);

        // min-timeout > max-timeout 拒绝
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "非法超时区间",
                Map.of("cm-agent.http-tools.min-timeout", 20000, "cm-agent.http-tools.max-timeout", 5000),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .hasMessageContaining("不能大于最大超时");

        // 单文件字节 > 单轮总字节 拒绝（各自均在单字段硬上限内，专门命中跨字段约束）
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "非法字节预算",
                Map.of("cm-agent.workspace-context.max-file-bytes", 24576, "cm-agent.workspace-context.max-total-bytes", 16384),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .hasMessageContaining("参考资料单文件字节上限不能大于单次 Run 累计字节上限");

        // 单主体字节配额 < 单次 Run 累计上限 拒绝（防止保存后构造 WorkspaceImportLimits 崩溃）
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "单主体配额小于单轮总字节",
                Map.of(
                        "cm-agent.workspace-context.max-file-bytes", 262_144,
                        "cm-agent.workspace-context.max-total-bytes", 524_288,
                        "cm-agent.workspace-context.imports.max-bytes-per-owner", 262_144
                ),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .hasMessageContaining("单主体导入字节配额不能小于单次 Run 参考资料累计字节上限");

        // 超过新硬上限（例如单主体批次数 129、单文件 256KiB+1、就绪期 91 天）必须拒绝
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "超过主体批次硬上限",
                Map.of("cm-agent.workspace-context.imports.max-imports-per-owner", 129),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .extracting(ex -> ((PlatformSettingsException) ex).errorCode())
                .isEqualTo(ApiErrorCode.SYSTEM_SETTINGS_INVALID);

        // 在新硬上限满载边界热更新工作区与本机导入配置，必须通过领域校验且可构造 WorkspaceImportLimits
        PlatformSettingsView expanded = f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "放宽工作区与本机导入至新硬上限",
                Map.of(
                        "cm-agent.workspace-context.max-files", 16,
                        "cm-agent.workspace-context.max-file-bytes", 262_144,
                        "cm-agent.workspace-context.max-total-bytes", 524_288,
                        "cm-agent.workspace-context.read-timeout", 10_000,
                        "cm-agent.workspace-context.imports.max-imports-per-owner", 128,
                        "cm-agent.workspace-context.imports.max-imports-per-tenant", 1_024,
                        "cm-agent.workspace-context.imports.max-bytes-per-owner", 16L * 1024 * 1024,
                        "cm-agent.workspace-context.imports.max-bytes-per-tenant", 256L * 1024 * 1024,
                        "cm-agent.workspace-context.imports.ready-ttl", 90
                ),
                Set.of()));
        assertThat(expanded.version()).isEqualTo(1L);
        f.workspaceProperties.validate();
        var activeLimits = f.workspaceProperties.getImports().limits(f.workspaceProperties);
        assertThat(activeLimits.maxFiles()).isEqualTo(16);
        assertThat(activeLimits.maxFileBytes()).isEqualTo(262_144);
        assertThat(activeLimits.maxTotalBytes()).isEqualTo(524_288);
        assertThat(activeLimits.ownerImports()).isEqualTo(128);
        assertThat(activeLimits.tenantImports()).isEqualTo(1_024);
        assertThat(activeLimits.ownerBytes()).isEqualTo(16L * 1024 * 1024);
        assertThat(activeLimits.tenantBytes()).isEqualTo(256L * 1024 * 1024);
        assertThat(activeLimits.readyTtl()).isEqualTo(Duration.ofDays(90));

        // MCP 已启用时禁止清空 allowed-origins
        f.mcpProperties.setEnabled(true);
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                1L, "尝试清空 MCP Origin",
                Map.of("cm-agent.mcp.allowed-origins", List.of()),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .hasMessageContaining("allowed-origins 不能为空");

        // 乐观锁版本不匹配返回 409 CONFLICT
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                99L, "过期版本更新",
                Map.of("cm-agent.agentscope.model-timeout", 75),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .extracting(ex -> ((PlatformSettingsException) ex).errorCode())
                .isEqualTo(ApiErrorCode.SYSTEM_SETTINGS_CONFLICT);
    }

    @Test
    void 严格生产Profile门禁锁定明文HTTP并忽略数据库历史残留覆盖() {
        Fixture f = createFixture("production", false);
        // 模拟启动前数据库中已残留历史 allow-http=true 覆盖记录
        f.repository.applyChanges(0L,
                Map.of("cm-agent.http-tools.allow-http", "true"),
                Set.of(), "legacy", Instant.now());

        PlatformSettingsView view = f.service.getView(true);
        assertThat(view.strictProfile()).isTrue();
        SettingItemView allowHttp = view.items().stream()
                .filter(item -> item.key().equals("cm-agent.http-tools.allow-http"))
                .findFirst().orElseThrow();
        assertThat(allowHttp.lockedByProfile()).isTrue();
        assertThat(allowHttp.editable()).isFalse();
        assertThat(allowHttp.effectiveValue()).isEqualTo(Boolean.FALSE);
        assertThat(f.httpToolProperties.isAllowHttp()).isFalse();

        // 在线尝试开启明文 HTTP 返回 403 SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                1L, "生产尝试放开明文HTTP",
                Map.of("cm-agent.http-tools.allow-http", true),
                Set.of())))
                .isInstanceOf(PlatformSettingsException.class)
                .extracting(ex -> ((PlatformSettingsException) ex).errorCode())
                .isEqualTo(ApiErrorCode.SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE);
    }

    @Test
    void 严格审计失败时不污染仓储版本与内存运行属性() {
        Fixture f = createFixture("local", true);
        assertThatThrownBy(() -> f.service.updateSettings(WRITER, new UpdateCommand(
                0L, "审计失败场景",
                Map.of("cm-agent.agentscope.model-timeout", 180),
                Set.of())))
                .isInstanceOf(com.cmagent.server.audit.AuditPersistenceException.class)
                .hasMessageContaining("审计写入失败");

        assertThat(f.repository.loadState().version()).isZero();
        assertThat(f.agentScopeProperties.getModelTimeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void 脱敏视图绝不泄露密钥密码完整JdbcUrl或宿主机路径() throws Exception {
        Fixture f = createFixture("local", false);
        String secretJwt = "super-secret-jwt-token-must-never-leak-1234567890";
        String dbPassword = "super-secret-db-password-999";
        String jdbcUrl = "jdbc:postgresql://db.internal:5432/cmagent?user=app&password=" + dbPassword;
        String hostPath = "F:\\private-secret-volume\\workspace-root";
        f.environment.setProperty("cm-agent.security.jwt-secret", secretJwt);
        f.persistenceProperties.setMode(CmAgentPersistenceProperties.Mode.JDBC);
        f.persistenceProperties.getJdbc().setUrl(jdbcUrl);
        f.persistenceProperties.getJdbc().setUsername("dbuser");
        f.persistenceProperties.getJdbc().setPassword(dbPassword);
        f.workspaceProperties.setRootDirectory(hostPath);
        f.modelCredentialProperties.setEncryptionKey(TEST_AES_KEY);

        PlatformSettingsView view = f.service.getView(true);
        String json = new ObjectMapper().findAndRegisterModules().writeValueAsString(view);
        assertThat(json)
                .doesNotContain(secretJwt)
                .doesNotContain(dbPassword)
                .doesNotContain(jdbcUrl)
                .doesNotContain(TEST_AES_KEY)
                .doesNotContain(hostPath);
    }

    @Test
    void 大小类配置暴露为DATA_SIZE_BYTES并兼容字节整数覆盖与热生效DataSize() {
        Fixture f = createFixture("local", false);
        // 模拟历史库中已保存的 V36 纯字节整数覆盖记录，确保升级为 DataSize 后仍可无缝加载。
        f.repository.applyChanges(0L,
                Map.of("cm-agent.http-tools.max-response-bytes", "65536"),
                Set.of(), "legacy-ops", Instant.now());

        PlatformSettingsView view = f.service.getView(true);
        List<SettingItemView> sizeItems = view.items().stream()
                .filter(item -> item.valueType() == SettingValueType.DATA_SIZE_BYTES)
                .toList();
        assertThat(sizeItems).hasSize(14);

        SettingItemView httpResponse = sizeItems.stream()
                .filter(item -> item.key().equals("cm-agent.http-tools.max-response-bytes"))
                .findFirst().orElseThrow();
        assertThat(httpResponse.baselineValue()).isEqualTo(262_144L);
        assertThat(httpResponse.effectiveValue()).isEqualTo(65_536L);
        assertThat(httpResponse.overridden()).isTrue();
        assertThat(f.httpToolProperties.getMaxResponseBytes()).isEqualTo(DataSize.ofKilobytes(64));

        // 改回与部署基线相同的精确字节数时自动清理覆盖状态并还原 DataSize。
        PlatformSettingsView reset = f.service.updateSettings(WRITER, new UpdateCommand(
                1L, "还原 HTTP 响应上限至 256KB 基线",
                Map.of("cm-agent.http-tools.max-response-bytes", 262_144),
                Set.of()));
        assertThat(reset.overriddenCount()).isZero();
        assertThat(f.httpToolProperties.getMaxResponseBytes()).isEqualTo(DataSize.ofKilobytes(256));
    }

    private Fixture createFixture(String profile, boolean failAudit) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profile);
        environment.setProperty("cm-agent.security.jwt-secret", "test-jwt-secret-placeholder-0123456789abcdef");

        AtomicBoolean auditFail = new AtomicBoolean(failAudit);
        InMemoryPlatformStore store = new InMemoryPlatformStore() {
            @Override
            public void append(AuditEvent event) {
                if (auditFail.get()) {
                    throw new IllegalStateException("审计存储不可用");
                }
                super.append(event);
            }
        };
        InMemoryPlatformSettingRepository repository = new InMemoryPlatformSettingRepository();
        AuditAppender auditAppender = new AuditAppender(store);
        RuntimeExecutionModeRepository executionModeRepository = new InMemoryRuntimeExecutionModeRepository(() -> false);

        CmAgentPersistenceProperties persistenceProperties = new CmAgentPersistenceProperties();
        BootstrapAdminProperties bootstrapAdminProperties = new BootstrapAdminProperties(environment);
        ModelCredentialProperties modelCredentialProperties = new ModelCredentialProperties();
        AgentScopeRuntimeProperties agentScopeProperties = new AgentScopeRuntimeProperties();
        agentScopeProperties.setEnabled(true);
        AgentScopeStudioProperties studioProperties = new AgentScopeStudioProperties();
        ApprovalExpiryProperties approvalExpiryProperties = new ApprovalExpiryProperties();
        HttpToolProperties httpToolProperties = new HttpToolProperties();
        httpToolProperties.setEnabled(true);
        ModelCatalogDiscoveryProperties discoveryProperties = new ModelCatalogDiscoveryProperties();
        McpServerProperties mcpProperties = new McpServerProperties();
        mcpProperties.setAllowedOrigins(List.of("http://localhost:3000"));
        mcpProperties.setAllowedHosts(List.of("localhost:8080"));
        SkillProperties skillProperties = new SkillProperties();
        skillProperties.setEnabled(true);
        WorkspaceContextProperties workspaceProperties = new WorkspaceContextProperties();
        LocalClientProperties localClientProperties = new LocalClientProperties();
        LocalProjectProperties localProjectProperties = new LocalProjectProperties();
        LocalProjectCommandProperties localProjectCommandProperties = new LocalProjectCommandProperties();
        ClientProjectProperties clientProjectProperties = new ClientProjectProperties();

        PlatformSettingsService service = new PlatformSettingsService(
                environment,
                repository,
                auditAppender,
                new ObjectMapper(),
                providerOf(null),
                providerOf(executionModeRepository),
                providerOf(new CmAgentProperties()),
                persistenceProperties,
                bootstrapAdminProperties,
                providerOf(modelCredentialProperties),
                providerOf(agentScopeProperties),
                providerOf(studioProperties),
                approvalExpiryProperties,
                httpToolProperties,
                discoveryProperties,
                providerOf(mcpProperties),
                skillProperties,
                workspaceProperties,
                localClientProperties,
                localProjectProperties,
                providerOf(localProjectCommandProperties),
                clientProjectProperties,
                providerOf(null),
                providerOf(null)
        );
        service.ensureInitialized();
        return new Fixture(environment, store, repository, service, persistenceProperties, modelCredentialProperties,
                agentScopeProperties, httpToolProperties, mcpProperties, skillProperties, workspaceProperties,
                localProjectProperties, clientProjectProperties);
    }

    @Test
    void 任意Profile下默认开启项目工具轨迹载荷并可随时热切换关闭与开启() {
        for (String profile : List.of("local", "production")) {
            Fixture f = createFixture(profile, false);
            PlatformSettingsView initial = f.service.getView(true);
            for (String key : List.of(
                    "cm-agent.local-projects.expose-tool-trace-payload",
                    "cm-agent.client-projects.expose-tool-trace-payload")) {
                SettingItemView item = initial.items().stream()
                        .filter(entry -> entry.key().equals(key))
                        .findFirst().orElseThrow();
                assertThat(item.lockedByProfile()).isFalse();
                assertThat(item.editable()).isTrue();
                assertThat(item.effectiveValue()).isEqualTo(Boolean.TRUE);
            }
            assertThat(f.localProjectProperties.isExposeToolTracePayload()).isTrue();
            assertThat(f.clientProjectProperties.isExposeToolTracePayload()).isTrue();

            PlatformSettingsView disabled = f.service.updateSettings(WRITER, new UpdateCommand(
                    0L, "关闭项目工具轨迹透出",
                    Map.of(
                            "cm-agent.local-projects.expose-tool-trace-payload", false,
                            "cm-agent.client-projects.expose-tool-trace-payload", false
                    ),
                    Set.of()));
            assertThat(disabled.overriddenCount()).isEqualTo(2);
            assertThat(f.localProjectProperties.isExposeToolTracePayload()).isFalse();
            assertThat(f.clientProjectProperties.isExposeToolTracePayload()).isFalse();

            PlatformSettingsView reEnabled = f.service.updateSettings(WRITER, new UpdateCommand(
                    1L, "重新开启项目工具轨迹透出",
                    Map.of(
                            "cm-agent.local-projects.expose-tool-trace-payload", true,
                            "cm-agent.client-projects.expose-tool-trace-payload", true
                    ),
                    Set.of()));
            assertThat(reEnabled.overriddenCount()).isZero();
            assertThat(f.localProjectProperties.isExposeToolTracePayload()).isTrue();
            assertThat(f.clientProjectProperties.isExposeToolTracePayload()).isTrue();
        }
    }

    private static <T> ObjectProvider<T> providerOf(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public T getObject() {
                return value;
            }

            @Override
            public Stream<T> stream() {
                return value == null ? Stream.empty() : Stream.of(value);
            }
        };
    }

    private record Fixture(
            MockEnvironment environment,
            InMemoryPlatformStore store,
            InMemoryPlatformSettingRepository repository,
            PlatformSettingsService service,
            CmAgentPersistenceProperties persistenceProperties,
            ModelCredentialProperties modelCredentialProperties,
            AgentScopeRuntimeProperties agentScopeProperties,
            HttpToolProperties httpToolProperties,
            McpServerProperties mcpProperties,
            SkillProperties skillProperties,
            WorkspaceContextProperties workspaceProperties,
            LocalProjectProperties localProjectProperties,
            ClientProjectProperties clientProjectProperties
    ) {
    }
}
