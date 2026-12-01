package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.AgentProgressEvent;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ClientProjectBinding;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.ConversationMessage;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.domain.ConversationRunResult;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessagePageRequest;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ConversationMessageRepository;
import com.cmagent.core.repository.ConversationRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 编排会话、消息、Run 与 Runtime 的分段提交边界。
 *
 * <p>USER 消息和 {@code RUNNING} Run 在短事务中共同提交，随后才调用模型；模型调用绝不持有数据库事务。
 * 最终 Run 与 assistant/待审批快照在另一个短事务共同提交；停止与完成在单实例共享运行锁内竞争。
 * 模型或基础设施失败不会伪造 assistant 回复，已成功提交的 USER 消息仍保留。</p>
 */
@Service
public class ConversationService {
    /** 项目启用时才装配，首发不走旧工作区默认选择；关闭后仍由来源闸门拒绝4。 */
    private LocalProjectRunService projectRuns;
    @org.springframework.beans.factory.annotation.Autowired
    void configureProjectRuns(org.springframework.beans.factory.ObjectProvider<LocalProjectRunService> provider) { projectRuns = provider.getIfAvailable(); }
    /** 已配对设备项目来源与 Server 本机项目互斥装配使用。 */
    private ClientProjectRunService clientProjectRuns;
    @org.springframework.beans.factory.annotation.Autowired
    void configureClientProjectRuns(org.springframework.beans.factory.ObjectProvider<ClientProjectRunService> provider) {
        clientProjectRuns = provider.getIfAvailable();
    }
    /** 仅Spring完整装配开启新来源闸门；旧手工装配仍被创建入口限制为旧模式。 */
    private WorkspaceImportAccess importAccess;
    @org.springframework.beans.factory.annotation.Autowired
    void configureImportAccess(WorkspaceImportAccess access) { this.importAccess = access; }
    private final ConversationRepository conversationRepository;
    private final ConversationMessageRepository messageRepository;
    private final AgentDefinitionRepository agentRepository;
    private final RunRepository runRepository;
    private final RunPersistenceService runPersistenceService;
    private final RunExecutionService executionService;
    private final ToolApprovalService approvalService;
    private final ConversationPromptComposer promptComposer;
    /** 跨 Agent 默认只转交有来源证据的纯文本答复，工具调用记录用于排除受限内容。 */
    private com.cmagent.core.repository.ToolCallRepository toolCalls;

    @org.springframework.beans.factory.annotation.Autowired
    void configureHistoryToolCalls(com.cmagent.core.repository.ToolCallRepository repository) { toolCalls = repository; }
    /** 与首发共用控制锁和 JDBC 行锁，绑定更新不能穿过消息创建边界。 */
    private WorkspaceSelectionService workspaceSelections;

    @org.springframework.beans.factory.annotation.Autowired
    void configureWorkspaceSelections(WorkspaceSelectionService service) { this.workspaceSelections = service; }

    /** 本机客户端仅在功能启用并装配服务时可用；旧手工测试装配保持无设备能力。 */
    private LocalClientAuthorizationService localClients;
    @org.springframework.beans.factory.annotation.Autowired
    void configureLocalClients(org.springframework.beans.factory.ObjectProvider<LocalClientAuthorizationService> provider) {
        localClients = provider.getIfAvailable();
    }

    /** 会话重命名和软删除审计；使用可选装配保持旧手工测试构造器兼容。 */
    private com.cmagent.server.audit.AuditAppender auditAppender;
    @org.springframework.beans.factory.annotation.Autowired
    void configureAuditAppender(org.springframework.beans.factory.ObjectProvider<com.cmagent.server.audit.AuditAppender> provider) {
        auditAppender = provider.getIfAvailable();
    }

    private final SensitiveDataRedactor redactor;
    private final TransactionTemplate transactionTemplate;

    /**
     * 创建会话编排服务。
     *
     * @param conversationRepository 会话元数据仓储
     * @param messageRepository 会话消息仓储
     * @param agentRepository 用于在可信租户内校验 Agent
     * @param runRepository 查询历史消息关联 Run 的终态
     * @param runPersistenceService 创建并收口运行记录
     * @param executionService 调用受治理 Runtime
     * @param approvalService 阻止同会话并发消息并保存 Runtime ASK 审批
     * @param promptComposer 构造受限历史上下文
     * @param redactor 在持久化、展示及非本机模型调用前清理文本
     * @param transactionTemplate JDBC 模式的短事务模板；内存模式可为空
     */
    public ConversationService(
            ConversationRepository conversationRepository,
            ConversationMessageRepository messageRepository,
            AgentDefinitionRepository agentRepository,
            RunRepository runRepository,
            RunPersistenceService runPersistenceService,
            RunExecutionService executionService,
            ToolApprovalService approvalService,
            ConversationPromptComposer promptComposer,
            SensitiveDataRedactor redactor,
            @Nullable TransactionTemplate transactionTemplate
    ) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.agentRepository = agentRepository;
        this.runRepository = runRepository;
        this.runPersistenceService = runPersistenceService;
        this.executionService = executionService;
        this.approvalService = approvalService;
        this.promptComposer = promptComposer;
        this.redactor = redactor;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 为当前主体在指定 Agent 下创建空会话。
     *
     * @param principal 已认证主体，租户只能从该可信上下文取得
     * @param agentId 目标 Agent 标识
     * @return 使用默认标题的新会话
     * @throws ResponseStatusException Agent 不属于当前租户或不存在时抛出 404
     */
    public Conversation create(PrincipalRef principal, UUID agentId) {
        return create(principal, agentId, null);
    }

    /**
     * 创建会话并原子保存选择；无请求体保持 DEFAULT。正文读取不在此短事务内执行。
     * @param principal 可信认证主体
     * @param agentId 当前租户 Agent
     * @param selection 可省略的逻辑目录选择
     * @return 新空会话
     */
    public Conversation create(PrincipalRef principal, UUID agentId, com.cmagent.core.domain.WorkspaceSelection selection) {
        // 手工装配旧服务只兼容 DEFAULT，不能静默忽略调用方显式选择的资料边界。
        if (workspaceSelections == null && selection != null && selection.mode() != com.cmagent.core.domain.WorkspaceSelection.Mode.DEFAULT)
            throw new IllegalStateException("当前服务未装配工作区选择能力");
        requireAgent(principal, agentId);
        return inTransaction(() -> {
            Instant now = Instant.now();
            UUID id = UUID.randomUUID();
            var binding = workspaceSelections == null ? null : workspaceSelections.newConversation(principal, agentId, id, selection);
            if (binding != null) workspaceSelections.saveNewConversation(binding);
            try {
                var created=new Conversation(id,principal.tenantId(),agentId,Conversation.DEFAULT_TITLE,principal.principalId(),now,now);
                return binding!=null && binding.selection().mode()==com.cmagent.core.domain.WorkspaceSelection.Mode.IMPORTED
                        ? conversationRepository.saveWithWorkspaceProtocol(principal.tenantId(),created,3)
                        : conversationRepository.save(principal.tenantId(),created);
            } catch (RuntimeException failure) {
                // memory 没有数据库回滚，预存选择失败不能遗留半个会话；补偿失败保留原故障为 suppressed。
                try { if (binding != null) workspaceSelections.abandonNewConversation(binding); }
                catch (RuntimeException cleanup) { cleanup.addSuppressed(failure); throw cleanup; }
                throw failure;
            }
        });
    }

    /**
     * 查询会话参考资料绑定视图，并附带服务端权威的“已有消息项目会话首次延迟补绑”准入判定。
     *
     * @param principal 已认证可信主体
     * @param agentId 当前 Agent 标识
     * @param conversationId 会话标识
     * @return 当前绑定的安全只读视图
     */
    public WorkspaceSelectionService.View describeWorkspace(PrincipalRef principal, UUID agentId, UUID conversationId) {
        if (workspaceSelections == null) {
            throw new IllegalStateException("当前服务未装配工作区选择能力");
        }
        Conversation conversation = get(principal, agentId, conversationId);
        return workspaceSelections.describe(principal, conversation, () -> resolveDeferredBindState(principal, conversation));
    }

