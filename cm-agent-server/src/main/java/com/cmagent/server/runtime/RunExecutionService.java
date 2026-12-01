package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentProgressEvent;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.AgentMessageSnapshot;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.ToolCallRecord;
import com.cmagent.core.domain.ToolDefinition;
import com.cmagent.core.domain.ToolGrant;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ToolDefinitionRepository;
import com.cmagent.core.repository.ToolGrantRepository;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.RuntimeApprovalDecisions;
import com.cmagent.core.runtime.SkillAccessException;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.ToolAuthorizationPolicy;
import com.cmagent.server.audit.AuditPersistenceException;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

@Service
/** 编排 Agent 单轮运行，连接运行时、工具治理、持久化和输出脱敏边界。 */
public class RunExecutionService {
    /** 原生项目模型与工具授权快照，只由可信运行来源触发。 */
    private ProjectRuntimeModelService projectModels;
    @Autowired void configureProjectModels(ProjectRuntimeModelService models) {
        this.projectModels = models;
    }
    /** 项目专用来源/工具快照，不覆盖旧参考资料合同。 */
    private LocalProjectRunService projectRuns;
    @Autowired void configureProjectRuns(org.springframework.beans.factory.ObjectProvider<LocalProjectRunService> provider) { projectRuns = provider.getIfAvailable(); }
    /** 已配对设备项目只读运行来源。 */
    private ClientProjectRunService clientProjectRuns;
    @Autowired void configureClientProjectRuns(
            org.springframework.beans.factory.ObjectProvider<ClientProjectRunService> provider) {
        clientProjectRuns = provider.getIfAvailable();
    }
    /** 客户端项目命令完成屏障；未装配命令能力时保持空。 */
    private ClientProjectCommandService clientProjectCommands;
    @Autowired void configureClientProjectCommands(
            org.springframework.beans.factory.ObjectProvider<ClientProjectCommandService> provider) {
        clientProjectCommands = provider.getIfAvailable();
    }
    /** 审批恢复等跨层入口复用的持久执行归属门禁。 */
    private ClientProjectRunRecoveryService clientProjectRecovery;
    @Autowired void configureClientProjectRecovery(
            org.springframework.beans.factory.ObjectProvider<ClientProjectRunRecoveryService> provider) {
        clientProjectRecovery = provider.getIfAvailable();
    }
    /** 运行和审批恢复读取首发时固定的执行侧，过期设备授权不能退回项目目录。 */
    private com.cmagent.core.repository.RunRepository executionScopes;

    @Autowired void configureExecutionScopes(com.cmagent.core.repository.RunRepository repository) {
        executionScopes = repository;
    }
    /**
     * 在调用方事务内核对设备项目 Run 仍归当前代次所有；普通 Run 不受影响。
     *
     * @param run 可信仓储读取的 Run
     */
    void requireClientProjectOwnership(RunRecord run) {
        if (clientProjectRecovery != null) clientProjectRecovery.requireCurrentOwnership(run);
    }
    /** 审批拒绝、停止或过期由审批服务收口时，也必须撤销项目 Run 快照并记录同一撤销审计。 */
    void cleanupEphemeralAuthorization(PrincipalRef principal, RunRecord run) {
        if (!principal.tenantId().equals(run.tenantId())) throw new SecurityException("运行清理租户不匹配");
        // 调度器的审计主体可能是 system:approval-expiry；临时授权槽仍属于仓储 Run 的原发起人。
        // 此内部链路只撤销授权、不授予能力，不能把系统主体当成快照 owner，也不能使用请求传入的 owner。
        PrincipalRef owner = principal.principalId().equals(run.principalId()) ? principal
                : new PrincipalRef(run.tenantId(), run.principalId(), run.principalId(), java.util.Set.of());
        if (projectRuns != null) projectRuns.cleanup(owner, run);
        if (clientProjectRuns != null) clientProjectRuns.cleanup(owner, run);
        if (projectModels != null) projectModels.cleanup(run);
    }
    /** 所有会话、审批恢复与停止共享本实例的句柄和短锁，不提供跨实例命令路由。 */
    private final RunControlRegistry controls = new RunControlRegistry();

    RunControlRegistry controls() { return controls; }

    boolean supportsCancellation() { return runtime.supportsCancellation(); }
    private static final String CONTROLLED_FAILURE = "Agent 运行失败";
    private static final int EXECUTION_TRACE_PAYLOAD_MAX_CHARACTERS = 12_000;
    private static final Logger log = LoggerFactory.getLogger(RunExecutionService.class);

    private final AgentRuntime runtime;
    private final AgentDefinitionRepository agentRepository;
    private final ModelConfigRepository modelConfigRepository;
    private final ToolDefinitionRepository toolRepository;
    private final ToolGrantRepository grantRepository;
    private final ToolAuthorizationPolicy toolAuthorizationPolicy;
    private final RunPersistenceService persistenceService;
    private final SensitiveDataRedactor redactor;
    private final ErrorDiagnosticLogger diagnosticLogger;
    private final SkillRuntimeService skillRuntimeService;
    /** Spring启动时固定资料治理服务；旧手工装配保留不携带资料的调用方式。 */
    private WorkspaceContextService workspaceContexts;
    /** 独立单轮也固定三态选择，避免同步和 SSE 使用不同目录规则。 */
    private WorkspaceSelectionService workspaceSelections;
    @Autowired
    void configureWorkspaceSelections(WorkspaceSelectionService service) { this.workspaceSelections = service; }

    /** 本机客户端为可选部署能力；关闭时不接受任何设备选择。 */
    private LocalClientAuthorizationService localClients;
    @Autowired
    void configureLocalClients(org.springframework.beans.factory.ObjectProvider<LocalClientAuthorizationService> provider) {
        localClients = provider.getIfAvailable();
    }

    @Autowired
    void configureWorkspaceContexts(WorkspaceContextService service) { this.workspaceContexts = Objects.requireNonNull(service); }

