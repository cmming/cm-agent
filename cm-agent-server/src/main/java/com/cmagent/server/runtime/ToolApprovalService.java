package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.agentscope.ProjectModelDisclosureState;
import com.cmagent.core.domain.AgentProgressEvent;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.ConversationMessage;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RuntimePendingApproval;
import com.cmagent.core.domain.ToolApprovalDecision;
import com.cmagent.core.domain.ToolApprovalItem;
import com.cmagent.core.domain.ToolApprovalPolicy;
import com.cmagent.core.domain.ToolApprovalRequest;
import com.cmagent.core.domain.ToolApprovalScope;
import com.cmagent.core.domain.ToolApprovalStatus;
import com.cmagent.core.domain.ToolApprovalHistoryPageRequest;
import com.cmagent.core.repository.ConversationMessageRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ToolApprovalRepository;
import com.cmagent.core.repository.ClientProjectOperationRepository;
import com.cmagent.core.domain.ClientProjectOperation;
import com.cmagent.core.repository.SkillTrialRepository;
import com.cmagent.core.domain.SkillTrial;
import com.cmagent.core.domain.SkillTrialStatus;
import com.cmagent.server.service.SkillUnitOfWork;
import com.cmagent.core.runtime.RuntimeApprovalDecisions;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.AgentScopeRuntimeProperties;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 编排审批创建、原子决定、Run 恢复、会话消息和安全视图。 */
@Service
public class ToolApprovalService {
    /** 审批恢复终态需要撤销仍在数据库中的单轮设备授权；未启用时不产生额外行为。 */
    private LocalClientAuthorizationService localClients;
    /** 模型审批预览只存在于租户隔离的运行检查点，不进入审批历史或日志。 */
    private io.agentscope.core.state.AgentStateStore agentStateStore;
    /** 同机项目启用时才具备内部模型审批引用的登记能力。 */
    private LocalProjectToolCatalog modelDisclosureCatalog;
    @org.springframework.beans.factory.annotation.Autowired
    void configureModelDisclosureState(
            org.springframework.beans.factory.ObjectProvider<io.agentscope.core.state.AgentStateStore> provider,
            org.springframework.beans.factory.ObjectProvider<LocalProjectToolCatalog> catalogs) {
        agentStateStore = provider.getIfAvailable();
        modelDisclosureCatalog = catalogs.getIfAvailable();
    }
    @org.springframework.beans.factory.annotation.Autowired
    void configureLocalClients(
            org.springframework.beans.factory.ObjectProvider<LocalClientAuthorizationService> provider) {
        localClients = provider.getIfAvailable();
    }
    /** 服务入口独立复核IMPORTED owner，不能依赖Controller调用顺序或前端隐藏。 */
    private WorkspaceImportAccess importAccess;
    @org.springframework.beans.factory.annotation.Autowired
    void configureImportAccess(WorkspaceImportAccess access) { this.importAccess = access; }
    /** 原生项目等待审批时沿用同一加密模型快照，不重新选择当前模型。 */
    private ProjectRuntimeModelService projectModels;
    @org.springframework.beans.factory.annotation.Autowired
    void configureProjectModels(org.springframework.beans.factory.ObjectProvider<ProjectRuntimeModelService> provider) {
        projectModels = provider.getIfAvailable();
    }
    /** 客户端项目未启用时仓储为空；启用后所有批准提交仍要复核脱敏完整性。 */
    private ClientProjectOperationRepository clientProjectOperations;
    /** 命令审批仍以持久命令版本和完整计划摘要为权威证据。 */
    private ClientProjectCommandService clientProjectCommands;
    @org.springframework.beans.factory.annotation.Autowired
    void configureClientProjectOperations(
            org.springframework.beans.factory.ObjectProvider<ClientProjectOperationRepository> provider) {
        clientProjectOperations = provider.getIfAvailable();
    }