    /**
     * 条件改绑与首发使用相同锁顺序；跨实例由 Repository 行锁串行化，事务不包含文件或模型调用。
     *
     * <p>已有消息但尚未附加额外参考资料的固定 Agent 项目会话会在持有会话锁之后再复核
     * 无活动 Run、无待审批及项目 {@code ACTIVE} 状态，允许首次延迟补绑一次并立即锁定。</p>
     *
     * @param principal 可信主体
     * @param agentId 当前 Agent
     * @param conversationId 会话标识
     * @param selection 显式新选择
     * @param expectedVersion 最后读取的版本
     * @return 保存后的安全视图
     */
    public WorkspaceSelectionService.View updateWorkspace(PrincipalRef principal, UUID agentId, UUID conversationId,
            com.cmagent.core.domain.WorkspaceSelection selection, long expectedVersion) {
        return executionService.controls().withConversation(conversationId, () -> inTransaction(() -> {
            Conversation conversation = get(principal, agentId, conversationId);
            return workspaceSelections.update(principal, conversation, selection, expectedVersion,
                    () -> resolveDeferredBindState(principal, conversation));
        }));
    }

    /**
     * 计算固定 Agent 项目会话中途首次补绑额外参考资料的服务端准入状态。
     *
     * <p>此检查全程只读且不加项目行锁，仅在项目会话存在历史消息且当前未绑定额外资料时触发；
     * 既确保运行/审批期间和已归档项目无法补绑，又避免在会话行锁内引入反向锁序。</p>
     */
    private WorkspaceSelectionService.DeferredBindState resolveDeferredBindState(
            PrincipalRef principal, Conversation conversation) {
        if (conversation.agentId() == null) {
            return WorkspaceSelectionService.DeferredBindState.DISABLED;
        }
        int protocol = conversationRepository.supportsWorkspaceProtocol()
                ? conversationRepository.workspaceProtocol(principal.tenantId(), conversation.agentId(), conversation.id())
                : 0;
        boolean localProject = protocol == LocalProjectBinding.PROTOCOL
                || conversationRepository.hasLocalProjectSource(principal.tenantId(), conversation.agentId(), conversation.id());
        boolean clientProject = protocol == ClientProjectBinding.PROTOCOL
                || conversationRepository.hasClientProjectSource(principal.tenantId(), conversation.agentId(), conversation.id());
        if (!localProject && !clientProject) {
            return WorkspaceSelectionService.DeferredBindState.DISABLED;
        }
        if (localProject && clientProject) {
            return WorkspaceSelectionService.DeferredBindState.BLOCKED_PROJECT_INACTIVE;
        }
        if (activeResolved(principal, conversation) != null
                || (approvalService != null && approvalService.hasPending(principal, conversation.agentId(), conversation.id()))) {
            return WorkspaceSelectionService.DeferredBindState.BLOCKED_ACTIVE_RUN;
        }
        if (localProject) {
            return projectRuns != null && projectRuns.isProjectActive(principal, conversation)
                    ? WorkspaceSelectionService.DeferredBindState.ALLOWED
                    : WorkspaceSelectionService.DeferredBindState.BLOCKED_PROJECT_INACTIVE;
        }
        return clientProjectRuns != null && clientProjectRuns.isProjectActive(principal, conversation)
                ? WorkspaceSelectionService.DeferredBindState.ALLOWED
                : WorkspaceSelectionService.DeferredBindState.BLOCKED_PROJECT_INACTIVE;
    }