    @Autowired
    /**
     * 创建 {@code RunExecutionService} 实例并保存其运行所需依赖。
     *
     * @param runtime 执行 Agent 请求的运行时实现
     * @param agentRepository 负责访问领域数据的仓储。
     * @param modelConfigRepository 负责访问领域数据的仓储。
     * @param toolRepository 负责访问领域数据的仓储。
     * @param grantRepository 负责访问领域数据的仓储。
     * @param toolAuthorizationPolicy 校验 Agent 工具授权关系的策略
     * @param persistenceService 负责当前业务流程的服务。
     * @param redactor 负责清理敏感文本的脱敏器。
     * @param diagnosticLogger 记录运行失败的脱敏诊断日志。
     * @param skillRuntimeService 在进入 Runtime 前固定或恢复技能快照。
     */
    public RunExecutionService(
            AgentRuntime runtime,
            AgentDefinitionRepository agentRepository,
            ModelConfigRepository modelConfigRepository,
            ToolDefinitionRepository toolRepository,
            ToolGrantRepository grantRepository,
            ToolAuthorizationPolicy toolAuthorizationPolicy,
            RunPersistenceService persistenceService,
            SensitiveDataRedactor redactor,
            ErrorDiagnosticLogger diagnosticLogger,
            SkillRuntimeService skillRuntimeService
    ) {
        this.runtime = Objects.requireNonNull(runtime, "runtime 不能为空");
        this.agentRepository = Objects.requireNonNull(agentRepository, "agentRepository 不能为空");
        this.modelConfigRepository = Objects.requireNonNull(modelConfigRepository, "modelConfigRepository 不能为空");
        this.toolRepository = Objects.requireNonNull(toolRepository, "toolRepository 不能为空");
        this.grantRepository = Objects.requireNonNull(grantRepository, "grantRepository 不能为空");
        this.toolAuthorizationPolicy = Objects.requireNonNull(toolAuthorizationPolicy, "toolAuthorizationPolicy 不能为空");
        this.persistenceService = Objects.requireNonNull(persistenceService, "persistenceService 不能为空");
        this.redactor = Objects.requireNonNull(redactor, "redactor 不能为空");
        this.diagnosticLogger = Objects.requireNonNull(diagnosticLogger, "diagnosticLogger 不能为空");
        this.skillRuntimeService = Objects.requireNonNull(skillRuntimeService, "skillRuntimeService 不能为空");
    }

    /**
     * 执行 Agent 的单轮运行，并持久化运行状态和工具调用结果。
     *
     * <p>调用方已完成运行权限校验；本方法负责在租户边界内校验运行资源、筛选授权工具，
     * 创建运行记录后调用 Runtime。执行成功时持久化终态和工具调用并返回脱敏结果；执行失败时
     * 根据异常类型完成失败状态与审计收口，并保留审计或数据库异常的原始语义。</p>
     *
     * @param principal 当前认证主体
     * @param agentId   待运行的 Agent 标识
     * @param input     用户输入
     * @return Agent 运行结果
     * @throws ResponseStatusException   Agent 不存在、未启用或不可运行时抛出
     * @throws RuntimeExecutionException 运行时或受治理工具调用失败时抛出
     */
    public AgentRunResult run(PrincipalRef principal, UUID agentId, String input) {
        return run(principal, agentId, input, ignored -> {
        });
    }

    /**
     * 执行 Agent 单轮运行，并在模型输出可用时向调用方发送已脱敏的文本片段。
     *
     * <p>运行记录仍只在最终结果产生后落库，避免把不完整输出写成已完成结果；流式消费者仅用于
     * 当前连接的即时展示，且所有片段都先经过与最终输出相同的脱敏边界。</p>
     *
     * @param principal 当前认证主体
     * @param agentId 待运行的 Agent 标识
     * @param input 用户输入
     * @param outputDeltaConsumer 接收脱敏文本增量的消费者
     * @return Agent 运行结果
     */
    public AgentRunResult run(
            PrincipalRef principal,
            UUID agentId,
            String input,
            Consumer<String> outputDeltaConsumer
    ) {
        return run(principal, agentId, input, null, outputDeltaConsumer);
    }

    /**
     * 固定独立运行的逻辑选择，失败不进入模型；旧调用省略选择时保持 DEFAULT。
     * @param principal 可信主体
     * @param agentId 目标 Agent
     * @param input 用户输入
     * @param selection 可省略的目录选择
     * @param outputDeltaConsumer 安全文本消费者
     * @return 持久化运行结果
     */
    public AgentRunResult run(PrincipalRef principal, UUID agentId, String input,
            com.cmagent.core.domain.WorkspaceSelection selection, Consumer<String> outputDeltaConsumer) {
        return run(principal, agentId, input, selection, null, outputDeltaConsumer);
    }

    /** 固定本轮设备授权后启动独立运行；设备与工作区选择能力互斥。 */
    public AgentRunResult run(PrincipalRef principal, UUID agentId, String input,
            com.cmagent.core.domain.WorkspaceSelection selection, LocalClientRunSelection localClient,
            Consumer<String> outputDeltaConsumer) {
        // 手工装配旧服务只兼容 DEFAULT，不能静默忽略调用方显式选择的资料边界。
        if (workspaceSelections == null && selection != null && selection.mode() != com.cmagent.core.domain.WorkspaceSelection.Mode.DEFAULT)
            throw new IllegalStateException("当前服务未装配工作区选择能力");
        if (localClient != null && localClients == null)
            throw new IllegalStateException("当前服务未启用本机客户端");
        if (localClient != null && selection != null
                && selection.mode() != com.cmagent.core.domain.WorkspaceSelection.Mode.DEFAULT)
            throw new IllegalArgumentException("本机客户端授权不能与工作区选择同时使用");
        Objects.requireNonNull(outputDeltaConsumer, "outputDeltaConsumer 不能为空");
        ResolvedRunContext context = resolve(principal, agentId);
        UUID runId = UUID.randomUUID();
        var workspace = workspaceSelections == null ? null : workspaceSelections.forRun(principal, agentId, runId, selection);
        RunRecord runningRun = workspace!=null && workspace.selection().mode()==com.cmagent.core.domain.WorkspaceSelection.Mode.IMPORTED
                ? persistenceService.start(principal,context.agent().id(),input,runId,com.cmagent.core.domain.RunKind.NORMAL,3)
                : persistenceService.start(principal,context.agent().id(),input,runId);
        try {
            if (workspace != null) workspaceSelections.saveRun(workspace);
            if (localClient != null) {
                // 独立 Run 没有会话审批入口，因此本机设备授权使用运行级入口；浏览器当前只开放会话流。
                throw new IllegalStateException("独立运行暂不开放本机客户端授权");
            }
        } catch (RuntimeException failure) {
            // 新增选择持久化属于严格边界；收口失败不能被旧 best-effort 路径吞掉。
            try { persistenceService.completeFailure(principal, runningRun); }
            catch (RuntimeException cleanup) { cleanup.addSuppressed(failure); throw cleanup; }
            throw failure;
        }
        return executePrepared(principal, context, runningRun, input, null, null, null, null,
                delta -> outputDeltaConsumer.accept(delta.delta()), ignored -> {
                }).run();
    }

