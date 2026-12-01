package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.ClientProjectBinding;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.WorkspaceBinding;
import com.cmagent.core.domain.WorkspaceContextResource;
import com.cmagent.core.domain.WorkspaceImport;
import com.cmagent.core.domain.WorkspaceImportFile;
import com.cmagent.core.domain.WorkspaceImportLease;
import com.cmagent.core.domain.WorkspaceImportScope;
import com.cmagent.core.domain.WorkspaceSelection;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ConversationRepository;
import com.cmagent.core.repository.WorkspaceImportRepository;
import com.cmagent.core.repository.WorkspaceSelectionRepository;
import com.cmagent.core.runtime.WorkspaceContextException;
import com.cmagent.core.runtime.WorkspaceImportStorage;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.audit.AuditPersistenceException;
import com.cmagent.server.config.WorkspaceContextProperties;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 普通会话与草稿态参考资料的只读列表、文件名检索及脱敏文本预览服务。
 *
 * <p>本服务严格复用既有只读参考资料契约：
 * <ul>
 *     <li>目录浏览与文件名检索仅基于管理员声明清单或持久化导入清单做内存分组，不扫描磁盘未声明对象；</li>
 *     <li>正文预览仅允许读取当前已校验集合中的精确成员，服务器目录走 {@link WorkspaceContextFiles}，
 *         导入快照经短期 {@link WorkspaceImportLease.Kind#READ} 租约与 {@link WorkspaceImportStorage#readVerified} 读取；</li>
 *     <li>所有返回文本先经 {@link SensitiveDataRedactor} 脱敏再按 UTF-8 码点边界分页切片，不在日志或审计中记录正文与绝对路径。</li>
 * </ul>
 */
@Service
public final class WorkspacePreviewService {
    private static final int MIN_TEXT_BYTES = 4;
    private static final int MAX_TEXT_BYTES = 65_536;
    private static final int MAX_LIST_LIMIT = 100;
    private static final int MAX_QUERY_LENGTH = 256;
    private static final Duration IMPORT_READ_LEASE_TTL = Duration.ofMinutes(1);
    private static final Logger log = LoggerFactory.getLogger(WorkspacePreviewService.class);

    /** 部署者受控只读参考资料策略，不接受客户端覆盖。 */
    private final WorkspaceContextProperties policy;
    /** 会话持久工作区选择仓储，用于恢复会话绑定的权威来源。 */
    private final WorkspaceSelectionRepository selectionRows;
    /** 导入快照元数据与跨实例只读租约仓储。 */
    private final WorkspaceImportRepository importRows;
    /** 导入快照私有密文存储；关闭新上传时仍可能为已有快照提供只读校验。 */
    private final ObjectProvider<WorkspaceImportStorage> importStorage;
    /** 租户内 Agent 归属核验仓储。 */
    private final AgentDefinitionRepository agents;
    /** 用于复核会话协议与项目来源隔离，防止项目会话误走普通参考预览链路。 */
    private final ConversationRepository conversations;
    /** 复用统一映射摘要算法，确保登记目录或默认映射变更检测与运行期完全一致。 */
    private final WorkspaceSelectionService selections;
    /** 预览正文在返回浏览器前必须先经统一脱敏器屏蔽令牌、密钥与内部 URL。 */
    private final SensitiveDataRedactor redactor;
    /** 严格审计写入入口；记录元数据与安全拒绝，不包含正文与异常堆栈。 */
    private final AuditAppender audit;
    /** 仅由服务端时钟判断导入快照有效期与租约期限。 */
    private final Clock clock;
    /** 唯一受控服务器目录只读入口，包含受保护根、ACL/POSIX 私有根与链接防护。 */
    private final WorkspaceContextFiles files;

    /**
     * Spring 生产装配构造器，固定使用系统 UTC 时钟与真实受保护目录规则。
     *
     * @param policy 只读参考资料配置策略
     * @param selectionRows 会话参考资料绑定仓储
     * @param importRows 导入快照仓储
     * @param importStorage 导入快照私有密文存储提供者
     * @param agents Agent 仓储
     * @param conversations 会话仓储
     * @param selections 选择元数据服务
     * @param redactor 敏感内容脱敏器
     * @param audit 严格审计记录器
     */
    @Autowired
    public WorkspacePreviewService(
            WorkspaceContextProperties policy,
            WorkspaceSelectionRepository selectionRows,
            WorkspaceImportRepository importRows,
            ObjectProvider<WorkspaceImportStorage> importStorage,
            AgentDefinitionRepository agents,
            ConversationRepository conversations,
            WorkspaceSelectionService selections,
            SensitiveDataRedactor redactor,
            AuditAppender audit) {
        this(policy, selectionRows, importRows, importStorage, agents, conversations, selections,
                redactor, audit, Clock.systemUTC(), new WorkspaceContextFiles());
    }

    /** 包内测试构造器，允许注入固定时钟与合成受保护根目录规则。 */
    WorkspacePreviewService(
            WorkspaceContextProperties policy,
            WorkspaceSelectionRepository selectionRows,
            WorkspaceImportRepository importRows,
            ObjectProvider<WorkspaceImportStorage> importStorage,
            AgentDefinitionRepository agents,
            ConversationRepository conversations,
            WorkspaceSelectionService selections,
            SensitiveDataRedactor redactor,
            AuditAppender audit,
            Clock clock,
            WorkspaceContextFiles files) {
        this.policy = Objects.requireNonNull(policy);
        this.selectionRows = Objects.requireNonNull(selectionRows);
        this.importRows = Objects.requireNonNull(importRows);
        this.importStorage = Objects.requireNonNull(importStorage);
        this.agents = Objects.requireNonNull(agents);
        this.conversations = Objects.requireNonNull(conversations);
        this.selections = Objects.requireNonNull(selections);
        this.redactor = Objects.requireNonNull(redactor);
        this.audit = Objects.requireNonNull(audit);
        this.clock = Objects.requireNonNull(clock);
        this.files = Objects.requireNonNull(files);
    }

    /**
     * 列出已建普通会话当前绑定参考资料下的虚拟目录条目（不扫描磁盘未声明文件）。
     *
     * @param principal 已认证可信主体，调用方已完成 {@code agent:read} 鉴权
     * @param conversation 已校验租户、Agent 与归属的普通会话
     * @param directory 参考集合内的相对子目录，根目录传空串
     * @param limit 返回条目上限，范围 1 至 100
     * @return 有界目录列表；未绑定或未启用参考资料时返回空列表
     */
    public Tree listConversationFiles(PrincipalRef principal, Conversation conversation, String directory, int limit) {
        var target = new AuditTarget("CONVERSATION", conversation.id(), "WORKSPACE_PREVIEW_LIST");
        validateListParameters(principal, target, directory, limit);
        var source = resolveConversation(principal, conversation, target);
        return listFromSource(principal, target, source, directory, limit);
    }

    /**
     * 在已建普通会话绑定参考资料的声明路径中执行不区分大小写的子串搜索。
     *
     * @param principal 已认证可信主体
     * @param conversation 已校验归属的普通会话
     * @param query 搜索关键词，不能为空白且长度不超过 256
     * @return 匹配结果集合，不包含文件内容片段
     */
    public Search searchConversationFiles(PrincipalRef principal, Conversation conversation, String query) {
        var target = new AuditTarget("CONVERSATION", conversation.id(), "WORKSPACE_PREVIEW_SEARCH");
        String normalized = validateQuery(principal, target, query);
        var source = resolveConversation(principal, conversation, target);
        return searchFromSource(source, normalized);
    }

    /**
     * 分片读取已建普通会话绑定参考资料中指定文件的脱敏 UTF-8 正文。
     *
     * @param principal 已认证可信主体
     * @param conversation 已校验归属的普通会话
     * @param path 必须精确命中当前会话声明集合的相对路径
     * @param offset 脱敏视图中的起始 UTF-8 字节偏移
     * @param maxBytes 本次读取字节上限，范围 4 至 65536
     * @return 已脱敏的分片文本与原文件 SHA-256 摘要
     */
    public Text readConversationFile(PrincipalRef principal, Conversation conversation, String path, int offset, int maxBytes) {
        var target = new AuditTarget("CONVERSATION", conversation.id(), "WORKSPACE_PREVIEW_READ");
        validateReadParameters(principal, target, path, offset, maxBytes);
        var source = resolveConversation(principal, conversation, target);
        return readFromSource(principal, target, source, path, offset, maxBytes);
    }

    /**
     * 列出未建会话草稿态下所选参考来源（仅 {@code DEFAULT}/{@code SELECTED}/{@code NONE}）的虚拟目录条目。
     *
     * @param principal 已认证可信主体，调用方已完成 {@code agent:read} 与 {@code agent:run} 鉴权
     * @param agentId 当前租户的目标 Agent 标识
     * @param rawMode 客户端请求的选择模式字符串
     * @param rawWorkspaceId 当模式为 {@code SELECTED} 时必传的逻辑目录 UUID 字符串
     * @param directory 参考集合内的相对子目录，根目录传空串
     * @param limit 返回条目上限，范围 1 至 100
     * @return 有界目录列表
     */
    public Tree listDraftFiles(PrincipalRef principal, UUID agentId, String rawMode, String rawWorkspaceId,
            String directory, int limit) {
        var target = new AuditTarget("WORKSPACE", agentId, "WORKSPACE_PREVIEW_LIST");
        validateListParameters(principal, target, directory, limit);
        var source = resolveDraft(principal, agentId, rawMode, rawWorkspaceId, target);
        return listFromSource(principal, target, source, directory, limit);
    }

    /**
     * 在未建会话草稿态所选参考来源的声明路径中搜索文件名。
     *
     * @param principal 已认证可信主体
     * @param agentId 当前租户的目标 Agent 标识
     * @param rawMode 客户端请求的选择模式字符串
     * @param rawWorkspaceId 当模式为 {@code SELECTED} 时必传的逻辑目录 UUID 字符串
     * @param query 搜索关键词
     * @return 匹配结果集合
     */
    public Search searchDraftFiles(PrincipalRef principal, UUID agentId, String rawMode, String rawWorkspaceId,
            String query) {
        var target = new AuditTarget("WORKSPACE", agentId, "WORKSPACE_PREVIEW_SEARCH");
        String normalized = validateQuery(principal, target, query);
        var source = resolveDraft(principal, agentId, rawMode, rawWorkspaceId, target);
        return searchFromSource(source, normalized);
    }

    /**
     * 分片读取未建会话草稿态所选参考来源中指定文件的脱敏 UTF-8 正文。
     *
     * @param principal 已认证可信主体
     * @param agentId 当前租户的目标 Agent 标识
     * @param rawMode 客户端请求的选择模式字符串
     * @param rawWorkspaceId 当模式为 {@code SELECTED} 时必传的逻辑目录 UUID 字符串
     * @param path 必须精确命中声明集合的相对路径
     * @param offset 脱敏视图起始字节偏移
     * @param maxBytes 单次读取字节上限，范围 4 至 65536
     * @return 已脱敏的分片文本与原文件 SHA-256 摘要
     */
    public Text readDraftFile(PrincipalRef principal, UUID agentId, String rawMode, String rawWorkspaceId,
            String path, int offset, int maxBytes) {
        var target = new AuditTarget("WORKSPACE", agentId, "WORKSPACE_PREVIEW_READ");
        validateReadParameters(principal, target, path, offset, maxBytes);
        var source = resolveDraft(principal, agentId, rawMode, rawWorkspaceId, target);
        return readFromSource(principal, target, source, path, offset, maxBytes);
    }

    private ResolvedSource resolveConversation(PrincipalRef principal, Conversation conversation, AuditTarget target) {
        // 原生无固定 Agent 项目会话未绑定项目外参考资料，仍走受控项目文件通道。
        if (conversation.agentId() == null
                || conversation.sourceKind() == ChatSourceKind.LOCAL_PROJECT
                || conversation.sourceKind() == ChatSourceKind.CLIENT_PROJECT) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_UNAVAILABLE,
                    "项目会话请通过项目文件接口浏览目录", false);
        }
        int protocol = conversations.supportsWorkspaceProtocol()
                ? conversations.workspaceProtocol(principal.tenantId(), conversation.agentId(), conversation.id())
                : 0;
        boolean projectConversation = protocol == LocalProjectBinding.PROTOCOL
                || protocol == ClientProjectBinding.PROTOCOL
                || conversations.hasLocalProjectSource(principal.tenantId(), conversation.agentId(), conversation.id())
                || conversations.hasClientProjectSource(principal.tenantId(), conversation.agentId(), conversation.id());
        WorkspaceBinding binding;
        try {
            binding = selectionRows.conversation(principal.tenantId(), conversation.agentId(), conversation.id())
                    .orElse(null);
        } catch (DataAccessException cause) {
            throw infrastructure(principal, target, ApiErrorCode.PERSISTENCE_UNAVAILABLE,
                    "参考资料状态服务暂不可用，请稍后重试", cause);
        }
        if (projectConversation) {
            // 带固定 Agent 的项目会话允许预览显式绑定的额外参考资料（SELECTED / IMPORTED）；
            // 未绑定或 NONE 时返回空清单，绝不隐式继承 Agent 默认工作区。
            if (binding == null || binding.selection().mode() == WorkspaceSelection.Mode.NONE) {
                return ResolvedSource.empty(WorkspaceSelection.Mode.NONE);
            }
            if (binding.selection().mode() == WorkspaceSelection.Mode.DEFAULT) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_UNAVAILABLE,
                        "项目会话额外参考资料配置异常，请新建项目会话", true);
            }
            return switch (binding.selection().mode()) {
                case SELECTED -> resolveSelectedBinding(principal, conversation.agentId(),
                        binding.selection().workspaceId(), binding.mappingDigest(), target);
                case IMPORTED -> resolveImportedBinding(principal, conversation, binding, target);
                default -> ResolvedSource.empty(WorkspaceSelection.Mode.NONE);
            };
        }
        if (protocol == 3 && (binding == null || binding.selection().mode() != WorkspaceSelection.Mode.IMPORTED)) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_SNAPSHOT_UNAVAILABLE,
                    "原会话导入选择元数据缺失，请新建会话", true);
        }
        if (binding == null) {
            return resolveDefaultBinding(principal.tenantId(), conversation.agentId(), null, principal, target);
        }
        return switch (binding.selection().mode()) {
            case NONE -> ResolvedSource.empty(WorkspaceSelection.Mode.NONE);
            case DEFAULT -> resolveDefaultBinding(principal.tenantId(), conversation.agentId(),
                    binding.mappingDigest(), principal, target);
            case SELECTED -> resolveSelectedBinding(principal, conversation.agentId(),
                    binding.selection().workspaceId(), binding.mappingDigest(), target);
            case IMPORTED -> resolveImportedBinding(principal, conversation, binding, target);
        };
    }

    private ResolvedSource resolveDraft(PrincipalRef principal, UUID agentId, String rawMode,
            String rawWorkspaceId, AuditTarget target) {
        boolean agentExists;
        try {
            agentExists = agents.findByTenantAndId(principal.tenantId(), agentId).isPresent();
        } catch (DataAccessException cause) {
            throw infrastructure(principal, target, ApiErrorCode.PERSISTENCE_UNAVAILABLE,
                    "Agent 元数据服务暂不可用，请稍后重试", cause);
        }
        if (!agentExists) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_NOT_FOUND, "Agent 不存在，请刷新列表", false);
        }
        WorkspaceSelection.Mode mode = parseDraftMode(principal, target, rawMode);
        return switch (mode) {
            case NONE -> ResolvedSource.empty(WorkspaceSelection.Mode.NONE);
            case DEFAULT -> resolveDefaultBinding(principal.tenantId(), agentId, null, principal, target);
            case SELECTED -> {
                UUID workspaceId = parseWorkspaceId(principal, target, rawWorkspaceId);
                yield resolveSelectedBinding(principal, agentId, workspaceId, null, target);
            }
            case IMPORTED -> throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "本机导入快照需绑定会话后通过会话接口预览", false);
        };
    }

    private ResolvedSource resolveDefaultBinding(UUID tenantId, UUID agentId, String expectedDigest,
            PrincipalRef principal, AuditTarget target) {
        if (!policy.isEnabled()) {
            if (expectedDigest != null && !expectedDigest.isEmpty()) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                        "工作区参考资料已由部署者关闭，请新建会话", true);
            }
            return ResolvedSource.empty(WorkspaceSelection.Mode.DEFAULT);
        }
        var legacy = policy.getBindings().stream()
                .filter(b -> b.tenantId().equals(tenantId) && b.agentId().equals(agentId))
                .findFirst().orElse(null);
        if (legacy == null) {
            if (expectedDigest != null && !expectedDigest.isEmpty()) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                        "原工作区默认映射已移除，请新建会话", true);
            }
            return ResolvedSource.empty(WorkspaceSelection.Mode.DEFAULT);
        }
        if (expectedDigest != null && !expectedDigest.isEmpty() && !selections.digest(legacy).equals(expectedDigest)) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                    "工作区默认资料映射已变更，请新建会话", true);
        }
        return ResolvedSource.server(WorkspaceSelection.Mode.DEFAULT, legacy);
    }

    private ResolvedSource resolveSelectedBinding(PrincipalRef principal, UUID agentId, UUID workspaceId,
            String expectedDigest, AuditTarget target) {
        var entry = policy.getCatalog().stream()
                .filter(e -> e.id().equals(workspaceId) && e.tenantId().equals(principal.tenantId())
                        && e.agentIds().contains(agentId))
                .findFirst().orElse(null);
        if (entry == null) {
            if (expectedDigest != null) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_UNAVAILABLE,
                        "原工作区已停用或登记发生变化，请联系管理员并新建会话", true);
            }
            throw reject(principal, target, ApiErrorCode.WORKSPACE_NOT_FOUND,
                    "目录不存在或不在可选范围，请刷新目录列表", false);
        }
        var binding = entry.binding(agentId);
        if (!policy.isEnabled() || !entry.enabled()
                || (expectedDigest != null && !selections.digest(binding).equals(expectedDigest))) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_UNAVAILABLE,
                    "原工作区已停用或登记发生变化，请联系管理员并新建会话", true);
        }
        return ResolvedSource.server(WorkspaceSelection.Mode.SELECTED, binding);
    }

    private ResolvedSource resolveImportedBinding(PrincipalRef principal, Conversation conversation,
            WorkspaceBinding binding, AuditTarget target) {
        // 本机导入快照包含用户私有资料，仅原会话创建者与原导入主体可读取预览。
        if (!binding.principalId().equals(principal.principalId())
                || !conversation.createdBy().equals(principal.principalId())) {
            throw reject(principal, target, ApiErrorCode.FORBIDDEN,
                    "仅原导入主体可预览本会话的本机导入快照", true);
        }
        if (!policy.isEnabled()) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                    "工作区参考资料已由部署者关闭，请新建会话", true);
        }
        var scope = new WorkspaceImportScope(principal.tenantId(), principal.principalId(), conversation.agentId());
        WorkspaceImport batch;
        try {
            batch = importRows.find(scope, binding.selection().workspaceId()).orElse(null);
        } catch (DataAccessException cause) {
            throw infrastructure(principal, target, ApiErrorCode.PERSISTENCE_UNAVAILABLE,
                    "导入批次元数据服务暂不可用，请稍后重试", cause);
        }
        if (batch == null) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_SNAPSHOT_UNAVAILABLE,
                    "原导入批次元数据缺失，请新建会话", true);
        }
        if (!batch.usable(clock.instant()) || !batch.manifestDigest().equals(binding.mappingDigest())) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                    "原导入资料已撤销、过期或身份已变化，请新建会话", true);
        }
        if (batch.files().size() > policy.getMaxFiles() || batch.totalBytes() > policy.getMaxTotalBytes()
                || batch.files().stream().anyMatch(file -> file.sizeBytes() > policy.getMaxFileBytes())) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_LIMIT_EXCEEDED,
                    "原导入资料超出当前服务读取预算", true);
        }
        return ResolvedSource.imported(batch);
    }

    private Tree listFromSource(PrincipalRef principal, AuditTarget target, ResolvedSource source,
            String directory, int limit) {
        String normalizedDir = directory == null ? "" : directory;
        String prefix = normalizedDir.isEmpty() ? "" : normalizedDir + "/";
        Map<String, Item> directories = new LinkedHashMap<>();
        List<Item> fileItems = new ArrayList<>();
        boolean matchedPrefix = false;

        for (ManifestEntry entry : source.entries()) {
            String path = entry.path();
            if (!prefix.isEmpty() && !path.startsWith(prefix)) {
                continue;
            }
            matchedPrefix = true;
            String remainder = prefix.isEmpty() ? path : path.substring(prefix.length());
            int slash = remainder.indexOf('/');
            if (slash > 0) {
                String dirName = remainder.substring(0, slash);
                String dirPath = prefix + dirName;
                directories.putIfAbsent(dirPath, new Item(dirName, dirPath, "DIRECTORY", 0L, true));
            } else {
                fileItems.add(new Item(remainder, path, "FILE", entry.sizeBytes(), entry.readable()));
            }
        }

        if (!normalizedDir.isEmpty() && !matchedPrefix) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_NOT_FOUND, "参考目录不存在", false);
        }

        List<Item> ordered = new ArrayList<>(directories.values());
        ordered.sort(Comparator.comparing(Item::name));
        fileItems.sort(Comparator.comparing(Item::name));
        ordered.addAll(fileItems);
        if (ordered.size() > limit) {
            ordered = ordered.subList(0, limit);
        }
        return new Tree(ordered, "");
    }

    private Search searchFromSource(ResolvedSource source, String query) {
        String needle = query.toLowerCase(Locale.ROOT);
        List<Match> matches = new ArrayList<>();
        for (ManifestEntry entry : source.entries()) {
            if (entry.path().toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(new Match(entry.path(), false, ""));
            }
        }
        matches.sort(Comparator.comparing(Match::path));
        return new Search(matches, false, source.entries().size(), 0);
    }

    private Text readFromSource(PrincipalRef principal, AuditTarget target, ResolvedSource source,
            String path, int offset, int maxBytes) {
        if (source.entries().stream().noneMatch(entry -> entry.path().equals(path))) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_NOT_FOUND,
                    "参考文件不存在或不在当前会话允许范围", false);
        }
        VerifiedText verified = source.serverBinding() != null
                ? readServerFile(principal, target, source.serverBinding(), path)
                : readImportedFile(principal, target, source.importedBatch(), path);
        String original = verified.content();
        String safeText = original.isBlank() ? original : redactor.redact(original);
        boolean redacted = !safeText.equals(original);
        byte[] safeBytes = safeText.getBytes(StandardCharsets.UTF_8);
        try {
            if (offset > safeBytes.length || (offset < safeBytes.length && (safeBytes[offset] & 0xc0) == 0x80)) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                        "文件预览续读位置无效，请从头读取", false);
            }
            int end = Math.min(safeBytes.length, offset + maxBytes);
            while (end < safeBytes.length && (safeBytes[end] & 0xc0) == 0x80) {
                end--;
            }
            String chunk = new String(safeBytes, offset, end - offset, StandardCharsets.UTF_8);
            recordReadAudit(principal, target, source.mode(), end - offset, redacted);
            return new Text(path, verified.sha256(), safeBytes.length, offset, end,
                    end < safeBytes.length, redacted, chunk);
        } finally {
            Arrays.fill(safeBytes, (byte) 0);
        }
    }

    private VerifiedText readServerFile(PrincipalRef principal, AuditTarget target,
            WorkspaceContextProperties.Binding binding, String relativePath) {
        try {
            policy.validate();
            // 构造仅含单个精确声明文件的受控映射，完整复用 WorkspaceContextFiles 的所有安全与预算校验。
            var single = new WorkspaceContextProperties.Binding(
                    binding.tenantId(), binding.agentId(), binding.directory(), List.of(relativePath));
            var resources = files.read(policy, single);
            if (resources.size() != 1) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                        "参考资料暂时不可读，请稍后重试", true);
            }
            var resource = resources.getFirst();
            return new VerifiedText(resource.content(), resource.sha256());
        } catch (WorkspaceContextException known) {
            throw known;
        } catch (WorkspaceContextFiles.Limit limit) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_LIMIT_EXCEEDED,
                    "参考文件大小超出服务端读取预算", true);
        } catch (WorkspaceContextFiles.Invalid invalid) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_INVALID,
                    "工作区资料路径、权限或文本格式不符合只读边界，请联系管理员修正", true);
        } catch (IllegalStateException | IOException failure) {
            throw infrastructure(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                    "参考资料暂时不可读，请稍后重试或联系管理员", failure);
        }
    }

    private VerifiedText readImportedFile(PrincipalRef principal, AuditTarget target,
            WorkspaceImport batch, String relativePath) {
        WorkspaceImportFile targetFile = batch.files().stream()
                .filter(file -> file.relativePath().equals(relativePath))
                .findFirst()
                .orElseThrow(() -> reject(principal, target, ApiErrorCode.WORKSPACE_NOT_FOUND,
                        "参考文件不存在或不在当前导入批次中", false));
        WorkspaceImportStorage objects = importStorage.getIfAvailable();
        if (objects == null) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                    "导入资料私有存储暂不可用", true);
        }
        WorkspaceImportLease lease;
        try {
            lease = importRows.acquire(batch.scope(), batch.id(), WorkspaceImportLease.Kind.READ,
                            IMPORT_READ_LEASE_TTL, clock.instant())
                    .orElseThrow(() -> reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                            "导入资料正在回收或读取并发已满，请稍后重试", false));
        } catch (WorkspaceContextException known) {
            throw known;
        } catch (DataAccessException cause) {
            throw infrastructure(principal, target, ApiErrorCode.PERSISTENCE_UNAVAILABLE,
                    "导入资料租约服务暂不可用，请稍后重试", cause);
        }

        byte[] raw = null;
        try {
            long deadline = System.nanoTime() + policy.getReadTimeout().toNanos();
            raw = objects.readVerified(batch, targetFile);
            if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                        "导入资料读取超时或已中断，请稍后重试", false);
            }
            if (raw.length > policy.getMaxFileBytes()) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_LIMIT_EXCEEDED,
                        "导入文件大小超出当前读取预算", true);
            }
            String content;
            try {
                content = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(raw))
                        .toString();
            } catch (CharacterCodingException failure) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_INVALID,
                        "导入文件必须为合法 UTF-8 纯文本", true);
            }
            if (content.chars().anyMatch(ch -> Character.isISOControl(ch) && ch != '\n' && ch != '\r' && ch != '\t')) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_INVALID,
                        "导入文件包含受限控制字符，无法预览", true);
            }
            // 读取后复核撤销/期限并续约，封住读中撤销或租约过期后被并发回收的竞态窗口。
            var latest = importRows.find(batch.scope(), batch.id()).orElse(null);
            if (latest == null || !latest.usable(clock.instant()) || !latest.manifestDigest().equals(batch.manifestDigest())) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_REVOKED,
                        "原导入资料已撤销或过期，请新建会话", true);
            }
            if (!importRows.renew(batch.scope(), batch.id(), lease.token(), IMPORT_READ_LEASE_TTL, clock.instant())) {
                throw reject(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                        "原导入读取租约已失效，请重新读取", false);
            }
            return new VerifiedText(content, targetFile.sha256());
        } catch (WorkspaceContextException known) {
            throw known;
        } catch (IOException | RuntimeException cause) {
            throw infrastructure(principal, target, ApiErrorCode.WORKSPACE_CONTEXT_UNAVAILABLE,
                    "导入资料校验或解密失败，请联系管理员", cause);
        } finally {
            if (raw != null) {
                Arrays.fill(raw, (byte) 0);
            }
            try {
                importRows.release(batch.scope(), batch.id(), lease.token());
            } catch (RuntimeException releaseFailure) {
                log.warn("operation=WORKSPACE_PREVIEW_LEASE_RELEASE tenantId={} principalId={} resourceType={} resourceId={} exceptionType={}",
                        principal.tenantId(), principal.principalId(), target.resourceType(), target.resourceId(),
                        releaseFailure.getClass().getSimpleName());
            }
        }
    }

    private void validateListParameters(PrincipalRef principal, AuditTarget target, String directory, int limit) {
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "目录分页大小必须在 1 至 100 之间", false);
        }
        if (directory != null && !directory.isEmpty() && !WorkspaceContextProperties.safeRelative(directory)) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "参考目录路径不合法", true);
        }
    }

    private String validateQuery(PrincipalRef principal, AuditTarget target, String query) {
        if (query == null || query.isBlank() || query.length() > MAX_QUERY_LENGTH
                || query.chars().anyMatch(Character::isISOControl)) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "搜索关键词不能为空且不能包含控制字符", false);
        }
        return query.trim();
    }

    private void validateReadParameters(PrincipalRef principal, AuditTarget target, String path, int offset, int maxBytes) {
        if (!WorkspaceContextResource.safePath(path)) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "参考文件路径不合法", true);
        }
        if (offset < 0 || maxBytes < MIN_TEXT_BYTES || maxBytes > MAX_TEXT_BYTES) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "文件预览读取范围不合法", false);
        }
    }

    private WorkspaceSelection.Mode parseDraftMode(PrincipalRef principal, AuditTarget target, String rawMode) {
        if (rawMode == null || rawMode.isBlank()) {
            return WorkspaceSelection.Mode.DEFAULT;
        }
        try {
            return WorkspaceSelection.Mode.valueOf(rawMode.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "不支持的参考资料来源模式", false);
        }
    }

    private UUID parseWorkspaceId(PrincipalRef principal, AuditTarget target, String rawWorkspaceId) {
        if (rawWorkspaceId == null || rawWorkspaceId.isBlank()) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "选择登记目录预览时必须提供目录标识", false);
        }
        try {
            return UUID.fromString(rawWorkspaceId.trim());
        } catch (IllegalArgumentException invalid) {
            throw reject(principal, target, ApiErrorCode.WORKSPACE_SELECTION_INVALID,
                    "参考目录标识格式不合法", false);
        }
    }

    private void recordReadAudit(PrincipalRef principal, AuditTarget target, WorkspaceSelection.Mode mode,
            int returnedBytes, boolean redacted) {
        try {
            audit.appendControlled(principal.tenantId(), principal.principalId(), target.operation(),
                    target.resourceType(), target.resourceId().toString(), "SUCCEEDED",
                    "mode=" + mode + " bytes=" + returnedBytes + " redacted=" + redacted);
        } catch (AuditPersistenceException cause) {
            throw auditUnavailable(principal, target, cause);
        }
    }

    private WorkspaceContextException reject(PrincipalRef principal, AuditTarget target, ApiErrorCode code,
            String message, boolean requireAudit) {
        String errorId = UUID.randomUUID().toString();
        if (requireAudit) {
            try {
                audit.appendControlled(principal.tenantId(), principal.principalId(), target.operation() + "_DENIED",
                        target.resourceType(), target.resourceId().toString(), "DENIED",
                        "code=" + code + " errorId=" + errorId);
            } catch (AuditPersistenceException cause) {
                throw auditUnavailable(principal, target, cause);
            }
        }
        log.warn("errorId={} operation={} errorCode={} tenantId={} principalId={} resourceType={} resourceId={}",
                errorId, target.operation(), code, principal.tenantId(), principal.principalId(),
                target.resourceType(), target.resourceId());
        var failure = new WorkspaceContextException(code, message, errorId);
        failure.claimDiagnostic();
        return failure;
    }

    private WorkspaceContextException infrastructure(PrincipalRef principal, AuditTarget target,
            ApiErrorCode code, String message, Exception cause) {
        String errorId = UUID.randomUUID().toString();
        // 仅保留脱敏后的安全异常与堆栈位置，不把可能含主机绝对路径或凭据的原始异常消息写入日志或审计。
        var safe = new IllegalStateException(message);
        safe.setStackTrace(cause.getStackTrace());
        log.error("errorId={} operation={} errorCode={} tenantId={} principalId={} resourceType={} resourceId={} causeType={}",
                errorId, target.operation(), code, principal.tenantId(), principal.principalId(),
                target.resourceType(), target.resourceId(), cause.getClass().getSimpleName(), safe);
        var failure = new WorkspaceContextException(code, message, errorId);
        failure.claimDiagnostic();
        return failure;
    }

    private WorkspaceContextException auditUnavailable(PrincipalRef principal, AuditTarget target,
            AuditPersistenceException cause) {
        String errorId = UUID.randomUUID().toString();
        var safe = new IllegalStateException("参考资料预览审计服务不可用");
        safe.setStackTrace(cause.getStackTrace());
        log.error("errorId={} operation={} errorCode=AUDIT_UNAVAILABLE tenantId={} principalId={} resourceType={} resourceId={}",
                errorId, target.operation(), principal.tenantId(), principal.principalId(),
                target.resourceType(), target.resourceId(), safe);
        var failure = new WorkspaceContextException(ApiErrorCode.AUDIT_UNAVAILABLE,
                "参考资料预览审计服务暂不可用，请联系管理员", errorId);
        failure.claimDiagnostic();
        return failure;
    }

    private record AuditTarget(String resourceType, UUID resourceId, String operation) {}

    private record ManifestEntry(String path, long sizeBytes, boolean readable) {}

    private record VerifiedText(String content, String sha256) {}

    private record ResolvedSource(
            WorkspaceSelection.Mode mode,
            WorkspaceContextProperties.Binding serverBinding,
            WorkspaceImport importedBatch,
            List<ManifestEntry> entries) {
        private static ResolvedSource empty(WorkspaceSelection.Mode mode) {
            return new ResolvedSource(mode, null, null, List.of());
        }

        private static ResolvedSource server(WorkspaceSelection.Mode mode, WorkspaceContextProperties.Binding binding) {
            var entries = binding.files().stream()
                    .map(path -> new ManifestEntry(path, -1L, true))
                    .toList();
            return new ResolvedSource(mode, binding, null, entries);
        }

        private static ResolvedSource imported(WorkspaceImport batch) {
            var entries = batch.files().stream()
                    .map(file -> new ManifestEntry(file.relativePath(), file.sizeBytes(), batch.uploaded().contains(file.id())))
                    .toList();
            return new ResolvedSource(WorkspaceSelection.Mode.IMPORTED, null, batch, entries);
        }
    }

    /**
     * 参考资料虚拟目录中的单个条目元数据（不包含任何宿主路径或正文）。
     *
     * @param name 当前层级展示名称
     * @param path 相对参考根的安全路径标识
     * @param kind 条目类型，固定为 {@code DIRECTORY} 或 {@code FILE}
     * @param sizeBytes 已知文件字节数；不扫盘的服务器登记文件为 {@code -1}，目录为 {@code 0}
     * @param readable 当前条目是否可发起正文预览
     */
    public record Item(String name, String path, String kind, long sizeBytes, boolean readable) {}

    /**
     * 参考资料虚拟目录列表响应，结构与项目文件列表保持一致以便前端复用浏览组件。
     *
     * @param items 按目录优先、文件名升序排列的条目列表
     * @param nextCursor 下一页游标；参考资料有界（最多 8 个文件），当前恒为空串
     */
    public record Tree(List<Item> items, String nextCursor) {
        public Tree {
            items = List.copyOf(items);
            nextCursor = nextCursor == null ? "" : nextCursor;
        }
    }

    /**
     * 参考资料文件名搜索命中项；{@link #toString()} 不输出任何内容片段。
     *
     * @param path 命中的声明文件相对路径
     * @param contentMatch 是否命中正文，当前只做路径搜索，固定为 {@code false}
     * @param excerpt 脱敏摘要片段，当前路径搜索为空串
     */
    public record Match(String path, boolean contentMatch, String excerpt) {
        @Override
        public String toString() {
            return "Match[受保护的参考资料搜索结果]";
        }
    }

    /**
     * 参考资料搜索响应。
     *
     * @param matches 命中的声明文件列表
     * @param partial 是否因预算提前截断，当前有界集合固定为 {@code false}
     * @param scanned 本次扫描的声明文件数量
     * @param skipped 被跳过的条目数量
     */
    public record Search(List<Match> matches, boolean partial, int scanned, int skipped) {
        public Search {
            matches = List.copyOf(matches);
        }
    }

    /**
     * 参考资料脱敏文本分片响应；{@link #toString()} 不包含正文，避免日志误泄露。
     *
     * @param path 声明文件相对路径
     * @param sha256 原已校验文本的 SHA-256 小写十六进制摘要，用于分页版本一致性核对
     * @param totalBytes 脱敏后 UTF-8 文本的总字节数
     * @param offset 本次分片在脱敏文本中的起始字节偏移
     * @param nextOffset 本次分片结束位置（位于 UTF-8 码点边界），用于续读下一片段
     * @param hasMore 是否仍有后续片段
     * @param redacted 返回文本是否触发了敏感信息脱敏替换
     * @param content 当前分片的脱敏 UTF-8 正文
     */
    public record Text(
            String path,
            String sha256,
            int totalBytes,
            int offset,
            int nextOffset,
            boolean hasMore,
            boolean redacted,
            String content) {
        @Override
        public String toString() {
            return "Text[path=" + path + ", offset=" + offset + ", nextOffset=" + nextOffset + ", redacted=" + redacted + "]";
        }
    }
}