    /**
     * 读取当前租户、指定 Agent 下的会话。
     *
     * <p>跨租户和跨 Agent 均统一返回 404，避免泄露会话是否存在。</p>
     */
    public Conversation get(PrincipalRef principal, UUID agentId, UUID conversationId) {
        var conversation = conversationRepository.findByTenantAndAgentAndId(
                        principal.tenantId(), agentId, conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"));
        int protocol = conversationRepository.workspaceProtocol(principal.tenantId(), agentId, conversationId);
        boolean clientSource = protocol == ClientProjectBinding.PROTOCOL
                || conversationRepository.hasClientProjectSource(principal.tenantId(), agentId, conversationId);
        if (!clientSource && importAccess != null) {
            importAccess.conversation(principal, conversation);
        }
        if (clientProjectRuns != null && clientSource) {
            clientProjectRuns.verifyConversation(principal, conversation);
        }
        return conversation;
    }

    /**
     * 解析稳定会话编号，用原持久化来源校验访问。客户端的下一轮 Agent 不能改变该来源。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @return 当前主体可访问的会话
     * @throws ResponseStatusException 会话不存在或不属于当前租户
     */
    public Conversation getById(PrincipalRef principal, UUID conversationId) {
        var source = conversationRepository.findByTenantAndId(principal.tenantId(), conversationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"));
        if (importAccess == null) throw new IllegalStateException("会话来源访问服务未装配");
        importAccess.conversation(principal, source);
        return source;
    }

    /**
     * 在建立 SSE 前验证选定 Agent 和原会话来源。本机项目沿用既有请求来源和活目录检查。
     *
     * @param principal 当前认证主体
     * @param selectedAgentId 本轮执行目标，必须属于当前租户
     * @param conversationId 原会话编号
     * @return 服务端核验后的会话
     */
    public Conversation verifySelectedAgent(PrincipalRef principal, UUID selectedAgentId, UUID conversationId) {
        var source = getById(principal, conversationId);
        agentRepository.findByTenantAndId(principal.tenantId(), selectedAgentId)
                .filter(com.cmagent.core.domain.AgentDefinition::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent 不存在或已停用"));
        if (projectRuns != null && (conversationRepository.hasLocalProjectSource(principal.tenantId(), source.agentId(), source.id())
                || conversationRepository.workspaceProtocol(principal.tenantId(), source.agentId(), source.id())
                    == LocalProjectBinding.PROTOCOL)) {
            projectRuns.verifyMessageRequest(principal, source, null);
        }
        return source;
    }

    /**
     * 在HTTP线程创建SSE之前复核项目来源和本机请求；普通会话仍保留原异步错误合同。
     * @param principal JWT 认证主体
     * @param agentId 路由 Agent
     * @param conversationId 路由会话
     * @param expectedProjectId 可选的同机项目一致性检查，不能改变会话绑定
     */
    public void verifyProjectRequest(PrincipalRef principal, UUID agentId, UUID conversationId, UUID expectedProjectId) {
        var conversation = conversationRepository.findByTenantAndAgentAndId(principal.tenantId(), agentId, conversationId).orElse(null);
        int protocol = conversation == null ? 0
                : conversationRepository.workspaceProtocol(principal.tenantId(), agentId, conversationId);
        if (conversation != null && (protocol == com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                || conversationRepository.hasLocalProjectSource(principal.tenantId(), agentId, conversationId))) {
            if (projectRuns == null) throw new IllegalStateException("当前服务不支持项目会话来源核验");
            projectRuns.verifyMessageRequest(principal, conversation, expectedProjectId);
            return;
        }
        if (conversation != null && (protocol == ClientProjectBinding.PROTOCOL
                || conversationRepository.hasClientProjectSource(principal.tenantId(), agentId, conversationId))) {
            if (clientProjectRuns == null) throw new IllegalStateException("当前服务不支持设备项目会话来源核验");
            clientProjectRuns.verifyConversation(principal, conversation);
        }
        if (expectedProjectId != null) {
            if (conversation == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
            // 先核验普通会话可见性，不能用 projectId 探测受保护的导入会话或设备项目会话。
            if (importAccess != null) importAccess.conversation(principal, conversation);
            throw new RunControlException(com.cmagent.api.ApiErrorCode.PROJECT_BINDING_CONFLICT,
                    "当前会话未绑定同机项目，请选择项目下的会话");
        }
    }

    /**
     * 在提交 HTTP 或 SSE 响应前预检本轮附带的项目文件相对路径引用。
     *
     * <p>此预检让非法路径或非项目会话传参在同步 HTTP 边界即返回结构化 400 与统一 {@code errorId}；
     * 实际运行时 {@link #sendResolved} 仍会基于已锁定的项目绑定再做一次权威校验。</p>
     *
     * @param principal 已认证可信主体
     * @param agentId 路由 Agent 标识，原生项目入口可为空
     * @param conversationId 目标会话标识
     * @param selectedAgent 是否使用跨 Agent 续聊入口
     * @param localClient 本轮是否选择了配对设备授权
     * @param referencedPaths 请求体附带的项目相对路径列表
     * @param errorId 与请求关联的统一错误编号
     * @return 规范化且去重后的合法相对路径列表
     */
    public List<String> verifyReferencedPaths(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            boolean selectedAgent,
            LocalClientRunSelection localClient,
            List<String> referencedPaths,
            String errorId
    ) {
        if (referencedPaths == null || referencedPaths.isEmpty()) {
            return List.of();
        }
        Conversation conversation = selectedAgent
                ? getById(principal, conversationId)
                : get(principal, agentId, conversationId);
        return ProjectFileReferenceValidator.validate(
                referencedPaths,
                isProjectConversationSource(principal, conversation),
                localClient != null,
                principal,
                conversationId,
                errorId);
    }

    private boolean isProjectConversationSource(PrincipalRef principal, Conversation conversation) {
        if (conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT
                || conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.CLIENT_PROJECT) {
            return true;
        }
        if (conversationRepository.hasLocalProjectSource(principal.tenantId(), conversation.agentId(), conversation.id())
                || conversationRepository.hasClientProjectSource(principal.tenantId(), conversation.agentId(), conversation.id())) {
            return true;
        }
        if (!conversationRepository.supportsWorkspaceProtocol()) {
            return false;
        }
        int protocol = conversationRepository.workspaceProtocol(principal.tenantId(), conversation.agentId(), conversation.id());
        return protocol == LocalProjectBinding.PROTOCOL || protocol == ClientProjectBinding.PROTOCOL;
    }

    /**
     * 按稳定复合游标列出当前主体可见的 Agent 会话。
     */
    public List<Conversation> list(
            PrincipalRef principal, UUID agentId, ConversationPageRequest pageRequest) {
        requireAgent(principal, agentId);
        return importAccess == null ? conversationRepository.listByTenantAndAgent(principal.tenantId(), agentId, pageRequest)
                : conversationRepository.listVisible(principal.tenantId(), agentId, principal.principalId(), pageRequest);
    }

    /**
     * 汇总当前认证主体的独立会话。项目会话继续从各自受保护的项目入口列表加载。
     *
     * @param principal 认证主体
     * @param pageRequest 当前可见列表的分页条件
     * @return 各 Agent 下可见的独立会话
     */
    public List<Conversation> listStandalone(PrincipalRef principal, ConversationPageRequest pageRequest) {
        return conversationRepository.listStandalone(principal.tenantId(), principal.principalId(), pageRequest);
    }

    /**
     * 按关键词在当前认证主体可见的独立会话范围内检索标题和消息正文。
     *
     * @param principal 当前可信认证主体，租户与可见范围严格来自认证上下文
     * @param query 搜索关键词；空白时回退为常规独立会话列表
     * @param limit 最大返回数量（1 到 100）
     * @return 按最后活动时间倒序排列的匹配会话列表
     */
    public List<Conversation> searchStandalone(PrincipalRef principal, String query, int limit) {
        if (limit < 1 || limit > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit 必须在 1 到 100 之间");
        }
        String normalized = query == null ? "" : query.trim();
        if (normalized.isEmpty()) {
            return listStandalone(principal, new ConversationPageRequest(limit, null, null));
        }
        if (normalized.length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "搜索关键词长度不能超过 200");
        }
        return conversationRepository.searchStandalone(principal.tenantId(), principal.principalId(), normalized, limit);
    }

    /**
     * 在可信租户与归属边界内重命名会话标题，并记录安全审计。
     *
     * <p>只有会话创建者或拥有 {@code agent:write} 权限的同租户主体可以重命名；项目与导入会话额外受
     * {@link #getById(PrincipalRef, UUID)} 的严格来源可见性校验约束。</p>
     *
     * @param principal 当前可信认证主体
     * @param conversationId 目标会话标识
     * @param rawTitle 新标题，规范化后不能为空且不超过 120 个字符
     * @return 更新后的会话记录
     */
    public Conversation rename(PrincipalRef principal, UUID conversationId, String rawTitle) {
        String normalized = rawTitle == null ? "" : rawTitle.strip().replaceAll("\\s+", " ");
        if (normalized.isEmpty() || normalized.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话标题长度必须在 1 到 120 个字符之间");
        }
        String safeTitle = redactor.redact(normalized);
        if (safeTitle.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话标题不能为空");
        }
        if (safeTitle.length() > 120) {
            safeTitle = safeTitle.substring(0, 120);
        }
        final String targetTitle = safeTitle;
        Conversation source = resolveMutableConversation(principal, conversationId, "CONVERSATION_RENAME");
        return executionService.controls().withConversation(conversationId, () -> inTransaction(() -> {
            Conversation renamed = conversationRepository.touch(
                    principal.tenantId(), source.id(), targetTitle, Instant.now());
            if (auditAppender != null) {
                auditAppender.append(principal.tenantId(), principal.principalId(), "CONVERSATION_RENAME",
                        "CONVERSATION", source.id().toString(), "SUCCEEDED", "会话已重命名");
            }
            return renamed;
        }));
    }

    /**
     * 在确认无活动运行和待处理审批后，对会话执行软删除并记录安全审计。
     *
     * <p>历史 Run、消息与审计事件通过非级联外键引用 {@code conversations}，因此必须使用软删除而非物理删除；
     * 存在活动运行或待审批项时拒绝删除并返回冲突状态，避免中断中的执行失去管理入口。</p>
     *
     * @param principal 当前可信认证主体
     * @param conversationId 目标会话标识
     */
    public void delete(PrincipalRef principal, UUID conversationId) {
        Conversation source = resolveMutableConversation(principal, conversationId, "CONVERSATION_DELETE");
        executionService.controls().withConversation(conversationId, () -> inTransaction(() -> {
            if (activeResolved(principal, source) != null) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.RUN_CONTROL_CONFLICT,
                        "当前会话仍有未结束运行，请先停止后再删除");
            }
            approvalService.requireNoPending(principal, source.agentId(), conversationId);
            boolean deleted = conversationRepository.softDelete(principal.tenantId(), source.id(), Instant.now());
            if (!deleted) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
            }
            if (auditAppender != null) {
                auditAppender.append(principal.tenantId(), principal.principalId(), "CONVERSATION_DELETE",
                        "CONVERSATION", source.id().toString(), "SUCCEEDED", "会话已删除");
            }
            return Boolean.TRUE;
        }));
    }