    /**
     * 使用已经落库的 RUNNING 记录执行会话运行，避免重复创建 Run。
     *
     * <p>调用方必须先在短事务中完成 USER 消息和该 Run 的创建；本方法只执行模型、工具治理和既有的
     * Run 收口流程。{@code conversationId} 仅传递给 Runtime 用于选择会话 session，不能替代运行记录的
     * tenant、Agent 归属校验。</p>
     *
     * @param principal 提供可信租户和主体的已认证上下文
     * @param agentId 预创建 Run 必须归属的 Agent 标识
     * @param runningRun 已持久化且仍处于 {@code RUNNING} 的运行记录
     * @param runtimeInput 已拼接历史边界并脱敏后的本轮输入
     * @param conversationId 可选的会话标识；传统单轮运行传 {@code null}
     * @param deltaConsumer 接收已在本服务边界脱敏的文本增量
     * @return 带持久化 Run 终态和可选 assistant 安全快照的结果
     */
    public AgentRuntimeResult runPrepared(
            PrincipalRef principal,
            UUID agentId,
            RunRecord runningRun,
            String runtimeInput,
            UUID conversationId,
            Consumer<AgentTextDelta> deltaConsumer
    ) {
        return runPrepared(principal, agentId, runningRun, runtimeInput, conversationId, deltaConsumer, ignored -> {
        });
    }

    /**
     * 使用已经落库的 RUNNING 记录执行会话运行，并转发受控执行进度。
     *
     * <p>思考内容、工具入参、返回值和受控错误都在此可信运行边界完成脱敏与限长；工具进度可携带
     * 工具名称、调用标识、终态和可展示快照，但调用方不能通过该通道取得未经处理的工具参数或结果。</p>
     *
     * @param principal 提供可信租户和主体的已认证上下文
     * @param agentId 预创建 Run 必须归属的 Agent 标识
     * @param runningRun 已持久化且仍处于 {@code RUNNING} 的运行记录
     * @param runtimeInput 已拼接历史边界并脱敏后的本轮输入
     * @param conversationId 可选的会话标识
     * @param deltaConsumer 接收已脱敏的最终回答文本增量
     * @param progressConsumer 接收已脱敏的执行进度
     * @return 带持久化 Run 终态和可选 assistant 安全快照的结果
     */
    public AgentRuntimeResult runPrepared(
            PrincipalRef principal,
            UUID agentId,
            RunRecord runningRun,
            String runtimeInput,
            UUID conversationId,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        Objects.requireNonNull(progressConsumer, "progressConsumer 不能为空");
        if (!principal.tenantId().equals(runningRun.tenantId()) || !agentId.equals(runningRun.agentId())) {
            throw new IllegalArgumentException("预创建 Run 不属于当前租户或 Agent");
        }
        return executePrepared(
                principal, resolve(principal, agentId), runningRun, runtimeInput, conversationId, null, null, null,
                deltaConsumer, progressConsumer);
    }

    /**
     * 使用原 runId、原发起主体和最新工具授权快照恢复 WAITING_APPROVAL 运行。
     *
     * <p>恢复前重新解析 Agent、模型和 ToolGrant；审批只解除 AgentScope ASK，不会跳过
     * 受治理网关的执行前授权、租户与工具状态复核。</p>
     */
    public AgentRuntimeResult resumePrepared(
            PrincipalRef principal,
            UUID agentId,
            RunRecord waitingRun,
            UUID conversationId,
            RuntimeApprovalDecisions decisions,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        Objects.requireNonNull(waitingRun, "waitingRun 不能为空");
        if (waitingRun.status() != com.cmagent.core.domain.RunStatus.WAITING_APPROVAL) {
            throw new IllegalStateException("只能恢复 WAITING_APPROVAL 运行");
        }
        if (!principal.tenantId().equals(waitingRun.tenantId()) || !agentId.equals(waitingRun.agentId())) {
            throw new IllegalArgumentException("待恢复 Run 不属于当前租户或 Agent");
        }
        // 第一版只允许原发起人恢复，不能把审批人或另一个内部调用者的权限借给旧 Run。
        if (!principal.principalId().equals(waitingRun.principalId())) {
            throw new IllegalArgumentException("待恢复 Run 不属于当前发起主体");
        }
        return executePrepared(principal, resolve(principal, agentId), waitingRun, "", conversationId,
                null, Objects.requireNonNull(decisions, "decisions 不能为空"), null, deltaConsumer, progressConsumer);
    }

    /**
     * 使用已经创建的 TEST Run 执行指定技能版本，且不会建立会话或持久化会话消息。
     *
     * <p>选择仅在首次执行时进入 {@link SkillRuntimeService}；恢复审批时只从持久化快照读取，
     * 以避免客户端或候选指针变化重写原试运行的版本事实。</p>
     *
     * @param principal 当前可信认证主体
     * @param agentId 目标 Agent
     * @param runningRun 已保存且类型为 TEST 的运行记录
     * @param runtimeInput 本次真实模型输入
     * @param selection 需要临时注入的指定技能版本
     * @param deltaConsumer 接收脱敏文本增量
     * @param progressConsumer 接收脱敏执行进度
     * @return 运行时结果及可选待审批信息
     */
    public AgentRuntimeResult runTrialPrepared(
            PrincipalRef principal,
            UUID agentId,
            RunRecord runningRun,
            String runtimeInput,
            SkillRuntimeSelection selection,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        Objects.requireNonNull(selection, "selection 不能为空");
        if (runningRun.kind() != com.cmagent.core.domain.RunKind.TEST) {
            throw new IllegalArgumentException("指定技能版本只能通过 TEST Run 执行");
        }
        if (!runningRun.id().equals(selection.trialRunId())) {
            throw new IllegalArgumentException("试运行选择与 Run 不一致");
        }
        if (!principal.tenantId().equals(runningRun.tenantId()) || !agentId.equals(runningRun.agentId())) {
            throw new IllegalArgumentException("预创建 Run 不属于当前租户或 Agent");
        }
        return executePrepared(principal, resolve(principal, agentId), runningRun, runtimeInput, null,
                null, null, selection, deltaConsumer, progressConsumer);
    }