    @org.springframework.beans.factory.annotation.Autowired
    void configureClientProjectCommands(
            org.springframework.beans.factory.ObjectProvider<ClientProjectCommandService> provider) {
        clientProjectCommands = provider.getIfAvailable();
    }
    /**
     * 撤销同一 Run 的全部待审批并删除原发起人的检查点。
     * 调用方应持有共享运行锁，或在设备已确认的恢复代次短事务中排斥原实例。
     * 纳入已到期但尚未扫描的请求，避免留下阻塞会话发送的 PENDING。
     */
    void cancelWaiting(PrincipalRef principal, RunRecord run, UUID conversationId) {
        for (ToolApprovalRequest pending : approvalRepository.listPending(
                principal.tenantId(), run.agentId(), conversationId, Instant.EPOCH, PENDING_LIMIT)) {
            if (!run.id().equals(pending.runId())) continue;
            if (!run.principalId().equals(pending.requestedBy())) {
                throw new IllegalStateException("审批与运行发起人不一致");
            }
            if (transactionTemplate == null) auditCancellation(principal, pending);
            if (!approvalRepository.cancelPending(pending, principal.principalId(), principal.displayName(), clock.instant())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "审批状态已变化，请刷新后核对");
            }
            if (transactionTemplate != null) auditCancellation(principal, pending);
        }
        runExecutionService.cleanupEphemeralAuthorization(principal, run);
        deleteCheckpoint(principal, run);
        revokeLocalClientGrant(principal, run.id());
    }

    private void auditCancellation(PrincipalRef principal, ToolApprovalRequest pending) {
        auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_CANCEL",
                "TOOL_APPROVAL", pending.id().toString(), "CANCELLED", "运行已结束，待审批操作已取消");
    }

    private void revokeLocalClientGrant(PrincipalRef principal, UUID runId) {
        if (localClients == null) return;
        localClients.active(principal, runId).ifPresent(grant ->
                localClients.revoke(principal, grant.authorizationId()));
    }
    private static final int PENDING_LIMIT = 50;
    private static final long POLICY_VERSION = 1L;

    private final ToolApprovalRepository approvalRepository;
    private final RunRepository runRepository;
    private final ConversationMessageRepository messageRepository;
    private final RuntimeCheckpointRepository checkpointRepository;
    private final RunPersistenceService runPersistenceService;
    private final RunExecutionService runExecutionService;
    private final PermissionEvaluator permissionEvaluator;
    private final AuditAppender auditAppender;
    private final SensitiveDataRedactor redactor;
    private final AgentScopeRuntimeProperties properties;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    /** 独立 TEST 的治理状态需与过期 Run 一起收口，不能通过页面查询补写。 */
    private final SkillTrialRepository trialRepository;
    /** 技能写入沿用现有工作单元；JDBC 参与外层短事务，memory 使用自身暂存副本。 */
    private final SkillUnitOfWork skillWorkUnit;

    /**
     * 创建审批编排服务。
     *
     * <p>tenant、发起主体和审批主体只能来自调用方传入的已认证 {@link PrincipalRef}；
     * 客户端提交内容只能包含公开 itemId 与决定。JDBC 模式下创建/决定/过期及对应严格审计
     * 共享短事务，模型恢复不占用数据库事务。</p>
     *
     * @param approvalRepository 审批请求及明细仓储
     * @param runRepository 待读取和收口的运行仓储
     * @param messageRepository 恢复成功后的 assistant 消息仓储
     * @param checkpointRepository 加密 AgentScope 状态仓储
     * @param runPersistenceService Run 状态和严格审计编排
     * @param runExecutionService 使用原运行上下文恢复 Runtime
     * @param permissionEvaluator 计算前端只读或可决定状态
     * @param auditAppender 审批生命周期严格审计入口
     * @param redactor 审批展示摘要脱敏器
     * @param properties 审批有效期配置
     * @param transactionTemplate JDBC 短事务模板；memory 模式可以为空
     */
    public ToolApprovalService(
            ToolApprovalRepository approvalRepository,
            RunRepository runRepository,
            ConversationMessageRepository messageRepository,
            RuntimeCheckpointRepository checkpointRepository,
            RunPersistenceService runPersistenceService,
            RunExecutionService runExecutionService,
            PermissionEvaluator permissionEvaluator,
            AuditAppender auditAppender,
            SensitiveDataRedactor redactor,
            AgentScopeRuntimeProperties properties,
            @Nullable TransactionTemplate transactionTemplate
    ) {
        this(approvalRepository, runRepository, messageRepository, checkpointRepository, runPersistenceService,
                runExecutionService, permissionEvaluator, auditAppender, redactor, properties, transactionTemplate, null);
    }

    /** 兼容独立仓储测试装配；真实 memory 技能仓储必须使用带工作单元的生产构造器。 */
    public ToolApprovalService(
            ToolApprovalRepository approvalRepository, RunRepository runRepository,
            ConversationMessageRepository messageRepository, RuntimeCheckpointRepository checkpointRepository,
            RunPersistenceService runPersistenceService, RunExecutionService runExecutionService,
            PermissionEvaluator permissionEvaluator, AuditAppender auditAppender, SensitiveDataRedactor redactor,
            AgentScopeRuntimeProperties properties, @Nullable TransactionTemplate transactionTemplate,
            @Nullable SkillTrialRepository trialRepository) {
        this(approvalRepository, runRepository, messageRepository, checkpointRepository, runPersistenceService,
                runExecutionService, permissionEvaluator, auditAppender, redactor, properties,
                transactionTemplate, trialRepository, null);
    }

    /** 生产装配必须复用技能工作单元，不能绕过 memory 写入约束或另开 JDBC 提交边界。 */
    @org.springframework.beans.factory.annotation.Autowired
    public ToolApprovalService(
            ToolApprovalRepository approvalRepository, RunRepository runRepository,
            ConversationMessageRepository messageRepository, RuntimeCheckpointRepository checkpointRepository,
            RunPersistenceService runPersistenceService, RunExecutionService runExecutionService,
            PermissionEvaluator permissionEvaluator, AuditAppender auditAppender, SensitiveDataRedactor redactor,
            AgentScopeRuntimeProperties properties, @Nullable TransactionTemplate transactionTemplate,
            @Nullable SkillTrialRepository trialRepository, SkillUnitOfWork skillWorkUnit) {
        this.approvalRepository = approvalRepository;
        this.runRepository = runRepository;
        this.messageRepository = messageRepository;
        this.checkpointRepository = checkpointRepository;
        this.runPersistenceService = runPersistenceService;
        this.runExecutionService = runExecutionService;
        this.permissionEvaluator = permissionEvaluator;
        this.auditAppender = auditAppender;
        this.redactor = redactor;
        this.properties = properties;
        this.clock = Clock.systemUTC();
        this.transactionTemplate = transactionTemplate;
        this.trialRepository = trialRepository;
        this.skillWorkUnit = skillWorkUnit;
    }

    /**
     * 将 Runtime ASK 安全快照保存为请求和明细。
     *
     * <p>原始 ToolUseBlock 只存在于加密 AgentState Store；审批表仅保存脱敏摘要与输入哈希。
     * checkpointRef 使用服务端构造的 runId 状态槽，前端视图永不返回该字段。</p>
     */
    public ToolApprovalView create(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            UUID runId,
            RuntimePendingApproval pending
    ) {
        return create(principal, agentId, ToolApprovalScope.CONVERSATION, conversationId, runId, pending);
    }

    /** 为没有会话的 TEST Run 保存一份运行级审批请求。 */
    public ToolApprovalView createForRun(
            PrincipalRef principal, UUID agentId, UUID runId, RuntimePendingApproval pending) {
        return create(principal, agentId, ToolApprovalScope.RUN, null, runId, pending);
    }

    private ToolApprovalView create(
            PrincipalRef principal,
            UUID agentId,
            ToolApprovalScope scope,
            UUID conversationId,
            UUID runId,
            RuntimePendingApproval pending
    ) {
        Instant now = clock.instant();
        UUID approvalId = UUID.randomUUID();
        List<ToolApprovalItem> items = pending.items().stream().map(item -> new ToolApprovalItem(
                UUID.randomUUID(), approvalId, item.toolCallId(), item.toolId(), item.toolName(), item.riskLevel(),
                redactor.redact(item.inputSummary()), item.inputHash(), ToolApprovalPolicy.EACH_CALL,
                POLICY_VERSION, null)).toList();
        ToolApprovalRequest saved;
        try {
            saved = inTransaction(() -> {
                ToolApprovalRequest request = new ToolApprovalRequest(
                        approvalId, principal.tenantId(), agentId, scope, conversationId, runId,
                        principal.principalId(), principal.displayName(), ToolApprovalStatus.PENDING,
                        now.plus(properties.getApprovalTtl()), 0, runId.toString(), now, now,
                        null, null, null, items);
                prepareModelDisclosureReference(request);
                ToolApprovalRequest persisted = approvalRepository.save(request);
                // 审批事实与严格审计必须同成同败；否则可能出现前端可决定但审计链缺口。
                auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_CREATE",
                        "TOOL_APPROVAL", approvalId.toString(), "PENDING", "已创建高风险工具审批请求");
                if (agentId == null) {
                    if (projectModels == null) throw new IllegalStateException("项目模型快照服务未装配");
                    var projectRun = findRun(principal, null, runId)
                            .orElseThrow(() -> new IllegalStateException("项目审批运行来源不存在"));
                    projectModels.retainForApproval(projectRun, request.expiresAt());
                }
                return persisted;
            });
        } catch (RuntimeException failure) {
            // memory 模式没有 JDBC 回滚，必须显式使已保存的请求不可决定，保持与事务模式相同的安全语义。
            if (transactionTemplate == null) {
                discardCreatedApproval(principal, agentId, scope, conversationId, runId, approvalId, now);
            }
            throw failure;
        }
        return view(principal, saved);
    }

    private void prepareModelDisclosureReference(ToolApprovalRequest request) {
        var disclosures = request.items().stream()
                .filter(item -> LocalProjectToolCatalog.isModelDisclosureReference(request.tenantId(), item.toolId())).toList();
        if (disclosures.isEmpty()) return;
        // 内部引用只能来自同机项目的受信检查点；不能因模型回传任意工具名而登记或授权平台工具。
        if (modelDisclosureCatalog == null || request.scope() != ToolApprovalScope.CONVERSATION
                || runRepository.workspaceProtocol(request.tenantId(), request.agentId(), request.runId())
                        != com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                || disclosures.stream().anyMatch(item -> item.riskLevel() != com.cmagent.core.domain.ToolRiskLevel.HIGH
                        || disclosurePreview(request, item) == null)) {
            throw new IllegalStateException("项目片段发送审批来源不完整");
        }
        modelDisclosureCatalog.ensureModelDisclosureReference(request.tenantId());
    }

    /** 在无事务的 memory 模式撤销创建失败时残留的审批请求，禁止其在后续被恢复使用。 */
    private void discardCreatedApproval(
            PrincipalRef principal, UUID agentId, ToolApprovalScope scope, UUID conversationId,
            UUID runId, UUID approvalId, Instant now
    ) {
        if (scope == ToolApprovalScope.RUN) {
            approvalRepository.expireByRun(principal.tenantId(), agentId, runId, approvalId, 0,
                    principal.principalId(), now);
        } else {
            approvalRepository.expire(principal.tenantId(), agentId, conversationId, approvalId, 0,
                    principal.principalId(), now);
        }
    }

    /** 列出当前会话未过期 PENDING 请求。 */
    public List<ToolApprovalView> listPending(PrincipalRef principal, UUID agentId, UUID conversationId) {
        if (importAccess != null) importAccess.conversation(principal, agentId, conversationId);
        return approvalRepository.listPending(
                        principal.tenantId(), agentId, conversationId, clock.instant(), PENDING_LIMIT)
                .stream().map(request -> view(principal, request)).toList();
    }

    /**
     * 为恢复页面只列出原会话中指定 Run 的待审批项，实际 Agent 来自可信运行，不能用下一轮选择。
     *
     * @param principal 当前认证主体
     * @param conversationId 原会话编号
     * @param run 已由会话服务验证的运行
     * @return 该轮尚能处理的审批请求
     */
    public List<ToolApprovalView> listPendingForConversationRun(PrincipalRef principal, UUID conversationId, RunRecord run) {
        if (importAccess == null) throw new IllegalStateException("审批来源校验服务未装配");
        importAccess.conversationRun(principal, run.agentId(), conversationId, run.id());
        return approvalRepository.listPending(principal.tenantId(), run.agentId(), conversationId, clock.instant(), PENDING_LIMIT)
                .stream().filter(approval -> run.id().equals(approval.runId()))
                .map(approval -> view(principal, approval)).toList();
    }

    /** 查询一个审批的服务端权威状态。 */
    public ToolApprovalView get(
            PrincipalRef principal, UUID agentId, UUID conversationId, UUID approvalId) {
        ToolApprovalRequest request = require(principal, agentId, conversationId, approvalId);
        return view(principal, request);
    }

    /** 列出指定 TEST Run 的待审批请求；查询边界不接受会话标识。 */
    public List<ToolApprovalView> listPendingForRun(PrincipalRef principal, UUID agentId, UUID runId) {
        if (importAccess != null) importAccess.run(principal, agentId, runId);
        return approvalRepository.listPendingByRun(
                        principal.tenantId(), agentId, runId, clock.instant(), PENDING_LIMIT)
                .stream().map(request -> view(principal, request)).toList();
    }

    /** 返回指定 TEST Run 的当前待审批请求；不存在时返回空，便于页面刷新后恢复审批操作。 */
    public ToolApprovalView currentPendingForRun(PrincipalRef principal, UUID agentId, UUID runId) {
        return listPendingForRun(principal, agentId, runId).stream().findFirst().orElse(null);
    }

    /** 查询一个 TEST Run 的审批权威状态。 */
    public ToolApprovalView getForRun(PrincipalRef principal, UUID agentId, UUID runId, UUID approvalId) {
        return view(principal, requireForRun(principal, agentId, runId, approvalId));
    }

    /**
     * 返回已处理审批的只读安全快照；调用方需先校验会话读取权限和资源归属。
     *
     * <p>复用既有视图转换，不暴露输入哈希、原主体权限或加密检查点，也不恢复运行。
     * 仓储仅返回终态，因而视图的 {@code canDecide} 始终为 false。</p>
     *
     * @param principal 当前已认证主体，租户只取该可信上下文
     * @param agentId 已通过归属校验的 Agent
     * @param conversationId 已通过归属校验的会话
     * @param page 已校验的历史分页条件
     * @return 本页历史审批的脱敏视图
     */
    public List<ToolApprovalView> listHistory(
            PrincipalRef principal, UUID agentId, UUID conversationId, ToolApprovalHistoryPageRequest page) {
        if (importAccess != null) importAccess.conversation(principal, agentId, conversationId);
        return approvalRepository.listHistory(principal.tenantId(), agentId, conversationId, page)
                .stream().map(request -> view(principal, request)).toList();
    }

    /**
     * 按已确认的原会话返回跨 Agent 的终态审批，逐项核对其真实运行，禁止以选择框赋权。
     *
     * @param principal 认证主体
     * @param conversationId 已通过可见性校验的会话
     * @param page 终态审批游标
     * @return 当前页脱敏审批视图
     */
    public List<ToolApprovalView> listHistoryByConversation(PrincipalRef principal, UUID conversationId,
            ToolApprovalHistoryPageRequest page) {
        if (importAccess == null) throw new IllegalStateException("审批来源校验服务未装配");
        return approvalRepository.listHistoryByConversation(principal.tenantId(), conversationId, page).stream()
                .peek(request -> importAccess.conversationRun(principal, request.agentId(), conversationId, request.runId()))
                .map(request -> view(principal, request)).toList();
    }

    /** 当前会话有 PENDING 审批时禁止再启动一个 Run，避免同一会话状态交叉。 */
    public void requireNoPending(PrincipalRef principal, UUID agentId, UUID conversationId) {
        if (hasPending(principal, agentId, conversationId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前会话存在待审批操作，请先完成审批");
        }
    }

    /**
     * 只读检查当前会话是否存在未过期的待审批请求。
     *
     * <p>用于判断项目会话是否处于无待审批的空闲窗口，避免在审批等待恢复期间补绑参考资料导致前后语义漂移。</p>
     *
     * @param principal 已认证可信主体
     * @param agentId 会话所属 Agent 标识
     * @param conversationId 目标会话标识
     * @return 存在未过期 PENDING 审批时返回 {@code true}
     */
    boolean hasPending(PrincipalRef principal, UUID agentId, UUID conversationId) {
        return approvalRepository.hasPending(
                principal.tenantId(), agentId, conversationId, clock.instant());
    }

    /**
     * 原子接受全量决定并恢复原 Run。
     *
     * <p>第一版只开放发起人自批，数据模型仍分别保存 requestedBy 和 decidedBy。工具执行继续使用
     * 当前重新认证的原发起主体，避免把未来独立审批人的权限借给执行链。</p>
     */
    public ApprovalResumeOutcome decideAndResume(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            UUID approvalId,
            long expectedVersion,
            List<ItemDecision> submitted,
            Consumer<ToolApprovalView> decisionConsumer,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        ToolApprovalRequest current = require(principal, agentId, conversationId, approvalId);
        Instant now = clock.instant();
        if (current.status() != ToolApprovalStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批请求已处理，请刷新后查看最新状态");
        }
        if (current.isExpired(now)) {
            expire(principal, current, now);
            throw new ResponseStatusException(HttpStatus.GONE, "审批请求已过期");
        }
        if (!current.requestedBy().equals(principal.principalId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "第一版仅允许运行发起人处理审批");
        }
        Map<UUID, ToolApprovalDecision> decisions = validateDecisions(current, submitted);
        ToolApprovalStatus status = aggregate(decisions.values());
        var acceptedExecution = runExecutionService.controls().withRun(current.runId(), () -> {
            boolean changed = inTransaction(() -> {
            RunRecord run = findRun(principal, agentId, current.runId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在"));
            if (run.status() != RunStatus.WAITING_APPROVAL) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "运行已停止或结束，不能恢复审批");
            }
            runExecutionService.requireClientProjectOwnership(run);
            boolean decided = approvalRepository.decide(
                    principal.tenantId(), agentId, conversationId, approvalId, expectedVersion, status,
                    decisions, principal.principalId(), principal.displayName(), now);
            if (decided) {
                // 决定和审计先在短事务中提交，Runtime 恢复始终位于数据库事务之外。
                auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_DECIDE",
                        "TOOL_APPROVAL", approvalId.toString(), status.name(), "高风险工具审批决定已提交");
                if (status != ToolApprovalStatus.DENIED) {
                    if (!runRepository.resumeWaitingApproval(run)) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "运行状态已变化，不能恢复审批");
                    }
                    run = run.resumeAfterApproval();
                }
            }
            return decided;
            });
            if (changed) {
                // 只在短事务成功提交后发布句柄，避免提交失败遗留可停止的虚假执行。
                RunRecord acceptedRun = findRun(principal, agentId, current.runId())
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在"));
                return runExecutionService.controls().register(acceptedRun, conversationId);
            }
            return null;
        });
        if (acceptedExecution == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批状态已变化，请刷新后重试");
        }
        boolean releaseExecution = true;
        try {
        ToolApprovalRequest decided = require(principal, agentId, conversationId, approvalId);
        decisionConsumer.accept(view(principal, decided));

        RunRecord waitingRun = findRun(principal, agentId, current.runId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run 不存在"));
        AgentRuntimeResult runtimeResult;
        if (status == ToolApprovalStatus.DENIED) {
            boolean modelDisclosure = current.items().stream()
                    .anyMatch(item -> LocalProjectToolCatalog.isModelDisclosureReference(current.tenantId(), item.toolId()));
            AgentRunResult denied = new AgentRunResult(
                    waitingRun.id(), RunStatus.DENIED, "", List.of(), waitingRun.startedAt(), now,
                    modelDisclosure ? "项目片段发送已被用户拒绝" : "工具调用已被用户拒绝");
            RunRecord completed = runExecutionService.controls().withRun(waitingRun.id(), () -> inTransaction(() -> {
                var control = runExecutionService.controls().find(waitingRun.id());
                AgentRunResult result = control != null && control.cancellation().isRequested()
                        ? new AgentRunResult(waitingRun.id(), RunStatus.CANCELLED, "", List.of(), waitingRun.startedAt(), now, "")
                        : denied;
                RunRecord row = runPersistenceService.complete(principal, waitingRun, result, List.of());
                revokeLocalClientGrant(principal, waitingRun.id());
                runExecutionService.cleanupEphemeralAuthorization(principal, waitingRun);
                deleteCheckpoint(principal, waitingRun);
                runExecutionService.controls().release(waitingRun.id());
                return row;
            }));
            runtimeResult = new AgentRuntimeResult(new AgentRunResult(
                    completed.id(), completed.status(), completed.output(), List.of(), completed.startedAt(),
                    completed.finishedAt(), completed.errorMessage()), null);
        } else {
            List<RuntimeApprovalDecisions.Item> runtimeDecisions = current.items().stream()
                    .map(item -> new RuntimeApprovalDecisions.Item(
                            item.toolCallId(), item.toolId(), item.inputHash(), decisions.get(item.id())))
                    .toList();
            runtimeResult = runExecutionService.runPreparedAndFinalize(
                        principal, agentId, waitingRun, "", conversationId, new RuntimeApprovalDecisions(runtimeDecisions),
                        deltaConsumer, progressConsumer, finish -> inTransaction(() -> {
                            AgentRuntimeResult result = finish.get();
                            if (result.run().status() == RunStatus.CANCELLED) {
                                runExecutionService.cleanupEphemeralAuthorization(principal, waitingRun);
                                deleteCheckpoint(principal, waitingRun);
                            }
                            if (result.run().status() == RunStatus.WAITING_APPROVAL) {
                                create(principal, agentId, conversationId, waitingRun.id(), result.pendingApproval());
                            } else if (result.assistantMessage() != null) {
                                messageRepository.append(principal.tenantId(), new ConversationMessageDraft(
                                        UUID.randomUUID(), principal.tenantId(), conversationId, MessageRole.ASSISTANT,
                                        result.assistantMessage().senderName(), result.assistantMessage().contentBlocks(),
                                        waitingRun.id(), clock.instant()));
                            }
                            if (!result.run().status().isActive()) {
                                revokeLocalClientGrant(principal, waitingRun.id());
                            }
                            return result;
                        }));
        }
        // 恢复后进入客户端命令完成屏障时，执行句柄由异步终态回调释放，停止入口保持可达。
        releaseExecution = runtimeResult.run().status() != RunStatus.RUNNING;

        ConversationMessage assistant = null;
        ToolApprovalView nextApproval = null;
        if (runtimeResult.run().status() == RunStatus.WAITING_APPROVAL) {
            var pending = importAccess == null ? listPending(principal, agentId, conversationId)
                    : listPendingForConversationRun(principal, conversationId, waitingRun);
            nextApproval = pending.stream()
                    .filter(item -> item.runId().equals(waitingRun.id())).findFirst().orElseThrow();
        } else if (runtimeResult.assistantMessage() != null) {
            assistant = messageRepository.listByRun(principal.tenantId(), conversationId, waitingRun.id()).stream()
                    .filter(message -> message.role() == MessageRole.ASSISTANT).reduce((first, last) -> last).orElse(null);
        }
        return new ApprovalResumeOutcome(view(principal, decided), runtimeResult.run(), assistant, nextApproval);
        } catch (RuntimeException failure) {
            // 决定已提交后，通知和前置校验也可能失败；统一清理，不能留下可误重放的 ToolUseBlock。
            try {
                closeFailedRun(principal, agentId, current.runId());
                auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_RESUME",
                        "TOOL_APPROVAL", approvalId.toString(), "FAILED", "审批已接受但运行恢复失败");
            } catch (RuntimeException cleanupFailure) {
                // 严格审计或持久化失败优先传播，同时保留触发补偿的原始原因。
                if (cleanupFailure != failure) cleanupFailure.addSuppressed(failure);
                throw cleanupFailure;
            }
            throw failure;
        } finally {
            if (releaseExecution) {
                runExecutionService.controls().release(current.runId(), acceptedExecution);
            }
        }
    }

    /**
     * 接受 TEST Run 的审批决定并恢复同一运行，不创建或追加任何会话消息。
     *
     * <p>运行级查询、条件更新和恢复均使用 {@code tenant + agent + run + approval} 边界；
     * {@code conversationId} 始终为空，避免测试运行借用正式会话的上下文或审批记录。</p>
     */
    public RunApprovalResumeOutcome decideAndResumeRun(
            PrincipalRef principal,
            UUID agentId,
            UUID runId,
            UUID approvalId,
            long expectedVersion,
            List<ItemDecision> submitted,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        ToolApprovalRequest current = requireForRun(principal, agentId, runId, approvalId);
        Instant now = clock.instant();
        if (current.status() != ToolApprovalStatus.PENDING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批请求已处理，请刷新后查看最新状态");
        }
        if (current.isExpired(now)) {
            expireRun(principal, current, now);
            throw new ResponseStatusException(HttpStatus.GONE, "审批请求已过期");
        }
        if (!current.requestedBy().equals(principal.principalId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "第一版仅允许运行发起人处理审批");
        }
        Map<UUID, ToolApprovalDecision> decisions = validateDecisions(current, submitted);
        ToolApprovalStatus status = aggregate(decisions.values());
        boolean accepted = inTransaction(() -> {
            boolean decided = approvalRepository.decideByRun(
                    principal.tenantId(), agentId, runId, approvalId, expectedVersion, status, decisions,
                    principal.principalId(), principal.displayName(), now);
            if (decided) {
                auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_DECIDE",
                        "TOOL_APPROVAL", approvalId.toString(), status.name(), "试运行高风险工具审批决定已提交");
            }
            return decided;
        });
        if (!accepted) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批状态已变化，请刷新后重试");
        }
        try {
        ToolApprovalRequest decided = requireForRun(principal, agentId, runId, approvalId);
        RunRecord waitingRun = runRepository.findByTenantAndAgentAndId(principal.tenantId(), agentId, runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run 不存在"));
        AgentRuntimeResult runtimeResult;
        if (status == ToolApprovalStatus.DENIED) {
            RunRecord completed = runPersistenceService.complete(principal, waitingRun, new AgentRunResult(
                    waitingRun.id(), RunStatus.DENIED, "", List.of(), waitingRun.startedAt(), now, "工具调用已被用户拒绝"),
                    List.of());
            runtimeResult = new AgentRuntimeResult(new AgentRunResult(completed.id(), completed.status(),
                    completed.output(), List.of(), completed.startedAt(), completed.finishedAt(), completed.errorMessage()), null);
            runExecutionService.cleanupEphemeralAuthorization(principal, waitingRun);
            deleteCheckpoint(principal, waitingRun);
        } else {
            List<RuntimeApprovalDecisions.Item> runtimeDecisions = current.items().stream()
                    .map(item -> new RuntimeApprovalDecisions.Item(
                            item.toolCallId(), item.toolId(), item.inputHash(), decisions.get(item.id())))
                    .toList();
            runtimeResult = runExecutionService.resumePrepared(principal, agentId, waitingRun, null,
                    new RuntimeApprovalDecisions(runtimeDecisions), deltaConsumer, progressConsumer);
        }
        ToolApprovalView nextApproval = null;
        if (runtimeResult.run().status() == RunStatus.WAITING_APPROVAL) {
            try {
                nextApproval = createForRun(principal, agentId, runId, runtimeResult.pendingApproval());
            } catch (RuntimeException approvalFailure) {
                throw new ApprovalCreationFailure(approvalFailure);
            }
        }
        return new RunApprovalResumeOutcome(view(principal, decided), runtimeResult.run(), nextApproval);
        } catch (RuntimeException failure) {
            // TEST 与会话采用同一失败状态合同；Agent 停用等前置失败不会进入适配器的 finally。
            try {
                if (failure instanceof ApprovalCreationFailure) {
                    failRunAfterApprovalCreationFailure(principal, agentId, runId);
                } else {
                    closeFailedRun(principal, agentId, runId);
                    auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_RESUME",
                            "TOOL_APPROVAL", approvalId.toString(), "FAILED", "审批已接受但运行恢复失败");
                }
            } catch (RuntimeException cleanupFailure) {
                if (cleanupFailure != failure) cleanupFailure.addSuppressed(failure);
                throw cleanupFailure;
            }
            throw failure;
        }
    }

    /** 在建立 SSE 前完成权限之外的资源、状态、版本、过期和决定完整性校验。 */
    public void validateForSubmission(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            UUID approvalId,
            long expectedVersion,
            List<ItemDecision> submitted
    ) {
        ToolApprovalRequest current = require(principal, agentId, conversationId, approvalId);
        if (current.status() != ToolApprovalStatus.PENDING || current.version() != expectedVersion) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批状态已变化，请刷新后重试");
        }
        if (current.isExpired(clock.instant())) {
            expire(principal, current, clock.instant());
            throw new ResponseStatusException(HttpStatus.GONE, "审批请求已过期");
        }
        if (!current.requestedBy().equals(principal.principalId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "第一版仅允许运行发起人处理审批");
        }
        validateDecisions(current, submitted);
    }

    private ToolApprovalRequest require(
            PrincipalRef principal, UUID agentId, UUID conversationId, UUID approvalId) {
        var approval = approvalRepository.find(principal.tenantId(), agentId, conversationId, approvalId)
                .orElse(null);
        if (approval == null) {
            if (importAccess != null) importAccess.conversation(principal, agentId, conversationId);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "审批请求不存在");
        }
        if (importAccess != null) importAccess.approvalConversation(principal, agentId, conversationId, approval.runId());
        if (agentId == null) verifyNativeApproval(principal, approval);
        return approval;
    }

    /** 原生项目审批必须与精确 owner、固定项目和原会话同时匹配，避免错配记录恢复其他会话的运行。 */
    private void verifyNativeApproval(PrincipalRef principal, ToolApprovalRequest approval) {
        if (importAccess == null) throw new IllegalStateException("项目审批访问服务未装配");
        importAccess.verifyNativeApproval(principal, approval);
    }

    private ToolApprovalRequest requireForRun(
            PrincipalRef principal, UUID agentId, UUID runId, UUID approvalId) {
        if (importAccess != null) importAccess.run(principal, agentId, runId);
        return approvalRepository.findByRun(principal.tenantId(), agentId, runId, approvalId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "审批请求不存在"));
    }

    private Map<UUID, ToolApprovalDecision> validateDecisions(
            ToolApprovalRequest request, List<ItemDecision> submitted) {
        if (submitted == null || submitted.size() != request.items().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "必须为全部待审批工具选择允许或拒绝");
        }
        Set<UUID> expected = request.items().stream().map(ToolApprovalItem::id).collect(java.util.stream.Collectors.toSet());
        Map<UUID, ToolApprovalDecision> decisions = new LinkedHashMap<>();
        for (ItemDecision item : submitted) {
            if (item == null || item.itemId() == null || item.decision() == null
                    || !expected.contains(item.itemId()) || decisions.put(item.itemId(), item.decision()) != null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "审批明细不完整或不属于当前请求");
            }
        }
        validateClientProjectApprovals(request, decisions);
        for (ToolApprovalItem item : request.items()) {
            if (LocalProjectToolCatalog.isModelDisclosureReference(request.tenantId(), item.toolId())
                    && decisions.get(item.id()) == ToolApprovalDecision.APPROVE
                    && disclosurePreview(request, item) == null) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "项目片段发送预览已失效，请停止后重新发送");
            }
        }
        return Map.copyOf(decisions);
    }

    /**
     * 客户端项目应用只允许在原始计划版本一致且脱敏预览未掩盖差异时批准。
     *
     * <p>审批摘要是由宿主生成的展示信封，仓储仍是权威证据；不能只信任页面按钮状态。</p>
     */
    void validateClientProjectApprovals(ToolApprovalRequest request,
            Map<UUID, ToolApprovalDecision> decisions) {
        if (clientProjectOperations == null) return;
        java.util.regex.Pattern reference = java.util.regex.Pattern.compile(
                "^项目操作 operationId=([0-9a-f-]{36}) version=([1-9][0-9]*) digest=([0-9a-f]{64})$");
        for (ToolApprovalItem item : request.items()) {
            if (decisions.get(item.id()) != ToolApprovalDecision.APPROVE) continue;
            if ("client_project_run_command".equals(item.toolName())) {
                if (clientProjectCommands == null) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "设备项目命令服务未装配，不能批准");
                }
                try {
                    clientProjectCommands.validateApproval(ToolApprovalDecision.APPROVE,
                            request.tenantId(), request.requestedBy(), item.inputSummary());
                } catch (IllegalArgumentException invalid) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "设备项目命令版本、摘要或状态已变化，不能批准");
                }
                continue;
            }
            if (!"client_project_apply_changes".equals(item.toolName())) continue;
            var match = reference.matcher(item.inputSummary());
            if (!match.matches()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "设备项目审批缺少可核验的操作编号、版本或摘要");
            }
            UUID operationId = UUID.fromString(match.group(1));
            long version = Long.parseLong(match.group(2));
            ClientProjectOperation operation = clientProjectOperations.find(
                    request.tenantId(), request.requestedBy(), operationId).orElse(null);
            if (operation == null || operation.state() != ClientProjectOperation.State.PROPOSED
                    || operation.version() != version
                    || !operation.planDigest().equals(match.group(3))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "设备项目操作版本、摘要或状态已变化，不能批准");
            }
            if (!operation.displayExact()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "脱敏预览掩盖了实际文件差异，不能批准；请缩小变更范围或选择拒绝");
            }
        }
    }

    private static ToolApprovalStatus aggregate(java.util.Collection<ToolApprovalDecision> decisions) {
        boolean approved = decisions.contains(ToolApprovalDecision.APPROVE);
        boolean denied = decisions.contains(ToolApprovalDecision.DENY);
        return approved && denied ? ToolApprovalStatus.PARTIALLY_APPROVED
                : approved ? ToolApprovalStatus.APPROVED : ToolApprovalStatus.DENIED;
    }

    /** 原子标记审批过期，并在本实例赢得更新时收口 Run 和加密检查点。 */
    private void expire(PrincipalRef principal, ToolApprovalRequest request, Instant now) {
        expirePending(principal, request, now);
    }

    /**
     * 仅供同包系统调度使用，不读取或借用发起人的旧权限，不触发 Runtime。
     * tenant 来源于仓储候选；固定主体没有工具执行权限，不能由 HTTP 请求提供。
     */
    boolean expireFromSystem(ToolApprovalRequest request, Instant cutoff) {
        return expirePending(new PrincipalRef(request.tenantId(), "system:approval-expiry", "审批过期系统任务", Set.of()),
                request, cutoff);
    }

    /** JDBC 中审批、等待 Run、检查点和严格审计共用短事务，失败直接回滚，不做运行失败补偿。 */
    private boolean expirePending(PrincipalRef actor, ToolApprovalRequest request, Instant cutoff) {
        Supplier<Boolean> operation = () -> {
            if (!actor.tenantId().equals(request.tenantId())) {
                throw new IllegalArgumentException("审批归属与可信上下文不一致");
            }
            if (!approvalRepository.expirePending(request, actor.principalId(), cutoff)) {
                return false;
            }
            // 过期收口使用审批原主体定位运行，并复核所对应的原会话；系统任务身份只用于记录审计。
            var owner = new PrincipalRef(request.tenantId(), request.requestedBy(), request.requestedBy(), Set.of());
            var originalRun = request.agentId() == null && importAccess != null
                    ? java.util.Optional.ofNullable(importAccess.nativeRun(owner, request.runId(), request.conversationId()))
                    : findRun(owner, request.agentId(), request.runId());
            originalRun.filter(run -> run.status() == RunStatus.WAITING_APPROVAL)
                    .ifPresent(run -> {
                        // Run 的归属必须与审批发起事实一致；系统身份不能替代或修复错配的资源上下文。
                        if (!request.requestedBy().equals(run.principalId())) {
                            throw new IllegalStateException("审批与等待运行发起人不一致");
                        }
                        if (runRepository.expireWaitingApproval(run, cutoff)) {
                            // 状态槽属于运行发起人，系统审计身份不能替换状态槽中的 principalId。
                            runExecutionService.cleanupEphemeralAuthorization(actor, run);
                            deleteCheckpoint(actor, run);
                            expireTrial(actor, request, run, cutoff);
                            auditAppender.append(request.tenantId(), actor.principalId(), "AGENT_RUN", "RUN",
                                    run.id().toString(), "DENIED", "工具审批已过期，等待运行已结束");
                        }
                    });
            auditAppender.append(request.tenantId(), actor.principalId(), "TOOL_APPROVAL_EXPIRE", "TOOL_APPROVAL",
                    request.id().toString(), "EXPIRED", "高风险工具审批请求已过期");
            return true;
        };
        Supplier<Boolean> guardedOperation = () -> skillWorkUnit == null
                ? operation.get() : skillWorkUnit.execute(operation);
        if (transactionTemplate == null) {
            return runExecutionService.controls().withRun(request.runId(), guardedOperation);
        }
        // 使用同一事务管理器；只为本条收口设置超时，不修改共享模板的运行时配置。
        TransactionTemplate expiryTransaction = new TransactionTemplate(transactionTemplate.getTransactionManager());
        expiryTransaction.setTimeout(10);
        return runExecutionService.controls().withRun(request.runId(),
                () -> Boolean.TRUE.equals(expiryTransaction.execute(status -> guardedOperation.get())));
    }

    /** 仅处理同一可信 TEST Run 的等待试运行，保留已完成发布依据和正式会话的隔离。 */
    private void expireTrial(PrincipalRef actor, ToolApprovalRequest request, RunRecord run, Instant cutoff) {
        if (request.scope() != ToolApprovalScope.RUN || trialRepository == null) return;
        trialRepository.find(request.tenantId(), run.id())
                .filter(trial -> trial.status() == SkillTrialStatus.WAITING_APPROVAL || trial.status() == SkillTrialStatus.RUNNING)
                .ifPresent(trial -> {
                    if (!trial.agentId().equals(run.agentId()) || !trial.createdBy().equals(run.principalId())
                            || run.kind() != com.cmagent.core.domain.RunKind.TEST) {
                        throw new IllegalStateException("审批关联试运行归属不一致");
                    }
                    SkillTrial failed = new SkillTrial(trial.runId(), trial.tenantId(), trial.skillId(), trial.versionId(),
                            trial.agentId(), trial.mappingRevision(), SkillTrialStatus.FAILED, false, trial.createdBy(),
                            trial.createdAt(), cutoff);
                    if (!trialRepository.update(failed, trial.status())) {
                        throw new IllegalStateException("审批过期时试运行状态已变化");
                    }
                    auditAppender.append(request.tenantId(), actor.principalId(), "SKILL_TRIAL_COMPLETE", "SKILL",
                            trial.skillId().toString(), "FAILED", "工具审批过期，试运行已结束");
                });
    }

    /**
     * 已失败执行的补偿与停止/过期共用短锁；JDBC 中 Run 和检查点清理共用短事务。
     * 即使 Runtime 已先写入终态也要删除 ASK 状态，不因终态过滤跳过清理；仓储归属是唯一可信来源。
     */
    void closeFailedRun(PrincipalRef principal, UUID agentId, UUID runId) {
        runExecutionService.controls().withRun(runId, () -> inTransaction(() -> {
            RunRecord current = findRun(principal, agentId, runId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "运行不存在"));
            if (!current.principalId().equals(principal.principalId())) {
                throw new IllegalArgumentException("失败运行不属于当前发起主体");
            }
            if (current.status().isActive()) runPersistenceService.completeFailure(principal, current);
            runExecutionService.cleanupEphemeralAuthorization(principal, current);
            deleteCheckpoint(principal, current);
            return true;
        }));
    }

    /** 原生项目运行必须从项目绑定和精确 owner 解析；空 Agent 不是跨主体查询的通配符。 */
    private java.util.Optional<RunRecord> findRun(PrincipalRef principal, UUID agentId, UUID runId) {
        if (agentId != null) return runRepository.findByTenantAndAgentAndId(principal.tenantId(), agentId, runId);
        if (importAccess == null) return java.util.Optional.empty();
        return java.util.Optional.ofNullable(importAccess.nativeRun(principal, runId));
    }

    /** Run 进入终态后删除同一可信主体和 runId 对应的 AgentScope 状态槽。 */
    private void deleteCheckpoint(PrincipalRef principal, RunRecord run) {
        checkpointRepository.deleteSession(
                principal.tenantId(), principal.tenantId() + ":" + run.principalId(), run.id().toString());
    }

    private ToolApprovalView view(PrincipalRef principal, ToolApprovalRequest request) {
        // 来源可能在查询与视图组装间由空会话切换；返回任何审批明细前再按固定Run复核私有性。
        if (request.agentId() == null) verifyNativeApproval(principal, request);
        else if (importAccess != null) importAccess.run(principal, request.agentId(), request.runId());
        boolean canDecide = request.status() == ToolApprovalStatus.PENDING
                && !request.isExpired(clock.instant())
                && request.requestedBy().equals(principal.principalId())
                && permissionEvaluator.check(principal, "agent:approve").allowed()
                && permissionEvaluator.check(principal, "agent:run").allowed();
        return new ToolApprovalView(
                request.id(), request.agentId(), request.conversationId(), request.runId(), request.status(),
                request.version(), redactor.redact(request.requestedByDisplayName()),
                request.decidedByDisplayName() == null ? null : redactor.redact(request.decidedByDisplayName()),
                request.decidedAt(), canDecide, request.expiresAt(), request.items().stream()
                .map(item -> new ToolApprovalItemView(
                        item.id(), item.toolCallId(), item.toolId(), item.toolName(), item.riskLevel(),
                        item.inputSummary(), item.decision(), canDecide ? disclosurePreview(request, item) : null)).toList());
    }

    /**
     * 精确定位待审批 Run 的加密预览；调用方已经根据当前认证主体核对项目和审批所有权。
     * 调用 ID 与摘要同时匹配才能显示预览或接受批准，防止读取后续片段或拿旧预览确认。
     */
    private ProjectModelDisclosureState.Preview disclosurePreview(ToolApprovalRequest request, ToolApprovalItem item) {
        if (agentStateStore == null || !LocalProjectToolCatalog.isModelDisclosureReference(request.tenantId(), item.toolId())
                || !ProjectModelDisclosureState.NAME.equals(item.toolName())) {
            return null;
        }
        return agentStateStore.get(request.tenantId() + ":" + request.requestedBy(), request.runId().toString(),
                        ProjectModelDisclosureState.KEY, ProjectModelDisclosureState.class)
                .map(ProjectModelDisclosureState::pending)
                .filter(proposal -> item.toolCallId().equals(proposal.callId()) && item.inputHash().equals(proposal.inputHash()))
                .map(ProjectModelDisclosureState.Proposal::preview).orElse(null);
    }

    /** 在 JDBC 模式复用同一短事务；memory 模式直接执行。 */
    private <T> T inTransaction(Supplier<T> action) {
        if (transactionTemplate == null) {
            return action.get();
        }
        T result = transactionTemplate.execute(status -> action.get());
        return java.util.Objects.requireNonNull(result, "审批事务结果不能为空");
    }

    /**
     * 客户端仅能提交审批明细标识与决定。
     *
     * @param itemId 服务端公开的审批明细标识
     * @param decision 对本次具体工具调用的允许或拒绝决定
     */
    public record ItemDecision(UUID itemId, ToolApprovalDecision decision) {
    }

    /**
     * 审批请求对外视图，不包含 tenant、输入哈希或检查点。
     *
     * @param approvalId 审批请求公开标识
     * @param agentId 当前 Agent 标识
     * @param conversationId 当前会话标识
     * @param runId 被暂停的 Run 标识
     * @param status 审批请求生命周期状态
     * @param version 客户端提交决定时使用的乐观锁版本
     * @param requestedByDisplayName 已脱敏的运行发起人展示名称
     * @param decidedByDisplayName 已脱敏的审批人展示名称，待审批时为空
     * @param decidedAt 审批决定生效时间，待审批时为空
     * @param canDecide 当前认证主体是否可以提交决定，仅用于前端展示
     * @param expiresAt 服务端权威过期时间
     * @param items 本轮全部待确认工具调用的安全视图
     */
    public record ToolApprovalView(
            UUID approvalId, UUID agentId, UUID conversationId, UUID runId, ToolApprovalStatus status,
            long version, String requestedByDisplayName, String decidedByDisplayName, Instant decidedAt,
            boolean canDecide, Instant expiresAt, List<ToolApprovalItemView> items
    ) {
        public ToolApprovalView {
            items = List.copyOf(items);
        }
    }

    /**
     * 审批明细对外视图。模型发送的准确预览仅供当前请求发起人在待审批时读取。
     *
     * @param itemId 审批明细公开标识
     * @param toolCallId AgentScope 工具调用标识
     * @param toolId CM Agent 工具标识
     * @param toolName 创建审批时的工具名称快照
     * @param riskLevel 创建审批时的风险等级快照
     * @param inputSummary 已脱敏且限长的纯文本参数摘要
     * @param decision 已提交的决定，待审批时为空
     * @param preview 当前模型片段准确预览，普通工具及历史审批为空
     */
    public record ToolApprovalItemView(
            UUID itemId, String toolCallId, UUID toolId, String toolName,
            com.cmagent.core.domain.ToolRiskLevel riskLevel, String inputSummary, ToolApprovalDecision decision,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
            ProjectModelDisclosureState.Preview preview) {
    }

    /**
     * 决定接受后的 SSE 恢复结果。
     *
     * @param decision 已原子接受的审批权威状态
     * @param run 恢复后的运行结果，可能再次进入等待审批
     * @param assistantMessage 最终 assistant 消息；暂停或无最终消息时为空
     * @param nextApproval 再次遇到 HIGH 工具时创建的新审批；否则为空
     */
    public record ApprovalResumeOutcome(
            ToolApprovalView decision, AgentRunResult run,
            ConversationMessage assistantMessage, ToolApprovalView nextApproval) {
    }

    /** TEST Run 审批过期时以与会话审批相同的原子边界收口运行、检查点和审计。 */
    private void expireRun(PrincipalRef principal, ToolApprovalRequest request, Instant now) {
        expirePending(principal, request, now);
    }

    /**
     * 审批事实无法创建时强制关闭仍活动的 Run 和其加密状态槽。
     *
     * <p>该补偿不能回滚已经持久化的等待状态；关闭而非重试可确保 HIGH 工具不会在缺少可审计审批事实时恢复。</p>
     */
    public void failRunAfterApprovalCreationFailure(PrincipalRef principal, UUID agentId, UUID runId) {
        RunRecord current = findRun(principal, agentId, runId).orElse(null);
        if (current == null) {
            return;
        }
        closeFailedRun(principal, agentId, runId);
        auditAppender.append(principal.tenantId(), principal.principalId(), "TOOL_APPROVAL_CREATE_FAILED",
                "RUN", runId.toString(), "FAILED", "审批创建失败，已关闭等待恢复的运行");
    }

    /** TEST Run 审批恢复结果，不包含会话消息。 */
    public record RunApprovalResumeOutcome(
            ToolApprovalView decision, AgentRunResult run, ToolApprovalView nextApproval) {
    }

    /** 标识已提交审批后的下一轮审批创建失败，调用方可据此同步收口关联试运行。 */
    public static final class ApprovalCreationFailure extends RuntimeException {
        /** 保留审批创建的原始失败原因，供统一异常边界生成安全错误响应。 */
        public ApprovalCreationFailure(RuntimeException cause) {
            super(cause.getMessage(), cause);
        }
    }
}
