package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.RunKind;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RunToolCall;
import com.cmagent.core.domain.RunToolCallBatch;
import com.cmagent.core.domain.ToolCallRecord;
import com.cmagent.core.domain.ToolDefinition;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ToolCallRepository;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
/** 封装运行记录和工具调用记录的事务性写入，保持启动、完成状态一致。 */
public class RunPersistenceService {
    /** HTTP读取必须带可信主体；旧tenant-only方法仅保留给已完成授权的内部调用。 */
    private WorkspaceImportAccess importAccess;
    @Autowired void configureImportAccess(WorkspaceImportAccess access) { this.importAccess = access; }

    /** @return 经来源owner校验后才读取工具历史的详情 */
    public RunDetail findDetail(PrincipalRef principal, UUID agent, UUID run) {
        if (importAccess != null) importAccess.run(principal, agent, run);
        return findDetail(principal.tenantId(), agent, run);
    }
    /** @return 在仓储分页截断前过滤私有来源，不改变原三态可见范围 */
    public List<RunRecord> list(PrincipalRef principal, UUID agent, RunPageRequest page) {
        return list(principal, agent, page, RunQueryFilter.EMPTY);
    }

    /**
     * 在私有来源可见性过滤与游标截断前应用状态、关键词及时间筛选条件。
     *
     * @param principal 当前可信认证主体
     * @param agent 目标 Agent 标识
     * @param page 复合游标分页参数
     * @param filter 可选运行筛选条件
     * @return 已脱敏且当前主体可见的运行记录页
     */
    public List<RunRecord> list(PrincipalRef principal, UUID agent, RunPageRequest page, RunQueryFilter filter) {
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        if (importAccess == null) {
            return list(principal.tenantId(), agent, page, effective);
        }
        // 无筛选条件时沿用旧签名，保持对既有仓储实现与 Mockito 桩的兼容。
        List<RunRecord> rows = effective.isEmpty()
                ? runRepository.listVisible(principal.tenantId(), agent, principal.principalId(), page)
                : runRepository.listVisible(principal.tenantId(), agent, principal.principalId(), page, effective);
        return rows.stream().map(this::redactRun).toList();
    }
    /** 登记停止和严格审计共用短事务；调用方须持有本实例运行锁且已校验主体归属。 */
    RunRecord requestCancellation(PrincipalRef principal, RunRecord snapshot) {
        java.util.function.Supplier<RunRecord> operation = () -> {
            if (transactionTemplate == null) auditStop(principal, snapshot, "CANCELLING", "本轮停止请求已接受");
            requireClientProjectOwnership(snapshot);
            if (!runRepository.requestCancellation(snapshot)) {
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT, "运行状态已变化，请刷新后核对");
            }
            if (transactionTemplate != null) auditStop(principal, snapshot, "CANCELLING", "本轮停止请求已接受");
            return snapshot.requestCancellation();
        };
        return transactionTemplate == null ? operation.get()
                : requireResult(transactionTemplate.execute(status -> operation.get()));
    }

    /** 停止操作审计只包含可信身份与状态，不复制技术异常或模型输出。 */
    void auditStop(PrincipalRef principal, RunRecord run, String status, String message) {
        auditAppender.append(principal.tenantId(), principal.principalId(), "AGENT_RUN_CANCEL",
                "RUN", run.id().toString(), status, message);
    }
    private static final String CONTROLLED_FAILURE = "Agent 运行失败";
    private static final Logger log = LoggerFactory.getLogger(RunPersistenceService.class);

    private final RunRepository runRepository;
    private final ToolCallRepository toolCallRepository;
    private final AuditAppender auditAppender;
    private final SensitiveDataRedactor redactor;
    private final TransactionTemplate transactionTemplate;
    /** 运行终态与产物发布共用现有短事务，嵌入测试未装配时保持旧行为。 */
    private SkillArtifactService artifacts;
    /** Spring 在服务投入使用前完成装配，避免扩大旧构造器调用方范围。 */
    @Autowired
    void configureArtifacts(SkillArtifactService artifacts) { this.artifacts=artifacts; }
    /** JDBC 设备项目启用时保护 Run 状态写入并收口持久归属。 */
    private ClientProjectRunRecoveryService clientProjectRecovery;
    @Autowired
    void configureClientProjectRecovery(
            org.springframework.beans.factory.ObjectProvider<ClientProjectRunRecoveryService> provider) {
        clientProjectRecovery = provider.getIfAvailable();
    }

    @Autowired
    /**
     * 创建 {@code RunPersistenceService} 实例并保存其运行所需依赖。
     *
     * @param runRepository 负责访问领域数据的仓储。
     * @param toolCallRepository 负责访问相关领域数据的仓储。
     * @param auditAppender 负责追加安全审计事件的组件。
     * @param redactor 负责清理敏感文本的脱敏器。
     * @param transactionTemplate 保证多步写入原子性的事务模板。
     */
    public RunPersistenceService(
            RunRepository runRepository,
            ToolCallRepository toolCallRepository,
            AuditAppender auditAppender,
            SensitiveDataRedactor redactor,
            @Nullable TransactionTemplate transactionTemplate
    ) {
        this.runRepository = Objects.requireNonNull(runRepository, "runRepository 不能为空");
        this.toolCallRepository = Objects.requireNonNull(toolCallRepository, "toolCallRepository 不能为空");
        this.auditAppender = Objects.requireNonNull(auditAppender, "auditAppender 不能为空");
        this.redactor = Objects.requireNonNull(redactor, "redactor 不能为空");
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 创建运行中的初始记录并写入启动审计。
     *
     * @param principal 当前认证主体
     * @param agentId   运行目标 Agent 标识
     * @param input     用户输入
     * @return 状态为运行中的运行记录
     * @throws RuntimeException 持久化或审计失败时抛出
     */
    public RunRecord start(PrincipalRef principal, UUID agentId, String input) {
        return start(principal, agentId, input, UUID.randomUUID(), RunKind.NORMAL);
    }

    /**
     * 使用调用方预生成的 runId 创建运行，供会话消息在同一短事务内建立稳定关联。
     */
    public RunRecord start(PrincipalRef principal, UUID agentId, String input, UUID runId) {
        return start(principal, agentId, input, runId, RunKind.NORMAL);
    }

    /**
     * 使用调用方预生成的标识和运行类型创建运行。
     *
     * <p>正式运行仍通过旧重载默认创建 {@link RunKind#NORMAL}；技能试运行必须显式传入
     * {@link RunKind#TEST}，这样普通运行历史不会意外暴露候选版本的调试记录。</p>
     *
     * @param principal 当前可信认证主体
     * @param agentId 已校验的目标 Agent
     * @param input 需要持久化的输入
     * @param runId 调用方预生成的稳定运行标识
     * @param kind 正式或试运行类型
     * @return 已进入 RUNNING 状态的运行记录
     */
    public RunRecord start(PrincipalRef principal, UUID agentId, String input, UUID runId, RunKind kind) {
        return start(principal,agentId,input,runId,kind,0);
    }

    /**
     * 在项目首发短事务中创建原生项目 Run；调用方必须在同一事务保存项目绑定和用户消息。
     * @param principal 已认证的项目所有者
     * @param conversation 已验证项目来源与所有者的会话
     * @param input 待脱敏输入
     * @param runId 服务端生成的运行标识
     * @return 含固定项目来源的新 Run
     */
    public RunRecord startProject(PrincipalRef principal, com.cmagent.core.domain.Conversation conversation,
            String input, UUID runId) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(conversation, "conversation 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        if (transactionTemplate == null || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("项目运行必须与绑定和消息在同一数据库事务内创建");
        if (!principal.tenantId().equals(conversation.tenantId())
                || !principal.principalId().equals(conversation.createdBy())
                || conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.AGENT
                || conversation.agentId() != null || conversation.projectId() == null)
            throw new IllegalArgumentException("项目会话不属于当前可信主体");
        int protocol = conversation.sourceKind() == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT
                ? com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                : com.cmagent.core.domain.ClientProjectBinding.PROTOCOL;
        var pending = new RunRecord(runId, principal.tenantId(), null, principal.principalId(), RunKind.NORMAL,
                RunStatus.RUNNING, redactor.redact(input), "", "", Instant.now(), null,
                conversation.sourceKind(), conversation.projectId());
        var saved = runRepository.saveWithWorkspaceProtocol(principal.tenantId(), pending, protocol);
        appendAudit(principal, saved, RunStatus.RUNNING, "项目运行已启动");
        return saved;
    }

    /**
     * 在首次Run写入时固定导入协议，避免选择元数据后写或丢失时公开运行输入。
     * @param principal 可信主体
     * @param agentId 已校验Agent
     * @param input 已受控输入
     * @param runId 服务端生成的Run标识
     * @param kind 运行类型
     * @param workspaceProtocol 仅服务端来源选择可决定，0旧来源、3本机导入、4同机项目、5已配对设备项目
     * @return 已持久化运行，见证与首次记录原子写入
     */
    public RunRecord start(PrincipalRef principal,UUID agentId,String input,UUID runId,RunKind kind,int workspaceProtocol) {
        // 协议由已校验的服务端来源选择，必须在首次 INSERT 写入，不能先创建公开 Run 再补项目绑定。
        if(workspaceProtocol!=0 && workspaceProtocol!=3
                && workspaceProtocol!=com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                && workspaceProtocol!=com.cmagent.core.domain.ClientProjectBinding.PROTOCOL)
            throw new IllegalArgumentException("工作区运行协议不合法");
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(agentId, "agentId 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        Objects.requireNonNull(kind, "kind 不能为空");
        RunRecord pending = RunRecord.create(
                runId, principal.tenantId(), agentId, principal.principalId(),
                kind, redactor.redact(input), Instant.now()
        );
        if (transactionTemplate == null) {
            // memory没有跨仓储事务，先审计避免审计失败后遗留半个活动运行。
            appendAudit(principal, pending, RunStatus.RUNNING, "Agent 运行已启动");
            RunRecord saved = workspaceProtocol==0 ? runRepository.save(principal.tenantId(),pending)
                    : runRepository.saveWithWorkspaceProtocol(principal.tenantId(),pending,workspaceProtocol);
            log.info("Agent 运行已启动。runId={}, tenantId={}, agentId={}, principalId={}", saved.id(), saved.tenantId(), saved.agentId(), saved.principalId());
            return saved;
        }
        RunRecord saved = requireResult(transactionTemplate.execute(status -> {
            RunRecord persisted = workspaceProtocol==0 ? runRepository.save(principal.tenantId(),pending)
                    : runRepository.saveWithWorkspaceProtocol(principal.tenantId(),pending,workspaceProtocol);
            appendAudit(principal, persisted, RunStatus.RUNNING, "Agent 运行已启动");
            return persisted;
        }));
        log.info("Agent 运行已启动。runId={}, tenantId={}, agentId={}, principalId={}", saved.id(), saved.tenantId(), saved.agentId(), saved.principalId());
        return saved;
    }

    /**
     * 将 RUNNING Run 转换为 WAITING_APPROVAL 并记录安全审计。
     *
     * <p>该步骤不写完成时间，也不持久化 ASK 前的非最终模型文本。调用方必须随后保存审批请求；
     * 审批持久化失败时应把 Run 收口为失败，避免留下不可恢复的悬挂状态。</p>
     */
    public RunRecord waitForApproval(PrincipalRef principal, RunRecord runningRun) {
        return waitForApproval(principal, runningRun, List.of(), List.of());
    }

    /**
     * 保存本执行片段已发生的工具调用，并将运行保持在等待审批状态。
     *
     * <p>ASK 之前可能已经执行 LOW/MEDIUM 工具；这些事实必须在暂停时保存，不能等恢复后仅保存
     * 新片段而丢失。重复 ASK 只保存新片段，不重复迁移 Run 状态；JDBC 下与等待审计共享短事务。</p>
     *
     * @param principal 当前认证主体
     * @param runningRun 首次执行或上次暂停的运行记录
     * @param authorizedTools 本片段的授权工具快照
     * @param records 本片段已完成的工具调用，不包含历史片段
     * @return 等待审批的运行记录
     */
    public RunRecord waitForApproval(PrincipalRef principal, RunRecord runningRun,
                                     List<ToolDefinition> authorizedTools, List<ToolCallRecord> records) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        List<RunToolCall> toolCalls = mapToolCalls(principal.tenantId(), runningRun.id(), authorizedTools, records, Instant.now());
        if (transactionTemplate == null) {
            appendAudit(principal, runningRun, RunStatus.WAITING_APPROVAL, "Agent 运行等待工具审批");
            RunRecord waiting = runningRun.status() == RunStatus.WAITING_APPROVAL ? runningRun
                    : runRepository.waitForApproval(principal.tenantId(), runningRun.id());
            toolCallRepository.saveAll(principal.tenantId(), new RunToolCallBatch(principal.tenantId(), toolCalls));
            return waiting;
        }
        return requireResult(transactionTemplate.execute(status -> {
            requireClientProjectOwnership(runningRun);
            RunRecord waiting = runningRun.status() == RunStatus.WAITING_APPROVAL ? runningRun
                    : runRepository.waitForApproval(principal.tenantId(), runningRun.id());
            toolCallRepository.saveAll(principal.tenantId(), new RunToolCallBatch(principal.tenantId(), toolCalls));
            appendAudit(principal, waiting, RunStatus.WAITING_APPROVAL, "Agent 运行等待工具审批");
            return waiting;
        }));
    }

    /**
     * 将运行记录更新为成功完成，并保存工具调用批次。
     *
     * @param principal  当前认证主体
     * @param runningRun 已存在的运行中记录
     * @param result     Agent 运行结果
     * @param authorizedTools 已通过授权校验、允许本次运行调用的工具集合
     * @return 完成后的运行记录
     * @throws RuntimeException 持久化或审计失败时抛出
     */
    public RunRecord complete(
            PrincipalRef principal,
            RunRecord runningRun,
            AgentRunResult result,
            List<ToolDefinition> authorizedTools
    ) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        try {
            Objects.requireNonNull(result, "result 不能为空");
            RunStatus status = finalStatus(result.status());
            Instant finishedAt = finishedAt(runningRun, result.finishedAt());
            String output = redactor.redact(result.output());
            String errorMessage = redactor.redact(result.errorMessage());
            if (status == RunStatus.FAILED && errorMessage.isBlank()) {
                errorMessage = CONTROLLED_FAILURE;
            }
            List<RunToolCall> toolCalls = mapToolCalls(
                    principal.tenantId(), runningRun.id(), authorizedTools, result.toolCalls(), finishedAt
            );
            if (transactionTemplate == null) {
                appendAudit(principal, runningRun, status, completionMessage(status));
                RunRecord saved = completeRunRecord(
                        principal.tenantId(), runningRun.id(), status, output, errorMessage, finishedAt, result
                );
                toolCallRepository.saveAll(principal.tenantId(), new RunToolCallBatch(principal.tenantId(), toolCalls));
                if(artifacts!=null)artifacts.finalizeRun(saved);
                log.info("Agent 运行完成。runId={}, tenantId={}, agentId={}, status={}, toolCallCount={}, totalTokens={}",
                        saved.id(), saved.tenantId(), saved.agentId(), status, toolCalls.size(), saved.totalTokens());
                return saved;
            }
            final String persistedError = errorMessage;
            RunRecord completedRow = requireResult(transactionTemplate.execute(transactionStatus -> {
                requireClientProjectOwnership(runningRun);
                RunRecord row = completeRunRecord(
                        principal.tenantId(), runningRun.id(), status, output, persistedError, finishedAt, result
                );
                toolCallRepository.saveAll(principal.tenantId(), new RunToolCallBatch(principal.tenantId(), toolCalls));
                appendAudit(principal, row, status, completionMessage(status));
                if(artifacts!=null)artifacts.finalizeRun(row);
                if (clientProjectRecovery != null) clientProjectRecovery.closeAfterTerminal(row);
                return row;
            }));
            log.info("Agent 运行完成。runId={}, tenantId={}, agentId={}, status={}, toolCallCount={}, totalTokens={}",
                    completedRow.id(), completedRow.tenantId(), completedRow.agentId(), status, toolCalls.size(), completedRow.totalTokens());
            return completedRow;
        } catch (RuntimeException completionFailure) {
            try {
                completeFailure(principal, runningRun);
            } catch (RuntimeException failureClosureFailure) {
                log.warn("运行失败收口未完成。runId={}, reason={}",
                        runningRun.id(), redactor.redact(failureClosureFailure.getMessage()));
            }
            throw completionFailure;
        }
    }

    /**
     * 将运行记录更新为失败，并写入受控错误摘要。
     *
     * @param principal  当前认证主体
     * @param runningRun 失败的运行中记录
     * @return 失败状态的运行记录
     * @throws RuntimeException 持久化失败时抛出
     */
    public RunRecord completeFailure(PrincipalRef principal, RunRecord runningRun) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        Instant finishedAt = finishedAt(runningRun, Instant.now());
        if (transactionTemplate == null) {
            RunRecord failed=runRepository.complete(
                    principal.tenantId(), runningRun.id(), RunStatus.FAILED, "", CONTROLLED_FAILURE, finishedAt
            );
            if(artifacts!=null)artifacts.finalizeRun(failed);
            return failed;
        }
        return requireResult(transactionTemplate.execute(transactionStatus -> {
            requireClientProjectOwnership(runningRun);
            RunRecord failed=runRepository.complete(principal.tenantId(),runningRun.id(),RunStatus.FAILED,"",CONTROLLED_FAILURE,finishedAt);
            if(artifacts!=null)artifacts.finalizeRun(failed);
            if (clientProjectRecovery != null) clientProjectRecovery.closeAfterTerminal(failed);
            return failed;
        }));
    }

    private void requireClientProjectOwnership(RunRecord run) {
        if (clientProjectRecovery != null) clientProjectRecovery.requireCurrentOwnership(run);
    }

    /**
     * 为失败运行补写失败审计，供非事务运行路径使用。
     *
     * @param principal  当前认证主体
     * @param runningRun 失败的运行记录
     * @throws RuntimeException 审计写入失败时抛出
     */
    public void appendFailureAudit(PrincipalRef principal, RunRecord runningRun) {
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(runningRun, "runningRun 不能为空");
        appendAudit(principal, runningRun, RunStatus.FAILED, CONTROLLED_FAILURE);
    }

    /**
     * 查询指定租户和 Agent 下的运行详情及工具调用记录。
     *
     * @param tenantId 租户标识
     * @param agentId  Agent 标识
     * @param runId    运行标识
     * @return 运行记录与工具调用明细
     * @throws ResponseStatusException 运行不存在或不属于当前租户/Agent 时抛出
     */
    public RunDetail findDetail(UUID tenantId, UUID agentId, UUID runId) {
        RunRecord run = runRepository.findByTenantAndAgentAndId(tenantId, agentId, runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run 不存在"));
        return new RunDetail(redactRun(run), toolCallRepository.listByTenantAndRun(tenantId, runId).stream()
                .map(this::redactToolCall)
                .toList());
    }

    /**
     * 按游标分页查询指定租户和 Agent 的运行记录。
     *
     * @param tenantId    租户标识
     * @param agentId     Agent 标识
     * @param pageRequest 分页大小及游标位置
     * @return 当前页运行记录
     * @throws IllegalArgumentException 分页参数不合法时抛出
     */
    public List<RunRecord> list(UUID tenantId, UUID agentId, RunPageRequest pageRequest) {
        return list(tenantId, agentId, pageRequest, RunQueryFilter.EMPTY);
    }

    /**
     * 无 Token 统计时回退到既有 6 参完成接口，兼容只实现或打桩旧签名的仓储及测试；
     * 存在任一 Token 计数字段时写入完整统计。
     */
    private RunRecord completeRunRecord(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt,
            AgentRunResult result
    ) {
        if (result.promptTokens() == null && result.completionTokens() == null && result.totalTokens() == null) {
            return runRepository.complete(tenantId, runId, status, output, errorMessage, finishedAt);
        }
        return runRepository.complete(
                tenantId, runId, status, output, errorMessage, finishedAt,
                result.promptTokens(), result.completionTokens(), result.totalTokens()
        );
    }

    /** 按筛选条件与游标分页查询指定租户和 Agent 的运行记录。 */
    public List<RunRecord> list(UUID tenantId, UUID agentId, RunPageRequest pageRequest, RunQueryFilter filter) {
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        // 无筛选条件时沿用旧签名，保持对既有仓储实现与 Mockito 桩的兼容。
        List<RunRecord> rows = effective.isEmpty()
                ? runRepository.listByTenantAndAgent(tenantId, agentId, pageRequest)
                : runRepository.listByTenantAndAgent(tenantId, agentId, pageRequest, effective);
        return rows.stream()
                .map(this::redactRun)
                .toList();
    }

    /**
     * 脱敏运行记录中的输入、输出和错误信息，并完整保留 Token 统计与归属元数据。
     *
     * @param run 当前处理的运行记录。
     */
    private RunRecord redactRun(RunRecord run) {
        return new RunRecord(
                run.id(), run.tenantId(), run.agentId(), run.principalId(), run.kind(), run.status(),
                redactor.redact(run.input()), redactor.redact(run.output()), redactor.redact(run.errorMessage()),
                run.startedAt(), run.finishedAt(), run.sourceKind(), run.projectId(),
                run.promptTokens(), run.completionTokens(), run.totalTokens()
        );
    }

    /**
     * 脱敏工具调用记录中的输入摘要、输出和错误信息。
     *
     * @param toolCall 运行时返回的单次工具调用结果
     */
    private RunToolCall redactToolCall(RunToolCall toolCall) {
        return new RunToolCall(
                toolCall.id(), toolCall.tenantId(), toolCall.runId(), toolCall.toolId(), toolCall.toolName(),
                redactor.redact(toolCall.inputSummary()), redactor.redact(toolCall.outputSummary()),
                toolCall.status(), toolCall.authorized(), toolCall.durationMillis(),
                redactor.redact(toolCall.errorMessage()), toolCall.createdAt()
        );
    }

    /**
     * 将运行时工具调用结果映射为持久化记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param runId 目标运行记录标识，用于定位关联的执行数据。
     * @param authorizedTools 已通过授权校验、允许本次运行调用的工具集合
     * @param records 等待补全并持久化的工具调用记录集合
     * @param createdAt 工具调用记录的统一创建时间
     */
    private List<RunToolCall> mapToolCalls(
            UUID tenantId,
            UUID runId,
            List<ToolDefinition> authorizedTools,
            List<ToolCallRecord> records,
            Instant createdAt
    ) {
        Map<UUID, ToolDefinition> byId = new HashMap<>();
        Map<String, ToolDefinition> byName = new HashMap<>();
        Set<String> ambiguousNames = new HashSet<>();
        if (authorizedTools != null) {
            for (ToolDefinition tool : authorizedTools) {
                if (tool == null || !tenantId.equals(tool.tenantId()) || tool.id() == null || tool.name() == null) {
                    continue;
                }
                byId.put(tool.id(), tool);
                if (byName.containsKey(tool.name())) {
                    byName.remove(tool.name());
                    ambiguousNames.add(tool.name());
                } else if (!ambiguousNames.contains(tool.name())) {
                    byName.put(tool.name(), tool);
                }
            }
        }
        List<RunToolCall> mapped = new ArrayList<>();
        if (records == null) {
            return mapped;
        }
        for (ToolCallRecord record : records) {
            if (record == null || record.status() == null) {
                continue;
            }
            ToolDefinition tool = resolveTool(record, byId, byName);
            if (tool == null) {
                continue;
            }
            Long durationMillis = record.duration() == null ? null : record.duration().toMillis();
            mapped.add(new RunToolCall(
                    UUID.randomUUID(), tenantId, runId, tool.id(), tool.name(),
                    redactor.redact(record.inputSummary()), redactor.redact(record.outputSummary()),
                    record.status(), record.authorized(), durationMillis,
                    redactor.redact(record.errorMessage()), createdAt
            ));
        }
        return mapped;
    }

    /**
     * 在本次运行授权工具集合中解析目标工具。
     *
     * @param record 当前处理的运行或工具调用记录
     * @param byId 目标 by 标识，用于定位本次处理对象。
     * @param byName 按工具名称建立的授权工具索引
     */
    private ToolDefinition resolveTool(
            ToolCallRecord record,
            Map<UUID, ToolDefinition> byId,
            Map<String, ToolDefinition> byName
    ) {
        if (record.toolId() != null) {
            ToolDefinition byToolId = byId.get(record.toolId());
            if (byToolId == null) {
                return null;
            }
            if (record.toolName() != null && !record.toolName().isBlank()
                    && !record.toolName().equals(byToolId.name())) {
                return null;
            }
            return byToolId;
        }
        if (record.toolName() == null || record.toolName().isBlank()) {
            return null;
        }
        return byName.get(record.toolName());
    }

    /**
     * 根据运行最终状态追加完成审计，并保持资源标识与持久化记录一致。
     *
     * @param principal 当前认证主体，提供租户、身份和权限上下文。
     * @param run 当前处理的运行记录。
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     * @param message 处理结果或审计消息。
     */
    private void appendAudit(PrincipalRef principal, RunRecord run, RunStatus status, String message) {
        auditAppender.append(
                principal.tenantId(), principal.principalId(), "AGENT_RUN", "RUN", run.id().toString(),
                status.name(), redactor.redact(message)
        );
    }

    /**
     * 根据运行时结果确定可持久化的最终状态。
     *
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     */
    private static RunStatus finalStatus(RunStatus status) {
        return status == null || status.isActive() ? RunStatus.FAILED : status;
    }

    /**
     * 确定运行结果应使用的完成时间。
     *
     * @param run 当前处理的运行记录。
     * @param candidate 待与授权记录匹配的工具调用记录
     */
    private static Instant finishedAt(RunRecord run, Instant candidate) {
        if (candidate != null && !candidate.isBefore(run.startedAt())) {
            return candidate;
        }
        Instant now = Instant.now();
        return now.isBefore(run.startedAt()) ? run.startedAt() : now;
    }

    /**
     * 生成运行完成审计事件的安全摘要。
     *
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     */
    private static String completionMessage(RunStatus status) {
        return switch (status) {
            case SUCCEEDED -> "Agent 运行完成";
            case DENIED -> "Agent 运行被拒绝";
            case CANCELLED -> "Agent 运行已由用户停止";
            default -> CONTROLLED_FAILURE;
        };
    }

    /**
     * 校验事务回调必须返回非空结果。
     *
     * @param result 上一步得到的处理结果。
     */
    private static <T> T requireResult(T result) {
        return Objects.requireNonNull(result, "事务未返回结果");
    }

    /**
     * 封装 {@code RunDetail} 在当前流程中使用的不可变数据。
     */
    public record RunDetail(RunRecord run, List<RunToolCall> toolCalls) {
        /**
         * 校验并构造 {@code RunDetail} 实例。
         *
         * @param run 当前运行记录。
         * @param toolCalls 当前运行关联的工具调用记录。
         */
        public RunDetail {
            toolCalls = List.copyOf(toolCalls);
        }
    }
}