    private AgentRuntimeResult executePrepared(
            PrincipalRef principal,
            ResolvedRunContext context,
            RunRecord runningRun,
            String runtimeInput,
            UUID conversationId,
            com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode,
            RuntimeApprovalDecisions approvalDecisions,
            SkillRuntimeSelection selection,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        return executePrepared(principal, context, runningRun, runtimeInput, conversationId, projectAuthorizationMode,
                approvalDecisions,
                selection, deltaConsumer, progressConsumer, java.util.function.Supplier::get);
    }

    /**
     * 会话调用在运行返回后提供短事务收口，原调用入口仍保留；外部执行不进入该事务。
     * finalizer 必须调用供应器一次，并在同一短事务保存消息或待审批记录。
     */
    AgentRuntimeResult runPreparedAndFinalize(PrincipalRef principal, UUID agentId, RunRecord run, String input,
            UUID conversationId, RuntimeApprovalDecisions decisions, Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer,
            java.util.function.Function<java.util.function.Supplier<AgentRuntimeResult>, AgentRuntimeResult> finalizer) {
        return runPreparedAndFinalize(principal, agentId, run, input, conversationId, null, decisions,
                deltaConsumer, progressConsumer, finalizer);
    }

    /**
     * 会话首发可携带服务端选择后的项目授权方式；审批恢复调用旧重载并由加密快照恢复原值。
     */
    AgentRuntimeResult runPreparedAndFinalize(PrincipalRef principal, UUID agentId, RunRecord run, String input,
            UUID conversationId, com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode,
            RuntimeApprovalDecisions decisions, Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer,
            java.util.function.Function<java.util.function.Supplier<AgentRuntimeResult>, AgentRuntimeResult> finalizer) {
        if (!principal.tenantId().equals(run.tenantId()) || !Objects.equals(agentId, run.agentId())
                || !principal.principalId().equals(run.principalId())) {
            throw new IllegalArgumentException("运行不属于当前可信主体或 Agent");
        }
        return executePrepared(principal, agentId == null ? resolveProject(principal, run) : resolve(principal, agentId), run, input, conversationId,
                projectAuthorizationMode, decisions, null, deltaConsumer, progressConsumer, finalizer);
    }