    private Conversation resolveMutableConversation(PrincipalRef principal, UUID conversationId, String eventType) {
        Conversation source = importAccess != null
                ? getById(principal, conversationId)
                : conversationRepository.findByTenantAndId(principal.tenantId(), conversationId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"));
        // 仅允许会话创建者或具备管理写权限的主体修改/删除，防止普通只运行成员误删他人共享会话。
        boolean isOwner = principal.principalId().equals(source.createdBy());
        boolean isManager = principal.permissions() != null && principal.permissions().contains("agent:write");
        if (!isOwner && !isManager) {
            if (auditAppender != null) {
                auditAppender.append(principal.tenantId(), principal.principalId(), eventType,
                        "CONVERSATION", source.id().toString(), "DENIED", "仅会话创建者或管理员可操作该会话");
            }
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅会话创建者或管理员可操作该会话");
        }
        return source;
    }

    /**
     * 为输入区恢复默认选择，实际发送仍由用户可改选且须重新核验 Agent。
     *
     * @param principal 当前认证主体
     * @param source 已核验的原会话
     * @return 最近一轮的 Agent，原生项目未选过时为空
     */
    public UUID lastAgent(PrincipalRef principal, Conversation source) {
        return messageRepository.listRecent(principal.tenantId(), source.id(), 1).stream()
                .filter(message -> message.runId() != null)
                .map(message -> runResolved(principal, source, message.runId()))
                .map(RunRecord::agentId).filter(Objects::nonNull).findFirst().orElse(source.agentId());
    }

    /**
     * 在读取消息前校验会话归属，防止消息 Repository 仅按会话标识查询时绕过 Agent 边界。
     */
    public List<ConversationMessage> messages(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            MessagePageRequest pageRequest
    ) {
        return messagesResolved(principal, get(principal, agentId, conversationId), pageRequest);
    }

    /**
     * 读取同一会话跨 Agent 的消息，以原会话和各 Run 的真实来源复核权限。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @param pageRequest 消息分页条件
     * @return 当前会话的消息页
     */
    public List<ConversationMessage> messagesById(PrincipalRef principal, UUID conversationId, MessagePageRequest pageRequest) {
        return messagesResolved(principal, getById(principal, conversationId), pageRequest);
    }

    private List<ConversationMessage> messagesResolved(PrincipalRef principal, Conversation source, MessagePageRequest pageRequest) {
        var page = messageRepository.list(principal.tenantId(), source.id(), pageRequest);
        // 历史使用各 Run 实际 Agent 校验；不能用下一轮的选择为旧项目或导入运行授权。
        if (importAccess != null) for (var message : page) {
            if (message.runId() != null) verifyResolvedRun(principal, source, findConversationRun(principal, source, message.runId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "消息关联的运行不存在")));
        }
        return page;
    }

    /**
     * 追加用户消息、执行本轮 Runtime，并在收到最终安全快照时追加 assistant 消息。
     *
     * <p>启动回调只会在 USER 消息和 {@code RUNNING} Run 已成功提交后触发，因此 SSE 客户端可安全回放其
     * 关联标识。当前 USER 消息不会进入本轮历史，避免输入重复；历史关联失败 Run 会传给提示词编排器作
     * 显式标记。Runtime 的异常由既有运行服务负责诊断和失败收口，本方法不会补写虚假的 assistant 消息。</p>
     *
     * @param principal 已认证主体，提供唯一可信 tenant
     * @param agentId 当前会话绑定的 Agent 标识
     * @param conversationId 目标会话标识
     * @param input 原始用户输入
     * @param startedConsumer USER 消息与 Run 提交后的通知消费者
     * @param deltaConsumer Runtime 输出已脱敏文本增量的消费者
     * @return 用户消息、运行结果与可选 assistant 消息的关联结果
     */
    public ConversationRunResult send(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer
    ) {
        return send(principal, agentId, conversationId, input, startedConsumer, deltaConsumer, ignored -> {
        });
    }

    /**
     * 追加用户消息、执行本轮 Runtime，并向当前观察者发送受控思考与工具进度。
     *
     * <p>进度事件不会参与消息序号分配；只有 Runtime 最终安全快照会随 assistant 消息持久化，
     * 因此浏览器断开或临时事件丢失不会改变会话历史的权威结果。</p>
     *
     * @param principal 已认证主体，提供唯一可信 tenant
     * @param agentId 当前会话绑定的 Agent 标识
     * @param conversationId 目标会话标识
     * @param input 原始用户输入
     * @param startedConsumer USER 消息与 Run 提交后的通知消费者
     * @param deltaConsumer Runtime 输出已脱敏文本增量的消费者
     * @param progressConsumer Runtime 输出已脱敏执行进度的消费者
     * @return 用户消息、运行结果与可选 assistant 消息的关联结果
     */
    public ConversationRunResult send(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        return send(principal, agentId, conversationId, input, null, null, startedConsumer,
                deltaConsumer, progressConsumer);
    }

    /** 同步入口携带可选设备授权，旧调用和 JSON 未提供选择时保持无设备能力。 */
    public ConversationRunResult send(
            PrincipalRef principal, UUID agentId, UUID conversationId, String input,
            LocalClientRunSelection localClient) {
        return send(principal, agentId, conversationId, input, localClient, null,
                ignored -> { }, ignored -> { }, ignored -> { });
    }

    /**
     * 同步项目入口携带本轮授权方式；旧调用未提供模式时由项目快照采用高风险询问兼容值。
     */
    public ConversationRunResult send(
            PrincipalRef principal, UUID agentId, UUID conversationId, String input,
            LocalClientRunSelection localClient, OperationAuthorizationMode projectAuthorizationMode) {
        return send(principal, agentId, conversationId, input, localClient, projectAuthorizationMode, List.of(),
                ignored -> { }, ignored -> { }, ignored -> { });
    }

    /** 同步项目入口携带本轮授权方式与可选项目文件相对路径引用。 */
    public ConversationRunResult send(
            PrincipalRef principal, UUID agentId, UUID conversationId, String input,
            LocalClientRunSelection localClient, OperationAuthorizationMode projectAuthorizationMode,
            List<String> referencedPaths) {
        return send(principal, agentId, conversationId, input, localClient, projectAuthorizationMode, referencedPaths,
                ignored -> { }, ignored -> { }, ignored -> { });
    }