    private AgentRuntimeResult executePrepared(PrincipalRef principal, ResolvedRunContext context, RunRecord runningRun,
            String runtimeInput, UUID conversationId,
            com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode,
            RuntimeApprovalDecisions approvalDecisions,
            SkillRuntimeSelection selection, Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer,
            java.util.function.Function<java.util.function.Supplier<AgentRuntimeResult>, AgentRuntimeResult> finalizer) {
        Objects.requireNonNull(deltaConsumer, "deltaConsumer 不能为空");
        Objects.requireNonNull(progressConsumer, "progressConsumer 不能为空");
        var localAuthorization = localClients == null ? null
                : localClients.active(principal, runningRun.id()).orElse(null);
        if (localAuthorization != null) {
            if (context.agent() == null) throw new IllegalArgumentException("项目运行不能同时使用本机设备授权");
            // 本机设备与项目/旧参考资料能力互斥；虚拟工具只在本轮权威授权仍有效时注入。
            var tools = new ArrayList<>(context.authorizedTools());
            tools.addAll(localClients.tools(localAuthorization));
            context = new ResolvedRunContext(context.agent(), context.modelConfig(), tools);
        }

        AgentRuntimeResult runtimeEnvelope;
        boolean[] clientCommands = {false};
        try {
            var scope = executionScopes == null ? null : executionScopes
                    .conversationExecutionScope(runningRun.tenantId(), runningRun.id()).orElse(null);
            boolean paired = scope == com.cmagent.core.domain.ConversationExecutionScope.PAIRED_DEVICE;
            if (scope != null && paired != (localAuthorization != null)) {
                throw new RunControlException(com.cmagent.api.ApiErrorCode.RUN_CONTROL_UNAVAILABLE,
                        "本轮执行设备授权不可用，请重新选择后发送新消息");
            }
            var project = paired || projectRuns == null ? null : projectAuthorizationMode == null
                    ? projectRuns.prepare(principal, runningRun, conversationId, context.authorizedTools(),
                            approvalDecisions != null)
                    : projectRuns.prepare(principal, runningRun, conversationId, context.authorizedTools(),
                            projectAuthorizationMode, approvalDecisions != null);
            if (project == null && !paired && clientProjectRuns != null) {
                project = clientProjectRuns.prepare(principal, runningRun, conversationId,
                        context.authorizedTools(), projectAuthorizationMode,
                        approvalDecisions != null);
            }
            if (scope == com.cmagent.core.domain.ConversationExecutionScope.AGENT && project == null) {
                int protocol = executionScopes.workspaceProtocol(runningRun.tenantId(), runningRun.agentId(), runningRun.id());
                if (protocol == com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                        || protocol == com.cmagent.core.domain.ClientProjectBinding.PROTOCOL) {
                    // 已固定的项目运行不能因项目组件或快照暂不可用而退回普通资料链路。
                    throw new RunControlException(com.cmagent.api.ApiErrorCode.PROJECT_BINDING_CONFLICT,
                            "原项目运行范围不可用，请核对项目配置");
                }
            }
            final com.cmagent.core.domain.ProjectRuntimeContext projectContext = project;
            String credentialFingerprint = null;
            if (context.agent() == null) {
                if (projectContext == null || projectModels == null) throw new IllegalStateException("项目运行上下文未装配");
                var prepared = projectModels.prepare(principal, runningRun, projectContext, approvalDecisions != null);
                context = new ResolvedRunContext(null, prepared.model(), context.authorizedTools(), prepared.profile());
                credentialFingerprint = prepared.credentialFingerprint();
            }
            clientCommands[0] = projectContext != null && projectContext.binding() == null;
            boolean projectExtraWorkspace = projectContext != null && runningRun.agentId() != null
                    && localAuthorization == null && workspaceContexts != null;
            boolean workspaceAttempted = (projectContext == null && localAuthorization == null && workspaceContexts != null)
                    || projectExtraWorkspace;
            AgentRuntimeResult workspaceResult = null;
            com.cmagent.core.domain.WorkspaceContextSnapshot preparedWorkspace = null;
            RuntimeException primaryWorkspaceFailure = null;
            try {
                var workspace = !workspaceAttempted ? null
                        : projectExtraWorkspace
                            ? workspaceContexts.prepareForProject(principal, runningRun, projectContext, approvalDecisions != null)
                            : workspaceContexts.prepare(principal, runningRun, approvalDecisions != null);
                preparedWorkspace = workspace;
                // 将完整运行上下文交给 Runtime；Runtime 内部可能继续发起受治理的工具调用。
                var skills = projectContext != null && scope == null ? null : approvalDecisions == null
                        ? skillRuntimeService.prepare(principal, runningRun, selection)
                        : skillRuntimeService.restore(principal, runningRun);
                if (skills != null) skillRuntimeService.verifyRequiredDependencies(skills, context.authorizedTools());
                // 项目专用工具只允许原项目的固定集合。显式按轮选择后，另外保留 Agent 既有业务工具。
                // 选择配对设备时没有项目上下文，项目及设备专用目录工具不会混入设备授权工具。
                var runtimeTools = context.authorizedTools().stream().filter(tool -> {
                    if (projectContext != null && projectContext.protectedToolIds().contains(tool.id())) return true;
                    return (projectContext == null || scope != null)
                            && !LocalProjectToolCatalog.managed(principal.tenantId(), tool.id())
                            && !ClientProjectToolCatalog.managed(principal.tenantId(), tool.id());
                }).toList();
                AgentRunRequest runtimeRequest = new AgentRunRequest(
                        runningRun.id(), principal.tenantId(), context.agent(), context.modelConfig(), principal,
                        runtimeInput, runtimeTools, conversationId, skills == null ? List.of() : skills.versions(),
                        skills == null ? Map.of() : skills.dependencyResolutions(), controls.find(runningRun.id()) == null
                                ? new com.cmagent.core.runtime.RunCancellation()
                                : controls.find(runningRun.id()).cancellation(), workspace, projectContext,
                        localAuthorization, projectContext == null || projectContext.binding() == null ? null
                                : new com.cmagent.core.runtime.ProjectModelDisclosureGateway() {
                                    @Override public String redact(String value) { return redactor.redact(value); }

                                    @Override public void beforeSend(boolean automatic) {
                                        projectRuns.authorizeModelDisclosure(principal, runningRun, projectContext, automatic);
                                    }
                                }, context.profile(), credentialFingerprint
                );
                Consumer<AgentTextDelta> safeDelta = delta -> {
                    // 流式分片可能仅包含换行或缩进空格，必须通过 redactStreamDelta 保留，
                    // 否则 Markdown 代码块/标题/表格在接收阶段会缺失换行与缩进，直到终态整段重绘才恢复。
                    String text = redactor.redactStreamDelta(delta.delta());
                    if (text.isEmpty()) return;
                    var execution = controls.find(runningRun.id());
                    if (execution != null) {
                        if (execution.cancellation().isRequested()) return;
                        execution.append(text);
                    }
                    deltaConsumer.accept(new AgentTextDelta(delta.replyId(), delta.blockId(), text));
                };
                Consumer<AgentProgressEvent> safeProgress = progress -> {
                    if (!runtimeRequest.cancellation().isRequested()) progressConsumer.accept(redactProgress(progress));
                };
                try {
                    workspaceResult = approvalDecisions == null
                            ? runtime.runStructured(runtimeRequest, safeDelta, safeProgress)
                            : runtime.resumeStructured(runtimeRequest, approvalDecisions, safeDelta, safeProgress);
                } finally {
                    // 项目命令返回的是异步启动状态，专属Job仍持有本Run的调用许可直到实际退出。
                    // 模型即使提前回答、再次ASK或抛错，也须在锁和数据库事务之外等待该许可释放，
                    // 否则Run会提前终结并释放停止句柄，使仍在执行的进程无法通过运行入口停止。
                    if (projectContext != null) runtimeRequest.cancellation().awaitQuiescence();
                }
                if (workspace != null && workspaceResult.run().status() == com.cmagent.core.domain.RunStatus.WAITING_APPROVAL) {
                    if (projectExtraWorkspace) workspaceContexts.retainForProject(runningRun, projectContext, workspace);
                    else workspaceContexts.retain(runningRun, workspace);
                }
                if (projectContext != null && workspaceResult.run().status() == com.cmagent.core.domain.RunStatus.WAITING_APPROVAL) {
                    if (projectContext.binding() != null) projectRuns.retain(principal, runningRun, projectContext);
                    else clientProjectRuns.retain(principal, runningRun, projectContext);
                }
            } catch (RuntimeException failure) {
                primaryWorkspaceFailure = failure;
                throw failure;
            } finally {
                // 在进入最终Run/文件发布短事务之前清理资料状态，清理失败必须阻止成功；ASK正常交付才保留。
                // 项目运行未配置额外参考资料（preparedWorkspace == null 且未在准备阶段出错）时跳过无谓清理。
                boolean shouldCleanupWorkspace = workspaceAttempted
                        && (!projectExtraWorkspace || preparedWorkspace != null || primaryWorkspaceFailure != null)
                        && (primaryWorkspaceFailure != null || workspaceResult == null
                        || workspaceResult.run().status() != com.cmagent.core.domain.RunStatus.WAITING_APPROVAL);
                if (shouldCleanupWorkspace) {
                    try { workspaceContexts.cleanup(principal, runningRun); }
                    catch (RuntimeException cleanup) {
                        if (primaryWorkspaceFailure != null && cleanup != primaryWorkspaceFailure) cleanup.addSuppressed(primaryWorkspaceFailure);
                        throw cleanup;
                    }
                }
                if (projectContext != null && (primaryWorkspaceFailure != null || workspaceResult == null
                        || workspaceResult.run().status() != com.cmagent.core.domain.RunStatus.WAITING_APPROVAL)) {
                    if (runningRun.agentId() == null && projectModels != null) projectModels.cleanup(runningRun);
                    if (projectContext.binding() != null) {
                        projectRuns.cleanup(principal, runningRun, projectContext.authorizationMode());
                    } else {
                        clientProjectRuns.cleanup(principal, runningRun);
                    }
                }
            }
            runtimeEnvelope = workspaceResult;
        } catch (RunControlException expectedFailure) {
            // 模型选择缺失或恢复时变化属于可操作冲突；失败须关闭原 Run，不能降级为新模型继续执行。
            if (runningRun.agentId() == null) {
                try { cleanupEphemeralAuthorization(principal, runningRun); }
                catch (RuntimeException cleanup) { cleanup.addSuppressed(expectedFailure); throw cleanup; }
            }
            try { persistenceService.completeFailure(principal, runningRun); }
            catch (RuntimeException closure) { closure.addSuppressed(expectedFailure); throw closure; }
            throw expectedFailure;
        } catch (LocalProjectAccessException projectFailure) {
            // 项目服务已记录同号脱敏诊断，只完成Run失败状态，不重复打印或改写错误编号。
            try { persistenceService.completeFailure(principal, runningRun); }
            catch (RuntimeException closure) { closure.addSuppressed(projectFailure); throw closure; }
            throw projectFailure;
        } catch (AuditPersistenceException auditFailure) {
            // 审计持久化失败时尽力关闭运行记录，并保留原异常交给上层严格处理。
            bestEffortFailureClosure(principal, runningRun);
            throw auditFailure;
        } catch (DataAccessException dataFailure) {
            // 业务数据持久化失败同样尝试关闭运行记录，避免掩盖原始数据库异常。
            bestEffortFailureClosure(principal, runningRun);
            throw dataFailure;
        } catch (com.cmagent.core.runtime.WorkspaceContextException workspaceFailure) {
            // 资料边界已记录安全诊断，保持稳定错误码/编号；不降级成无资料的新执行。
            try { persistenceService.completeFailure(principal, runningRun); }
            catch (RuntimeException closure) { closure.addSuppressed(workspaceFailure); throw closure; }
            throw workspaceFailure;
        } catch (SkillAccessException skillFailure) {
            // 技能异常已经具备稳定错误码和错误编号；只收口 Run，不能包装成泛化运行错误后丢失语义。
            try {
                persistenceService.completeFailure(principal, runningRun);
            } catch (RuntimeException closureFailure) {
                closureFailure.addSuppressed(skillFailure);
                throw closureFailure;
            }
            throw skillFailure;
        } catch (RuntimeException runtimeFailure) {
            if (clientCommands[0] && clientProjectCommands != null) {
                clientProjectCommands.requestRunStop(principal.tenantId(),
                        principal.principalId(), runningRun.id());
            }
            if(runtimeFailure instanceof com.cmagent.core.runtime.ToolInvocationInfrastructureException
                    && runtimeFailure.getCause() instanceof LocalProjectAccessException projectFailure) {
                // 适配器的致命门控保留此安全原因；诊断已由项目边界完成，响应必须沿用同一个编号。
                try { persistenceService.completeFailure(principal,runningRun); }
                catch(RuntimeException closure) { closure.addSuppressed(projectFailure);throw closure; }
                throw projectFailure;
            }
            // 普通 Runtime 异常先记录可关联诊断，再依次尝试完成失败状态和失败审计。
            diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                    runningRun.id().toString(), "AGENT_RUNTIME", "RUNTIME_EXECUTION_FAILED",
                    principal.tenantId().toString(), principal.principalId(),
                    context.agent() == null ? "-" : context.agent().id().toString(),
                    runningRun.id().toString(), "-", "-", "AGENT"
            ), runtimeFailure);
            try {
                persistenceService.completeFailure(principal, runningRun);
            } catch (AuditPersistenceException | DataAccessException failureClosureFailure) {
                failureClosureFailure.addSuppressed(runtimeFailure);
                throw failureClosureFailure;
            } catch (RuntimeException failureClosureFailure) {
                log.warn("运行失败收口未完成。runId={}, reason={}",
                        runningRun.id(), redactor.redact(failureClosureFailure.getMessage()));
            }
            try {
                bestEffortFailureAudit(principal, runningRun);
            } catch (AuditPersistenceException auditFailure) {
                auditFailure.addSuppressed(runtimeFailure);
                throw auditFailure;
            }
            throw new RuntimeExecutionException(runtimeFailure);
        }

        AgentRuntimeResult envelope = runtimeEnvelope;
        ResolvedRunContext resolvedContext = context;
        if (clientCommands[0] && clientProjectCommands != null) {
            if (envelope.run().status() == com.cmagent.core.domain.RunStatus.SUCCEEDED) {
                var barrier = clientProjectCommands.awaitRunSettled(principal, runningRun);
                if (!barrier.isDone()) {
                    final AgentRuntimeResult barrierEnvelope = envelope;
                    final ResolvedRunContext barrierContext = resolvedContext;
                    final RunRecord barrierRun = runningRun;
                    barrier.whenComplete((outcome, failure) -> {
                        AgentRuntimeResult settled = barrierEnvelope;
                        if (failure != null || outcome == null || !outcome.settled()) {
                            settled = failedCommandEnvelope(barrierRun, barrierEnvelope,
                                    failure != null ? "设备项目命令完成屏障不可用"
                                            : outcome.message());
                        }
                        AgentRuntimeResult finalSettled = settled;
                        try {
                            // 异步屏障仍须与停止、审批提交共用 Run 短锁，避免终态与取消交叉覆盖。
                            controls.withRun(barrierRun.id(), () -> {
                                try {
                                    return finalizer.apply(() -> finalizeResult(principal,
                                            barrierContext, barrierRun, finalSettled));
                                } finally {
                                    controls.release(barrierRun.id());
                                }
                            });
                        } catch (RuntimeException completionFailure) {
                            diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                                    barrierRun.id().toString(), "CLIENT_PROJECT_COMMAND_BARRIER",
                                    "CLIENT_PROJECT_COMMAND_BARRIER_FAILED",
                                    principal.tenantId().toString(), principal.principalId(),
                                    barrierContext.agent() == null ? "-" : barrierContext.agent().id().toString(),
                                    barrierRun.id().toString(), "-", "-", "RUN"),
                                    completionFailure);
                            try {
                                persistenceService.completeFailure(principal, barrierRun);
                            } catch (RuntimeException closeFailure) {
                                completionFailure.addSuppressed(closeFailure);
                            }
                        }
                    });
                    AgentRunResult running = new AgentRunResult(runningRun.id(),
                            com.cmagent.core.domain.RunStatus.RUNNING, "", List.of(),
                            runningRun.startedAt(), null, "");
                    return new AgentRuntimeResult(running, null);
                }
                var completed = barrier.join();
                if (!completed.settled()) {
                    envelope = failedCommandEnvelope(runningRun, envelope, completed.message());
                }
            } else if (envelope.run().status()
                    != com.cmagent.core.domain.RunStatus.WAITING_APPROVAL) {
                // 非成功终态也必须登记停止；Run 失败或拒绝不会释放仍在运行的远端命令。
                clientProjectCommands.requestRunStop(principal.tenantId(),
                        principal.principalId(), runningRun.id());
            }
        }
        // 停止与终态用同一短锁竞争，会话 finalizer 将消息/审批与 Run 收口放进同一数据库事务。
        final AgentRuntimeResult finalEnvelope = envelope;
        return controls.withRun(runningRun.id(), () -> {
            AgentRuntimeResult result = finalizer.apply(() -> finalizeResult(principal,
                    resolvedContext, runningRun, finalEnvelope));
            // 等待审批必须在同一短锁内释放句柄，否则停止可能把已返回的片段误认作仍可中断执行。
            controls.release(runningRun.id());
            return result;
        });
    }

    private AgentRuntimeResult finalizeResult(PrincipalRef principal, ResolvedRunContext context,
                                             RunRecord runningRun, AgentRuntimeResult runtimeEnvelope) {
        AgentRunResult runtimeResult = runtimeEnvelope.run();
        var execution = controls.find(runningRun.id());
        if (execution != null && execution.cancellation().isRequested()) {
            // 停止可能在Runtime返回ASK后赢得短锁；必须在取消终态/文件收口之前删除仍保留的资料状态。
            if (workspaceContexts != null) workspaceContexts.cleanup(principal, runningRun);
            String partial = redactor.redact(execution.output());
            runtimeResult = new AgentRunResult(runningRun.id(), com.cmagent.core.domain.RunStatus.CANCELLED,
                    partial, runtimeResult.toolCalls(), runningRun.startedAt(), java.time.Instant.now(), "");
            runtimeEnvelope = new AgentRuntimeResult(runtimeResult, partial.isBlank() ? null
                    : new AgentMessageSnapshot(runningRun.id().toString(), context.profile().name(),
                            List.of(MessageContentBlock.text(partial))));
        }
        if (runtimeResult.status() == com.cmagent.core.domain.RunStatus.WAITING_APPROVAL) {
            // 每次 ASK 都先保存当前片段已发生的工具事实；重复等待状态由持久化服务保持，不重复迁移。
            RunRecord waiting = persistenceService.waitForApproval(
                    principal, runningRun, context.authorizedTools(), runtimeResult.toolCalls());
            AgentRunResult waitingResult = new AgentRunResult(
                    waiting.id(), waiting.status(), "", List.of(), waiting.startedAt(), null, "");
            return new AgentRuntimeResult(waitingResult, null, runtimeEnvelope.pendingApproval());
        }
        var completedRun = persistenceService.complete(
                principal, runningRun, runtimeResult, context.authorizedTools()
        );
        return new AgentRuntimeResult(
                responseWithPersistentId(completedRun, runtimeResult),
                redactMessage(runtimeEnvelope.assistantMessage()));
    }

    private static AgentRuntimeResult failedCommandEnvelope(RunRecord runningRun,
            AgentRuntimeResult source, String message) {
        AgentRunResult original = source.run();
        AgentRunResult failed = new AgentRunResult(runningRun.id(),
                com.cmagent.core.domain.RunStatus.FAILED, "", original.toolCalls(),
                runningRun.startedAt(), java.time.Instant.now(), message);
        return new AgentRuntimeResult(failed, null);
    }

    private ResolvedRunContext resolve(PrincipalRef principal, UUID agentId) {
        AgentDefinition agent = agentRepository.findByTenantAndId(principal.tenantId(), agentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent 不存在"));
        if (!agent.enabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agent 已禁用");
        }
        ModelConfig modelConfig = modelConfigRepository
                .findByTenantAndId(principal.tenantId(), agent.modelProviderId())
                .filter(ModelConfig::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "模型配置不可用"));
        // Server 的 Agent 通过配置 ID 绑定模型；旧 modelName 是创建时的副本，不能覆盖更新后的配置。
        // 仅替换本次运行定义，不回写数据库，也不改变嵌入式适配器显式指定模型名称的合同。
        return new ResolvedRunContext(agent.withModelName(modelConfig.modelName()), modelConfig,
                authorizedTools(principal, agent));
    }

    /** 项目工具只取服务端登记的固定 ID；定义和调用权限仍由项目目录与治理网关复核。 */
    private ResolvedRunContext resolveProject(PrincipalRef principal, RunRecord run) {
        if (run.agentId() != null || run.sourceKind() == com.cmagent.core.domain.ChatSourceKind.AGENT
                || run.projectId() == null) {
            throw new IllegalArgumentException("运行缺少可信项目来源");
        }
        var ids = run.sourceKind() == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT
                ? java.util.Arrays.stream(LocalProjectToolCatalog.Kind.values()).map(item -> LocalProjectToolCatalog.id(principal.tenantId(), item)).toList()
                : java.util.Arrays.stream(ClientProjectToolCatalog.Kind.values()).map(item -> ClientProjectToolCatalog.id(principal.tenantId(), item)).toList();
        var tools = ids.stream().map(id -> toolRepository.findByTenantAndId(principal.tenantId(), id))
                .flatMap(java.util.Optional::stream).filter(ToolDefinition::enabled).toList();
        // 项目模型仅在项目及模型行锁保护的快照事务内选择，失败由运行边界负责收口。
        return new ResolvedRunContext(null, null, tools, null);
    }

    /**
     * 在离开运行编排边界前再次脱敏最终消息。
     *
     * <p>适配器本应只产生受治理摘要，但运行服务仍执行纵深防御，确保旧 Runtime 或未来适配器不会将
     * 敏感文本通过会话持久化或 {@code completed} SSE 事件泄露出去；工具调用标识、名称与终态保持原样，
     * 以维持内容块关联关系。</p>
     */
    private AgentMessageSnapshot redactMessage(AgentMessageSnapshot message) {
        if (message == null) {
            return null;
        }
        List<MessageContentBlock> blocks = message.contentBlocks().stream()
                .map(block -> new MessageContentBlock(
                        block.type(), redactMessageBlockText(block), block.toolCallId(),
                        block.toolName(), block.status(), block.durationMillis()))
                .toList();
        return new AgentMessageSnapshot(message.replyId(), message.senderName(), blocks);
    }

    /**
     * 对 Runtime 进度执行纵深脱敏和限长，避免完整工具载荷直接进入浏览器。
     *
     * @param progress 适配器产生的受控进度
     * @return 可发送给 SSE 客户端的进度
     */
    private AgentProgressEvent redactProgress(AgentProgressEvent progress) {
        Objects.requireNonNull(progress, "progress 不能为空");
        return new AgentProgressEvent(
                progress.type(), progress.replyId(), progress.blockId(), progress.toolCallId(),
                progress.toolName(), redactTracePayload(progress.content()), redactTracePayload(progress.input()),
                redactTracePayload(progress.output()), progress.status(), progress.durationMillis());
    }

    /**
     * 对会话执行轨迹中的思考、工具入参和返回值进行脱敏与长度限制。
     *
     * @param block 当前消息内容块
     * @return 可安全持久化和发送到会话页面的文本
     */
    private String redactMessageBlockText(MessageContentBlock block) {
        return switch (block.type()) {
            case THINKING, TOOL_USE, TOOL_RESULT -> redactTracePayload(block.text());
            case TEXT -> redactor.redact(block.text());
        };
    }

    /**
     * 先脱敏再截断可展示载荷，避免截断破坏 Secret、URL 或令牌的识别模式。
     *
     * @param value 待处理的思考、工具入参、返回值或错误文本
     * @return 脱敏且不超过页面展示上限的文本
     */
    private String redactTracePayload(String value) {
        String redacted = redactor.redact(value);
        if (redacted.length() <= EXECUTION_TRACE_PAYLOAD_MAX_CHARACTERS) {
            return redacted;
        }
        return redacted.substring(0, EXECUTION_TRACE_PAYLOAD_MAX_CHARACTERS) + "\n…（内容超过展示上限，已截断）";
    }

    /**
     * @param agent 普通及历史会话的 Agent 定义，原生项目为空
     * @param modelConfig 本轮模型配置，项目快照准备完成前为空
     * @param authorizedTools 按来源预筛选的工具定义
     * @param profile 可信运行参数，项目快照准备完成前为空
     */
    private record ResolvedRunContext(
            AgentDefinition agent,
            ModelConfig modelConfig,
            List<ToolDefinition> authorizedTools,
            com.cmagent.core.domain.RuntimeExecutionProfile profile
    ) {
        private ResolvedRunContext(AgentDefinition agent, ModelConfig modelConfig, List<ToolDefinition> authorizedTools) {
            this(agent, modelConfig, authorizedTools, com.cmagent.core.domain.RuntimeExecutionProfile.fromAgent(agent));
        }
        private ResolvedRunContext {
            authorizedTools = List.copyOf(authorizedTools);
        }
    }

    /**
     * 尽最大努力将异常运行收口为失败状态。
     *
     * @param principal 当前认证主体，提供租户、身份和权限上下文。
     * @param runningRun 已经持久化且状态为 RUNNING 的记录。
     */
    private void bestEffortFailureClosure(PrincipalRef principal, RunRecord runningRun) {
        try {
            persistenceService.completeFailure(principal, runningRun);
        } catch (RuntimeException failureClosureFailure) {
            log.warn("运行失败收口未完成。runId={}, reason={}",
                    runningRun.id(), redactor.redact(failureClosureFailure.getMessage()));
        }
    }

    /**
     * 尽最大努力追加运行失败审计。
     *
     * @param principal 当前认证主体，提供租户、身份和权限上下文。
     * @param runningRun 已经持久化且状态为 RUNNING 的记录。
     */
    private void bestEffortFailureAudit(PrincipalRef principal, RunRecord runningRun) {
        persistenceService.appendFailureAudit(principal, runningRun);
    }

    /**
     * 筛选当前主体获准在本次运行中使用的工具。
     *
     * @param principal 当前认证主体，提供租户、身份和权限上下文。
     * @param agent 当前处理的 Agent 定义。
     */
    private List<ToolDefinition> authorizedTools(PrincipalRef principal, AgentDefinition agent) {
        List<ToolGrant> grants = grantRepository.listByTenantAndAgent(principal.tenantId(), agent.id());
        Map<UUID, ToolDefinition> tools = new LinkedHashMap<>();
        for (ToolGrant grant : grants) {
            if (!grant.granted() || !principal.tenantId().equals(grant.tenantId())) {
                continue;
            }
            toolRepository.findByTenantAndId(principal.tenantId(), grant.toolId())
                    .ifPresent(tool -> {
                        AuthorizationDecision decision = toolAuthorizationPolicy.check(principal, agent.id(), tool, grants);
                        if (decision.allowed()) {
                            tools.putIfAbsent(tool.id(), tool);
                        }
                    });
        }
        return new ArrayList<>(tools.values());
    }

    /**
     * 使用已持久化的运行 ID 重建响应。
     *
     * @param completedRun 已进入终态、等待持久化的运行记录
     * @param result 上一步得到的处理结果。
     */
    private AgentRunResult responseWithPersistentId(com.cmagent.core.domain.RunRecord completedRun, AgentRunResult result) {
        List<ToolCallRecord> toolCalls = result.toolCalls() == null
                ? List.of()
                : result.toolCalls().stream().map(this::redactToolCall).toList();
        return new AgentRunResult(
                completedRun.id(), completedRun.status(), redactor.redact(completedRun.output()), toolCalls,
                completedRun.startedAt(), completedRun.finishedAt(), redactor.redact(completedRun.errorMessage()),
                completedRun.promptTokens(), completedRun.completionTokens(), completedRun.totalTokens()
        );
    }

    /**
     * 脱敏工具调用记录中的输入、输出和错误信息。
     *
     * @param record 当前处理的运行或工具调用记录
     */
    private ToolCallRecord redactToolCall(ToolCallRecord record) {
        return new ToolCallRecord(
                record.toolId(), record.toolCallId(), record.toolName(), redactTracePayload(record.inputSummary()),
                redactTracePayload(record.outputSummary()), record.status(), record.duration(),
                record.authorized(), redactTracePayload(record.errorMessage())
        );
    }

    /**
     * 表示 {@code RuntimeExecutionException} 对应失败场景的受控异常。
     */
    public static final class RuntimeExecutionException extends RuntimeException {
        /**
         * 表示 {@code RuntimeExecutionException} 对应失败场景的受控异常。
         *
         * @param cause 触发当前失败的原始异常。
         */
        public RuntimeExecutionException(Throwable cause) {
            super(CONTROLLED_FAILURE, cause);
        }
    }
}