    /** 保留原设备授权完整重载；未显式提交项目模式时由项目会话采用高风险询问。 */
    public ConversationRunResult send(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            LocalClientRunSelection localClient,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        return send(principal, agentId, conversationId, input, localClient, null, List.of(),
                startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 追加消息并按本轮设备或项目选择创建单轮授权。
     *
     * <p>设备授权与项目或导入资料能力互斥。授权、USER 消息和 RUNNING Run 在同一短事务边界
     * 建立；Run 终态后立即撤销，审批等待期间保留供恢复。</p>
     */
    public ConversationRunResult send(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            LocalClientRunSelection localClient,
            OperationAuthorizationMode projectAuthorizationMode,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        return send(principal, agentId, conversationId, input, localClient, projectAuthorizationMode, List.of(),
                startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 追加消息并可选携带本轮引用的当前项目相对路径定位提示。
     *
     * @param principal 已认证可信主体
     * @param agentId 当前 Agent 标识
     * @param conversationId 目标会话标识
     * @param input 本轮用户输入
     * @param localClient 可选单轮配对设备授权
     * @param projectAuthorizationMode 可选本轮项目授权方式
     * @param referencedPaths 可选项目文件相对路径提示，仅项目会话且未选配对设备时允许
     * @param startedConsumer 事务提交后的启动通知
     * @param deltaConsumer 脱敏文本增量消费者
     * @param progressConsumer 脱敏执行进度消费者
     * @return 持久化的运行结果
     */
    public ConversationRunResult send(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            LocalClientRunSelection localClient,
            OperationAuthorizationMode projectAuthorizationMode,
            List<String> referencedPaths,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        Conversation conversation = get(principal, agentId, conversationId);
        return sendResolved(principal, conversation, conversation.agentId(), false, input, localClient,
                projectAuthorizationMode, referencedPaths, startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 使用项目入口核验后的来源启动原生项目会话；客户端不能提供或覆盖来源对象。
     * @param principal 可信认证主体
     * @param source 项目入口解析的项目会话
     * @param input 当前输入
     * @param mode 本轮授权方式
     * @param startedConsumer 启动事件消费者
     * @param deltaConsumer 输出增量消费者
     * @param progressConsumer 安全执行进度消费者
     * @return 持久化的运行结果
     */
    public ConversationRunResult sendProject(PrincipalRef principal, Conversation source, String input,
            OperationAuthorizationMode mode, Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer, Consumer<AgentProgressEvent> progressConsumer) {
        return sendProject(principal, source, input, mode, List.of(), startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 使用项目入口核验后的来源启动原生项目会话并可选附带项目文件相对路径提示。
     *
     * @param principal 可信认证主体
     * @param source 项目入口解析的项目会话
     * @param input 当前输入
     * @param mode 本轮授权方式
     * @param referencedPaths 可选项目相对路径定位提示
     * @param startedConsumer 启动事件消费者
     * @param deltaConsumer 输出增量消费者
     * @param progressConsumer 安全执行进度消费者
     * @return 持久化的运行结果
     */
    public ConversationRunResult sendProject(PrincipalRef principal, Conversation source, String input,
            OperationAuthorizationMode mode, List<String> referencedPaths,
            Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer, Consumer<AgentProgressEvent> progressConsumer) {
        var verified = requireProjectConversation(principal, source);
        return sendResolved(principal, verified, verified.agentId(), false, input, null, mode, referencedPaths,
                startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 在已有会话按本轮所选 Agent 运行。项目范围和当前会话仍通过原身份管理。
     *
     * @param principal 当前认证主体
     * @param selectedAgentId 本轮 Agent，必须属于认证租户
     * @param conversationId 原会话编号
     * @param input 本轮用户输入
     * @param localClient 可选的本轮客户端授权
     * @param projectAuthorizationMode 固定项目目录上的本轮审批方式
     * @param startedConsumer 事务提交后的启动通知
     * @param deltaConsumer 脱敏文本增量消费者
     * @param progressConsumer 脱敏进度消费者
     * @return 原会话中的持久化运行结果
     */
    public ConversationRunResult sendWithSelectedAgent(PrincipalRef principal, UUID selectedAgentId, UUID conversationId,
            String input, LocalClientRunSelection localClient, OperationAuthorizationMode projectAuthorizationMode,
            Consumer<ConversationRunStarted> startedConsumer, Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer) {
        return sendWithSelectedAgent(principal, selectedAgentId, conversationId, input, localClient,
                projectAuthorizationMode, List.of(), startedConsumer, deltaConsumer, progressConsumer);
    }

    /**
     * 在已有会话按本轮所选 Agent 运行并可选附带项目文件相对路径定位提示。
     *
     * @param principal 当前认证主体
     * @param selectedAgentId 本轮 Agent，必须属于认证租户
     * @param conversationId 原会话编号
     * @param input 本轮用户输入
     * @param localClient 可选的本轮客户端授权
     * @param projectAuthorizationMode 固定项目目录上的本轮审批方式
     * @param referencedPaths 可选项目文件相对路径定位提示
     * @param startedConsumer 事务提交后的启动通知
     * @param deltaConsumer 脱敏文本增量消费者
     * @param progressConsumer 脱敏进度消费者
     * @return 原会话中的持久化运行结果
     */
    public ConversationRunResult sendWithSelectedAgent(PrincipalRef principal, UUID selectedAgentId, UUID conversationId,
            String input, LocalClientRunSelection localClient, OperationAuthorizationMode projectAuthorizationMode,
            List<String> referencedPaths, Consumer<ConversationRunStarted> startedConsumer,
            Consumer<AgentTextDelta> deltaConsumer, Consumer<AgentProgressEvent> progressConsumer) {
        var source = verifySelectedAgent(principal, selectedAgentId, conversationId);
        return sendResolved(principal, source, selectedAgentId, true, input, localClient, projectAuthorizationMode,
                referencedPaths, startedConsumer, deltaConsumer, progressConsumer);
    }

    /** 项目归属来自持久化数据，按 tenant、owner、项目类别和 ID 重新核验会话。 */
    private Conversation requireProjectConversation(PrincipalRef principal, Conversation source) {
        if (source == null || source.agentId() != null || source.sourceKind() == com.cmagent.core.domain.ChatSourceKind.AGENT) {
            throw new IllegalArgumentException("必须使用原生项目会话来源");
        }
        return conversationRepository.findProjectConversation(principal.tenantId(), principal.principalId(),
                source.sourceKind(), source.projectId(), source.id())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "项目会话不存在或不可访问"));
    }

    /** 按服务端核验后的项目会话分页读取消息，并验证消息所属的固定运行来源。 */
    public List<ConversationMessage> messagesProject(PrincipalRef principal, Conversation source, MessagePageRequest pageRequest) {
        var conversation = requireProjectConversation(principal, source);
        var page = messageRepository.list(principal.tenantId(), conversation.id(), pageRequest);
        for (var message : page) {
            if (message.runId() != null) requireProjectRun(principal, conversation, message.runId());
        }
        return page;
    }

    /** 仅向调用方返回当前项目会话消息所关联的运行状态。 */
    public java.util.Map<UUID, RunStatus> runStatusesProject(PrincipalRef principal, Conversation source,
            List<ConversationMessage> messages) {
        var conversation = requireProjectConversation(principal, source);
        var statuses = new java.util.LinkedHashMap<UUID, RunStatus>();
        for (var message : messages) {
            if (!principal.tenantId().equals(message.tenantId()) || !conversation.id().equals(message.conversationId())) {
                throw new IllegalArgumentException("消息不属于当前会话");
            }
            if (message.runId() != null) statuses.computeIfAbsent(message.runId(),
                    id -> requireProjectRun(principal, conversation, id).status());
        }
        return java.util.Map.copyOf(statuses);
    }

    /** 只有固定归属与会话关联同时匹配时，才能读取项目 Run，包括历史终态。 */
    public RunRecord runProject(PrincipalRef principal, Conversation source, UUID runId) {
        return requireProjectRun(principal, requireProjectConversation(principal, source), runId);
    }

    private RunRecord requireProjectRun(PrincipalRef principal, Conversation conversation, UUID runId) {
        if (messageRepository.listByRun(principal.tenantId(), conversation.id(), runId).stream()
                .noneMatch(message -> message.role() == MessageRole.USER)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在或不属于当前会话");
        }
        var run = findConversationRun(principal, conversation, runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在"));
        verifyResolvedRun(principal, conversation, run);
        return run;
    }

    /** 运行来源须匹配原始会话绑定；服务未装配时关闭访问，避免从通用运行入口旁路核验。 */
    private void verifyProjectRunResource(PrincipalRef principal, Conversation conversation, RunRecord run) {
        if (importAccess == null) throw new IllegalStateException("项目运行访问服务未装配");
        var witnessed = importAccess.nativeRun(principal, run.id(), conversation.id());
        if (witnessed == null || witnessed.sourceKind() != conversation.sourceKind()
                || !conversation.projectId().equals(witnessed.projectId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在或不属于当前会话");
        }
        importAccess.run(principal, witnessed);
    }

    /** 读取本轮冻结的授权模式，供页面刷新后恢复展示。 */
    public OperationAuthorizationMode projectAuthorizationMode(PrincipalRef principal, Conversation source, UUID runId) {
        var run = runProject(principal, source, runId);
        if (run.sourceKind() == com.cmagent.core.domain.ChatSourceKind.CLIENT_PROJECT) {
            return clientProjectRuns == null ? null : clientProjectRuns.authorizationMode(principal, run);
        }
        return projectRuns == null ? null : projectRuns.authorizationMode(principal, run);
    }

    /** 在运行控制锁内重查项目和会话关联，仅允许发起者停止本轮。 */
    public RunRecord cancelProject(PrincipalRef principal, Conversation source, UUID runId) {
        return cancelResolved(principal, source.id(), runId, () -> runProject(principal, source, runId));
    }

    private ConversationRunResult sendResolved(PrincipalRef principal, Conversation conversation, UUID agentId, boolean selectedAgent, String input,
            LocalClientRunSelection localClient, OperationAuthorizationMode projectAuthorizationMode,
            List<String> referencedPaths,
            Consumer<ConversationRunStarted> startedConsumer, Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer) {
        UUID conversationId = conversation.id();
        if (localClient != null && localClients == null) {
            throw new IllegalStateException("当前服务未启用本机客户端");
        }
        approvalService.requireNoPending(principal, agentId, conversationId);
        String safeInput = redactor.redact(input);
        UUID runId = UUID.randomUUID();
        UUID userMessageId = UUID.randomUUID();
        // 原生根I/O必须在短事务外预检；事务内仍锁定项目并固定来源，真实工具执行前会再次核验。
        LocalProjectBinding project = projectRuns == null ? null : selectedAgent
                ? projectRuns.preflight(principal, conversation, agentId, runId)
                : projectRuns.preflight(principal, conversation, runId);
        ClientProjectBinding clientProject = clientProjectRuns == null ? null
                : selectedAgent ? clientProjectRuns.preflight(principal, conversation, agentId, runId)
                : clientProjectRuns.preflight(principal, conversation, runId);
        if (project != null && clientProject != null)
            throw new IllegalStateException("会话不能同时绑定两种项目来源");
        if (selectedAgent) {
            int sourceProtocol = conversationRepository.workspaceProtocol(
                    principal.tenantId(), conversation.agentId(), conversationId);
            if (sourceProtocol == LocalProjectBinding.PROTOCOL && project == null
                    || sourceProtocol == ClientProjectBinding.PROTOCOL && clientProject == null) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.PROJECT_BINDING_CONFLICT,
                        "原项目执行能力不可用，不能继续发送");
            }
        }
        if (conversation.agentId() == null && ((conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT
                && (project == null || !conversation.projectId().equals(project.projectId()) || clientProject != null))
                || (conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.CLIENT_PROJECT
                && (clientProject == null || !conversation.projectId().equals(clientProject.projectId()) || project != null))))
            throw new IllegalStateException("项目会话来源与运行绑定不一致");
        if (localClient != null && (clientProject != null || project != null && !selectedAgent)) {
            throw new IllegalArgumentException("当前入口的项目会话只能使用原项目执行设备");
        }
        if (projectAuthorizationMode != null && (project == null && clientProject == null || localClient != null)) {
            throw new IllegalArgumentException("只有选择项目执行时才能设置项目授权方式");
        }
        // 在服务端基于已核验的真实项目绑定再做一次权威路径校验，防止任何直接服务调用绕过入口限制。
        List<String> safeReferencedPaths = ProjectFileReferenceValidator.validate(
                referencedPaths, project != null || clientProject != null, localClient != null,
                principal, conversationId, runId.toString());
        java.util.concurrent.atomic.AtomicReference<com.cmagent.core.security.OperationAuthorizationSnapshot>
                localGrant = new java.util.concurrent.atomic.AtomicReference<>();
        StartedState started = executionService.controls().withConversation(conversationId, () -> inTransaction(() -> {
            if (project != null) projectRuns.lock(project);
            if (clientProject != null) clientProjectRuns.lock(clientProject);
            // 原生项目绑定不可改绑，项目行锁串行化同项目首发；锁内再次核验精确 owner 和来源见证。
            // 旧 Agent 会话仍使用原会话行锁，与资料改绑保持相同顺序。
            var lockedConversation = conversation.agentId() == null
                    ? conversationRepository.findProjectConversation(principal.tenantId(), principal.principalId(),
                            conversation.sourceKind(), conversation.projectId(), conversationId)
                    : conversationRepository.lock(principal.tenantId(), conversation.agentId(), conversationId);
            lockedConversation.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"));
            if (activeResolved(principal, conversation) != null) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.RUN_CONTROL_CONFLICT,
                        "当前会话仍有未结束运行，请先停止或核对运行状态");
            }
            // 项目会话仅在未启用配对设备模式时解析显式项目外额外参考资料，未显式配置时返回 null，绝不隐式继承 Agent 默认映射。
            var workspace = localClient != null || workspaceSelections == null ? null
                    : (project != null || clientProject != null)
                        ? workspaceSelections.forProjectConversation(principal, conversation, agentId, runId)
                        : workspaceSelections.forConversation(principal, conversation, agentId, runId);
            // 项目运行必须严格保留项目协议见证（4/5），即使叠加 IMPORTED 额外参考资料也绝不能把 runs.workspace_protocol 写为 3。
            RunRecord run = agentId == null ? runPersistenceService.startProject(principal, conversation, safeInput, runId)
                    : clientProject != null
                    ? runPersistenceService.start(principal,agentId,safeInput,runId,
                            com.cmagent.core.domain.RunKind.NORMAL,ClientProjectBinding.PROTOCOL)
                    : project != null
                    ? runPersistenceService.start(principal,agentId,safeInput,runId,
                            com.cmagent.core.domain.RunKind.NORMAL,LocalProjectBinding.PROTOCOL)
                    : workspace!=null && workspace.selection().mode()==com.cmagent.core.domain.WorkspaceSelection.Mode.IMPORTED
                    ? runPersistenceService.start(principal,agentId,safeInput,runId,com.cmagent.core.domain.RunKind.NORMAL,3)
                    : runPersistenceService.start(principal,agentId,safeInput,runId);
            try {
            if (selectedAgent) runRepository.fixConversationExecutionScope(principal.tenantId(), runId, localClient == null
                    ? com.cmagent.core.domain.ConversationExecutionScope.AGENT
                    : com.cmagent.core.domain.ConversationExecutionScope.PAIRED_DEVICE);
            if (project != null) {
                if (selectedAgent) projectRuns.saveSelectedAgent(project); else projectRuns.save(project);
            }
            if (clientProject != null) {
                if (selectedAgent) clientProjectRuns.saveSelectedAgent(clientProject); else clientProjectRuns.save(clientProject);
            }
            if (workspace != null) workspaceSelections.saveRun(workspace);
            ConversationMessage userMessage = messageRepository.append(principal.tenantId(),
                    new ConversationMessageDraft(
                            userMessageId, principal.tenantId(), conversationId, MessageRole.USER,
                            principal.displayName(), List.of(MessageContentBlock.text(safeInput)), runId, Instant.now()));
            if (localClient != null) {
                localGrant.set(localClients.createForRun(principal, agentId, conversationId, runId,
                        localClient.deviceId(), localClient.mode(), localClient.categories()));
            }
            if (Conversation.DEFAULT_TITLE.equals(conversation.title())) {
                conversationRepository.touch(
                        principal.tenantId(), conversationId, titleFrom(safeInput), userMessage.createdAt());
            }
            return new StartedState(run, userMessage);
            } catch (RuntimeException failure) {
                // JDBC 由短事务回滚，memory 则显式关闭已创建的 Run，不能遗留永远活动的半次首发。
                if (transactionTemplate == null) {
                    try { runPersistenceService.completeFailure(principal, run); }
                    catch (RuntimeException cleanup) { cleanup.addSuppressed(failure); throw cleanup; }
                }
                throw failure;
            }
        }));
        var execution = executionService.controls().register(started.run(), conversationId);
        boolean releaseExecution = true;
        try {
        startedConsumer.accept(new ConversationRunStarted(
                conversationId, runId, started.userMessage().id()));

        List<ConversationMessage> recent = messageRepository.listRecent(
                principal.tenantId(), conversationId, ConversationPromptComposer.MAX_HISTORY_MESSAGES + 1);
        List<ConversationMessage> history = recent.stream()
                .filter(message -> message.sequence() < started.userMessage().sequence())
                .toList();
        history = historyForAgent(principal, conversation, agentId, history);
        Set<UUID> failedRunIds = history.stream()
                .map(ConversationMessage::runId)
                .filter(Objects::nonNull)
                .distinct()
                .filter(historyRunId -> findConversationRun(principal, conversation, historyRunId)
                        .map(run -> run.status() == RunStatus.FAILED)
                        .orElse(false))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        Set<UUID> stoppedRunIds = history.stream().map(ConversationMessage::runId).filter(Objects::nonNull)
                .filter(id -> findConversationRun(principal, conversation, id)
                        .map(run -> run.status() == RunStatus.CANCELLED).orElse(false))
                .collect(java.util.stream.Collectors.toSet());
        // 持久化和审批展示必须保留脱敏结果；本机工具需要完整 URL 等当前参数，只有显式选择设备时才把
        // 本轮原始输入交给模型。历史消息仍来自已脱敏存储，不重新暴露旧会话中的敏感内容。
        String modelInput = modelInputFor(input, safeInput, localClient != null);
        String runtimeInput = promptComposer.compose(history, modelInput, failedRunIds, stoppedRunIds, safeReferencedPaths);
        java.util.concurrent.atomic.AtomicReference<ConversationMessage> assistant = new java.util.concurrent.atomic.AtomicReference<>();
        AgentRuntimeResult runtimeResult = executionService.runPreparedAndFinalize(
                principal, agentId, started.run(), runtimeInput, conversationId, projectAuthorizationMode, null,
                deltaConsumer, progressConsumer,
                finish -> inTransaction(() -> {
                    AgentRuntimeResult result = finish.get();
                    if (result.run().status() == RunStatus.CANCELLED) {
                        approvalService.cancelWaiting(principal, started.run(), conversationId);
                    }
                    if (result.run().status() == RunStatus.WAITING_APPROVAL) {
                        approvalService.create(principal, agentId, conversationId, runId, result.pendingApproval());
                    }
                    if (localGrant.get() != null && !result.run().status().isActive()) {
                        localClients.revoke(principal, localGrant.get().authorizationId());
                    }
                    if (result.assistantMessage() != null) {
                        assistant.set(messageRepository.append(principal.tenantId(), new ConversationMessageDraft(
                    UUID.randomUUID(), principal.tenantId(), conversationId, MessageRole.ASSISTANT,
                                result.assistantMessage().senderName(), result.assistantMessage().contentBlocks(),
                                runId, Instant.now())));
                    }
                    return result;
                }));
        // RUNNING 是客户端命令完成屏障交给后台继续收口的显式信号；控制句柄必须保留到异步终态，
        // 否则等待期间用户停止将得到“执行句柄不可达”，且终态可能与取消竞态。
        releaseExecution = runtimeResult.run().status() != RunStatus.RUNNING;
        ConversationMessage assistantMessage = assistant.get();
        return new ConversationRunResult(
                conversationId,
                userMessageId,
                assistantMessage == null ? null : assistantMessage.id(),
                runtimeResult.run(),
                assistantMessage);
        } catch (RuntimeException failure) {
            if (localGrant.get() != null) {
                try { localClients.revoke(principal, localGrant.get().authorizationId()); }
                catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            }
            // 包含 Agent 停用等 Runtime 入场前失败；只关闭仍活动的本轮，保留原异常和严格审计失败语义。
            try {
                // ASK 的 Runtime 已保存检查点；审批创建或通知失败也必须清理，不能只更新 Run 终态。
                approvalService.closeFailedRun(principal, agentId, runId);
            } catch (RuntimeException cleanupFailure) {
                if (cleanupFailure != failure) cleanupFailure.addSuppressed(failure);
                throw cleanupFailure;
            }
            throw failure;
        } finally {
            if (releaseExecution) executionService.controls().release(runId, execution);
        }
    }

    /** 项目运行查询始终带可信来源和 owner，不能把空 Agent 当成通配条件。 */
    private java.util.Optional<RunRecord> findConversationRun(PrincipalRef principal, Conversation conversation, UUID runId) {
        var candidate = runRepository.findByTenantAndId(principal.tenantId(), runId);
        // 旧嵌入仓储没有按租户定位能力，仍可按原身份处理既有运行。
        return candidate.or(() -> conversation.agentId() == null
                ? runRepository.findProjectRun(principal.tenantId(), principal.principalId(),
                        conversation.sourceKind(), conversation.projectId(), runId)
                : runRepository.findByTenantAndAgentAndId(principal.tenantId(), conversation.agentId(), runId));
    }

    private List<ConversationMessage> historyForAgent(PrincipalRef principal, Conversation conversation, UUID agentId,
            List<ConversationMessage> history) {
        if (agentId == null) return history;
        var byRun = new java.util.HashMap<UUID, java.util.Optional<RunRecord>>();
        var transferableReplies = new java.util.HashMap<UUID, Boolean>();
        var result = new java.util.ArrayList<ConversationMessage>();
        for (var message : history) {
            UUID historyRunId = message.runId();
            var run = historyRunId == null ? null : byRun.computeIfAbsent(historyRunId,
                    id -> findConversationRun(principal, conversation, id)).orElse(null);
            if ((run != null && agentId.equals(run.agentId()))
                    || (run == null && agentId.equals(conversation.agentId()))) {
                result.add(message);
                continue;
            }
            // 对不同 Agent 只转交用户文本及能证明未引用资料、未使用工具的答复。权限和工具快照只留在原 Run。
            if (message.role() != MessageRole.USER && (message.role() != MessageRole.ASSISTANT || run == null
                    || !message.contentBlocks().stream().allMatch(block ->
                            block.type() == com.cmagent.core.domain.MessageContentType.TEXT)
                    || !transferableReplies.computeIfAbsent(historyRunId, id -> plainReply(principal, run)))) {
                continue;
            }
            var blocks = message.contentBlocks().stream()
                    .filter(block -> block.type() == com.cmagent.core.domain.MessageContentType.TEXT)
                    .map(block -> MessageContentBlock.text(redactor.redact(block.text()))).toList();
            if (!blocks.isEmpty()) result.add(new ConversationMessage(message.id(), message.tenantId(),
                    message.conversationId(), message.sequence(), message.role(), message.senderName(), blocks,
                    message.runId(), message.createdAt()));
        }
        return result;
    }

    private boolean plainReply(PrincipalRef principal, RunRecord run) {
        if (run.agentId() == null || workspaceSelections == null || toolCalls == null || importAccess == null) return false;
        importAccess.run(principal, run);
        return workspaceSelections.hasNoReferenceData(run)
                && toolCalls.listByTenantAndRun(run.tenantId(), run.id()).isEmpty();
    }

    /** 从会话的运行候选中恢复权威活动状态，全程只读。 */
    public RunRecord activeProjectRun(PrincipalRef principal, Conversation source) {
        return activeResolved(principal, requireProjectConversation(principal, source));
    }

    /**
     * 选择交给模型的当前输入。
     *
     * @param originalInput 本轮用户原始输入，仅用于需要精确工具参数的本机客户端运行
     * @param persistedInput 已脱敏并持久化的输入
     * @param localClientEnabled 本轮是否显式选择已配对设备
     * @return 非本机运行保持脱敏输入；本机运行使用原始当前输入
     */
    static String modelInputFor(String originalInput, String persistedInput, boolean localClientEnabled) {
        return localClientEnabled ? originalInput : persistedInput;
    }

    /** 查询会话内权威 Run；租户和 Agent 必须来自已认证上下文及已验证路由。 */
    public RunRecord run(PrincipalRef principal, UUID agentId, UUID conversationId, UUID runId) {
        return runResolved(principal, get(principal, agentId, conversationId), runId);
    }

    /**
     * 在原会话中解析实际运行身份，调用方仍须核验读或停止权限。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @param runId 会话消息关联的运行编号
     * @return 仍保留该轮实际 Agent 的运行
     */
    public RunRecord runById(PrincipalRef principal, UUID conversationId, UUID runId) {
        return runResolved(principal, getById(principal, conversationId), runId);
    }

    private RunRecord runResolved(PrincipalRef principal, Conversation conversation, UUID runId) {
        if (messageRepository.listByRun(principal.tenantId(), conversation.id(), runId).stream()
                .noneMatch(message -> message.role() == MessageRole.USER)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在或不属于当前会话");
        }
        var run = findConversationRun(principal, conversation, runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在"));
        verifyResolvedRun(principal, conversation, run);
        return run;
    }

    private void verifyResolvedRun(PrincipalRef principal, Conversation source, RunRecord run) {
        if (run.agentId() == null) verifyProjectRunResource(principal, source, run);
        else if (importAccess != null) importAccess.run(principal, run);
    }

    /**
     * 读取活动项目 Run 的权威授权方式，供页面刷新后恢复审批提示。
     *
     * <p>会话归属与 Run 仍复用 {@link #run} 的租户、Agent 和消息关联校验；项目组件关闭或普通
     * 会话没有项目快照时返回 {@code null}。该方法只读，不能据此创建或改写 Run 授权。</p>
     *
     * @param principal 可信认证主体
     * @param agentId 路由中的 Agent
     * @param conversationId 当前会话
     * @param runId 当前 Run
     * @return 项目 Run 固定的授权方式；非项目 Run 返回 {@code null}
     */
    public com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode(
            PrincipalRef principal, UUID agentId, UUID conversationId, UUID runId) {
        RunRecord run = run(principal, agentId, conversationId, runId);
        int protocol = conversationRepository.workspaceProtocol(principal.tenantId(), agentId, conversationId);
        if (protocol == ClientProjectBinding.PROTOCOL)
            return clientProjectRuns == null ? null : clientProjectRuns.authorizationMode(principal, run);
        return projectRuns == null ? null : projectRuns.authorizationMode(principal, run);
    }

    /** 返回活动 Run，包含停止中及不可达执行句柄；查询不能自动重放或收口运行。 */
    public RunRecord activeRun(PrincipalRef principal, UUID agentId, UUID conversationId) {
        return activeResolved(principal, get(principal, agentId, conversationId));
    }

    /**
     * 核对会话级活动 Run，不受输入框中下一轮 Agent 的影响。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @return 活动运行，没有活动运行时为空
     */
    public RunRecord activeRunById(PrincipalRef principal, UUID conversationId) {
        return activeResolved(principal, getById(principal, conversationId));
    }

    private RunRecord activeResolved(PrincipalRef principal, Conversation source) {
        return messageRepository.activeRunCandidates(principal.tenantId(), source.id()).stream()
                .map(id -> findConversationRun(principal, source, id))
                .flatMap(java.util.Optional::stream).filter(run -> run.status().isActive())
                .peek(run -> verifyResolvedRun(principal, source, run))
                .sorted(java.util.Comparator.comparing(RunRecord::startedAt).reversed()).findFirst().orElse(null);
    }

    /** 消息必须来自当前会话仓储页；只返回关联 Run 状态，不向前端暴露额外主体或运行输入。 */
    public java.util.Map<UUID, RunStatus> runStatuses(PrincipalRef principal, UUID agentId, List<ConversationMessage> messages) {
        java.util.Map<UUID, RunStatus> statuses = new java.util.LinkedHashMap<>();
        for (ConversationMessage message : messages) {
            if (!principal.tenantId().equals(message.tenantId())) throw new IllegalArgumentException("消息租户不一致");
            if (message.runId() != null && !statuses.containsKey(message.runId())) {
                runRepository.findByTenantAndId(principal.tenantId(), message.runId())
                        .or(() -> agentId == null ? java.util.Optional.empty()
                                : runRepository.findByTenantAndAgentAndId(principal.tenantId(), agentId, message.runId()))
                        .ifPresent(run -> {
                            if (importAccess != null) importAccess.run(principal, run);
                            statuses.put(run.id(), run.status());
                        });
            }
        }
        return java.util.Map.copyOf(statuses);
    }

    /**
     * 停止当前主体发起的会话 Run。锁只覆盖状态及审计短事务，不等待模型或外部调用。
     * 执行句柄不可达时明确拒绝，避免把重启遗留或其他实例执行误报为停止成功。
     */
    public RunRecord cancel(PrincipalRef principal, UUID agentId, UUID conversationId, UUID runId) {
        return cancelResolved(principal, conversationId, runId, () -> run(principal, agentId, conversationId, runId));
    }

    /**
     * 停止原会话中实际发起的指定 Run，保留原发起主体和运行权限边界。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @param runId 本次停止目标
     * @return 已接受停止的活动运行或已结束的运行
     */
    public RunRecord cancelById(PrincipalRef principal, UUID conversationId, UUID runId) {
        return cancelResolved(principal, conversationId, runId, () -> runById(principal, conversationId, runId));
    }

    private RunRecord cancelResolved(PrincipalRef principal, UUID conversationId, UUID runId,
            java.util.function.Supplier<RunRecord> findRun) {
        return executionService.controls().withRun(runId, () -> {
            RunRecord current = findRun.get();
            if (!current.principalId().equals(principal.principalId())) {
                runPersistenceService.auditStop(principal, current, "DENIED", "仅允许本轮发起人停止");
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅允许本轮发起人停止");
            }
            if (!current.status().isActive()) return current;
            var execution = executionService.controls().find(runId);
            if (current.status() == RunStatus.WAITING_APPROVAL && execution == null) {
                return inTransaction(() -> {
                    RunRecord stopping = runPersistenceService.requestCancellation(principal, current);
                    approvalService.cancelWaiting(principal, stopping, conversationId);
                    return runPersistenceService.complete(principal, stopping, new com.cmagent.core.domain.AgentRunResult(
                            runId, RunStatus.CANCELLED, "", List.of(), current.startedAt(), Instant.now(), ""), List.of());
                });
            }
            if (execution == null || !execution.belongsTo(current, conversationId)) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.RUN_CONTROL_UNAVAILABLE,
                        "本轮执行句柄不可达，请核对服务实例或联系管理员处理遗留运行");
            }
            if (!executionService.supportsCancellation()) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.RUN_CONTROL_UNAVAILABLE,
                        "当前运行时不支持停止，请等待本轮结束");
            }
            if (current.status() == RunStatus.CANCELLING) return current;
            RunRecord stopping = runPersistenceService.requestCancellation(principal, current);
            execution.cancellation().request();
            return stopping;
        });
    }

    /**
     * 同步发送便利入口，不订阅启动或增量事件。
     */
    public ConversationRunResult send(
            PrincipalRef principal, UUID agentId, UUID conversationId, String input) {
        return send(principal, agentId, conversationId, input, ignored -> {
        }, ignored -> {
        });
    }

    /** 在执行创建或列表前验证 Agent 属于当前可信租户。 */
    private void requireAgent(PrincipalRef principal, UUID agentId) {
        agentRepository.findByTenantAndId(principal.tenantId(), agentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent 不存在"));
    }

    /**
     * 在 JDBC 模式中执行短事务；内存模式没有事务模板时直接执行。
     *
     * <p>调用方不得把 Runtime 或外部网络操作传入此方法，避免长时间占用数据库锁。</p>
     */
    private <T> T inTransaction(java.util.function.Supplier<T> operation) {
        if (transactionTemplate == null) {
            return operation.get();
        }
        return Objects.requireNonNull(transactionTemplate.execute(status -> operation.get()), "事务结果不能为空");
    }

    /**
     * 从首条用户输入生成标题，并按 Unicode code point 截断，避免截断代理对。
     */
    private static String titleFrom(String input) {
        String normalized = input.strip().replaceAll("\\s+", " ");
        int codePoints = normalized.codePointCount(0, normalized.length());
        if (codePoints <= 40) {
            return normalized;
        }
        return normalized.substring(0, normalized.offsetByCodePoints(0, 40));
    }

    /**
     * 启动短事务的结果；两项在提交后才用于发布 SSE。
     * @param run 已保存的当前 Run
     * @param userMessage 与 Run 关联的已保存用户消息
     */
    private record StartedState(RunRecord run, ConversationMessage userMessage) {
    }

    public record ConversationRunStarted(UUID conversationId, UUID runId, UUID userMessageId) {
    }
}
