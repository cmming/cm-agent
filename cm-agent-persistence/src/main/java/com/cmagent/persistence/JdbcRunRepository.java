package com.cmagent.persistence;

import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunKind;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.RunRepository;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** 使用 JDBC 持久化 Agent 运行的状态、输入、输出和时间信息。 */
public class JdbcRunRepository implements RunRepository {
    @Override
    public Optional<RunRecord> findProjectRun(UUID tenantId, String ownerId,
            com.cmagent.core.domain.ChatSourceKind sourceKind, UUID projectId, UUID runId) {
        String binding = switch (sourceKind) {
            case LOCAL_PROJECT -> "local_project_runs";
            case CLIENT_PROJECT -> "client_project_runs";
            case AGENT -> throw new IllegalArgumentException("项目查询不能使用 Agent 来源");
        };
        int protocol = sourceKind == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT ? 4 : 5;
        // 运行头和绑定必须共同指向认证主体的同一项目，不能只依据客户端提供的项目标识。
        String owner = JdbcOwnerPredicate.equal(jdbcClient, "b.owner_id", ":owner");
        String principal = JdbcOwnerPredicate.equal(jdbcClient, "r.principal_id", ":owner");
        return jdbcClient.sql("SELECT r.* FROM runs r JOIN " + binding
                        + " b ON b.tenant_id=r.tenant_id AND b.run_id=r.id AND b.project_id=r.project_id"
                        + " WHERE r.tenant_id=:tenant AND r.id=:id AND r.project_id=:project"
                        + " AND r.source_kind=:source AND r.workspace_protocol=:protocol AND r.agent_id IS NULL"
                        + " AND b.agent_id IS NULL AND " + owner + " AND " + principal)
                .param("tenant", tenantId.toString()).param("id", runId.toString())
                .param("project", projectId.toString()).param("source", sourceKind.name())
                .param("protocol", protocol).param("owner", ownerId).query((row, index) -> {
                    Timestamp finishedAt = row.getTimestamp("finished_at");
                    return new RunRecord(UUID.fromString(row.getString("id")), UUID.fromString(row.getString("tenant_id")),
                            null, row.getString("principal_id"), RunKind.valueOf(row.getString("run_kind")),
                            RunStatus.valueOf(row.getString("status")), row.getString("input_text"), row.getString("output_text"),
                            row.getString("error_message"), row.getTimestamp("started_at").toInstant(),
                            finishedAt == null ? null : finishedAt.toInstant(), sourceKind, projectId,
                            nullableInt(row, "prompt_tokens"), nullableInt(row, "completion_tokens"),
                            nullableInt(row, "total_tokens"));
                }).optional();
    }
    /** 冷启动不套用普通complete的停止语义；归属和原状态CAS失败时由外层回滚所有UNKNOWN推进及审计。 */
    @Override public boolean failInterrupted(RunRecord snapshot, Instant finishedAt) {
        if (snapshot.kind() != RunKind.NORMAL || snapshot.status() != RunStatus.RUNNING && snapshot.status() != RunStatus.CANCELLING) return false;
        Instant end = finishedAt.isBefore(snapshot.startedAt()) ? snapshot.startedAt() : finishedAt;
        return jdbcClient.sql("UPDATE runs SET status='FAILED',output_text=NULL,error_message=:reason,finished_at=:finished"
                + " WHERE tenant_id=:tenant AND id=:run AND (agent_id=:agent OR (:native=1 AND agent_id IS NULL AND source_kind=:source AND project_id=:project)) AND "
                + JdbcOwnerPredicate.equal(jdbcClient, "principal_id", ":owner")
                + " AND run_kind='NORMAL' AND workspace_protocol=4 AND status=:status AND started_at=:started")
                .param("reason", RunRepository.INTERRUPTED_FAILURE_MESSAGE).param("finished", Timestamp.from(end))
                .param("tenant", snapshot.tenantId().toString()).param("run", snapshot.id().toString()).param("agent", snapshot.agentId() == null ? null : snapshot.agentId().toString())
                .param("native", snapshot.agentId() == null ? 1 : 0).param("source", snapshot.sourceKind().name())
                .param("project", snapshot.projectId() == null ? null : snapshot.projectId().toString())
                .param("owner", snapshot.principalId()).param("status", snapshot.status().name()).param("started", Timestamp.from(snapshot.startedAt())).update() == 1;
    }
    /** 设备确认恢复代次后才收口协议 5 Run；未知外部副作用继续由任务/命令记录隔离。 */
    @Override public boolean failClientProjectRecovered(RunRecord snapshot, Instant finishedAt) {
        if (snapshot.kind() != RunKind.NORMAL || !snapshot.status().isActive()) return false;
        Instant end = finishedAt.isBefore(snapshot.startedAt()) ? snapshot.startedAt() : finishedAt;
        return jdbcClient.sql("UPDATE runs SET status='FAILED',error_message=:reason,finished_at=:finished"
                + " WHERE tenant_id=:tenant AND id=:run AND (agent_id=:agent OR (:native=1 AND agent_id IS NULL AND source_kind=:source AND project_id=:project)) AND "
                + JdbcOwnerPredicate.equal(jdbcClient, "principal_id", ":owner")
                + " AND run_kind='NORMAL' AND workspace_protocol=5 AND status=:status AND started_at=:started")
                .param("reason", RunRepository.CLIENT_PROJECT_RECOVERY_FAILURE_MESSAGE)
                .param("finished", Timestamp.from(end))
                .param("tenant", snapshot.tenantId().toString()).param("run", snapshot.id().toString())
                .param("agent", snapshot.agentId() == null ? null : snapshot.agentId().toString())
                .param("native", snapshot.agentId() == null ? 1 : 0).param("source", snapshot.sourceKind().name())
                .param("project", snapshot.projectId() == null ? null : snapshot.projectId().toString()).param("owner", snapshot.principalId())
                .param("status", snapshot.status().name()).param("started", Timestamp.from(snapshot.startedAt()))
                .update() == 1;
    }
    /**
     * 固定别名 r 的项目安全见证，独立于可损坏的来源头；所有派生关联保持 tenant 一致。
     * 已有本机绑定即使 owner/Agent 字段不一致也不能退回旧列表；实际可见性由上层项目闸门核验。
     */
    private static final String LOCAL_PROJECT_SOURCE = "(r.workspace_protocol=4"
            + " OR EXISTS (SELECT 1 FROM local_project_runs lp WHERE lp.tenant_id=r.tenant_id AND lp.run_id=r.id)"
            + " OR EXISTS (SELECT 1 FROM messages lm JOIN conversations lc ON lc.tenant_id=lm.tenant_id AND lc.id=lm.conversation_id"
            + " WHERE lm.tenant_id=r.tenant_id AND lm.run_id=r.id AND (lc.workspace_protocol=4"
            + " OR EXISTS (SELECT 1 FROM local_project_conversations lpc WHERE lpc.tenant_id=lc.tenant_id AND lpc.conversation_id=lc.id)"
            + " OR EXISTS (SELECT 1 FROM messages pm JOIN runs pr ON pr.tenant_id=pm.tenant_id AND pr.id=pm.run_id"
            + " WHERE pm.tenant_id=lc.tenant_id AND pm.conversation_id=lc.id AND (pr.workspace_protocol=4"
            + " OR EXISTS (SELECT 1 FROM local_project_runs lpr WHERE lpr.tenant_id=pr.tenant_id AND lpr.run_id=pr.id))))))";
    /** 已配对设备项目Run或派生会话任一存在都阻止普通运行列表旁路。 */
    private static final String CLIENT_PROJECT_SOURCE = "(r.workspace_protocol=5"
            + " OR EXISTS (SELECT 1 FROM client_project_runs cp WHERE cp.tenant_id=r.tenant_id AND cp.run_id=r.id)"
            + " OR EXISTS (SELECT 1 FROM messages cm JOIN conversations cc ON cc.tenant_id=cm.tenant_id AND cc.id=cm.conversation_id"
            + " WHERE cm.tenant_id=r.tenant_id AND cm.run_id=r.id AND (cc.workspace_protocol=5"
            + " OR EXISTS (SELECT 1 FROM client_project_conversations cpc WHERE cpc.tenant_id=cc.tenant_id"
            + " AND cpc.conversation_id=cc.id))))";

    @Override public boolean hasLocalProjectSource(UUID tenantId, UUID agentId, UUID runId) {
        return hasProjectSource(tenantId, agentId, runId, LOCAL_PROJECT_SOURCE);
    }
    @Override public boolean hasClientProjectSource(UUID tenantId, UUID agentId, UUID runId) {
        return hasProjectSource(tenantId, agentId, runId, CLIENT_PROJECT_SOURCE);
    }

    /** 仅按可信运行进行来源分流；空 Agent 必须精确匹配，不能扩成整个租户。 */
    private boolean hasProjectSource(UUID tenantId, UUID agentId, UUID runId, String witness) {
        var query = jdbcClient.sql("SELECT COUNT(*) FROM runs r WHERE r.tenant_id=:tenant AND r.id=:id AND "
                + (agentId == null ? "r.agent_id IS NULL" : "r.agent_id=:agent") + " AND " + witness)
                .param("tenant", tenantId.toString()).param("id", runId.toString());
        if (agentId != null) query = query.param("agent", agentId.toString());
        return query.query(Long.class).single() != 0;
    }
    @Override public boolean supportsWorkspaceProtocol(){return true;}
    /** 固定Run来源和关联会话任一使用导入，都在排序/LIMIT前复核原主体，防止经独立Run列表旁路。
     * 项目及已知派生资源仅由项目读取闸门提供，不能因头字段降级而落入旧列表。 */
    @Override public List<RunRecord> listVisible(UUID tenantId, UUID agentId, String principalId, RunPageRequest page) {
        return listVisible(tenantId, agentId, principalId, page, RunQueryFilter.EMPTY);
    }

    @Override public List<RunRecord> listVisible(UUID tenantId, UUID agentId, String principalId,
            RunPageRequest page, RunQueryFilter filter) {
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        String runOwner = JdbcOwnerPredicate.equal(jdbcClient, "r.principal_id", ":principal");
        String fixedOwner = JdbcOwnerPredicate.equal(jdbcClient, "s.principal_id", ":principal");
        String bindingOwner = JdbcOwnerPredicate.equal(jdbcClient, "b.principal_id", ":principal");
        String creator = JdbcOwnerPredicate.equal(jdbcClient, "c.created_by", ":principal");
        StringBuilder sql = new StringBuilder("""
                SELECT r.* FROM runs r WHERE r.tenant_id=:tenant AND r.agent_id=:agent AND r.run_kind='NORMAL' AND r.workspace_protocol NOT IN (4,5)
                AND (r.workspace_protocol=0 OR (
                """ + runOwner + "))" + """
                AND NOT EXISTS (SELECT 1 FROM run_workspace_selections s WHERE s.tenant_id=r.tenant_id AND s.agent_id=r.agent_id
                  AND s.resource_id=r.id AND s.selection_mode='IMPORTED' AND NOT (
                """ + fixedOwner + " AND " + runOwner + "))"
                + " AND NOT EXISTS (SELECT 1 FROM messages m JOIN conversations c ON c.tenant_id=m.tenant_id AND c.id=m.conversation_id"
                + " JOIN conversation_workspace_bindings b ON b.tenant_id=c.tenant_id AND b.agent_id=c.agent_id AND b.resource_id=c.id"
                + " WHERE m.tenant_id=r.tenant_id AND m.run_id=r.id AND b.selection_mode='IMPORTED' AND NOT ("
                + bindingOwner + " AND " + creator + " AND " + runOwner + "))"
                + " AND NOT EXISTS (SELECT 1 FROM messages hm JOIN conversations hc ON hc.tenant_id=hm.tenant_id AND hc.id=hm.conversation_id"
                + " WHERE hm.tenant_id=r.tenant_id AND hm.run_id=r.id AND hc.workspace_protocol=3 AND NOT ("
                + JdbcOwnerPredicate.equal(jdbcClient, "hc.created_by", ":principal") + " AND " + runOwner + "))"
                + " AND NOT EXISTS (SELECT 1 FROM messages cm JOIN conversations cc ON cc.tenant_id=cm.tenant_id AND cc.id=cm.conversation_id"
                + " JOIN messages pm ON pm.tenant_id=cc.tenant_id AND pm.conversation_id=cc.id"
                + " JOIN runs pr ON pr.tenant_id=pm.tenant_id AND pr.id=pm.run_id"
                + " WHERE cm.tenant_id=r.tenant_id AND cm.run_id=r.id AND pr.workspace_protocol=3 AND NOT ("
                + JdbcOwnerPredicate.equal(jdbcClient, "pr.principal_id", ":principal") + " AND "
                + JdbcOwnerPredicate.equal(jdbcClient, "cc.created_by", ":principal") + " AND " + runOwner + "))"
                + " AND NOT " + LOCAL_PROJECT_SOURCE + " AND NOT " + CLIENT_PROJECT_SOURCE);
        appendRunFilterSql(sql, "r.", effective);
        if (page.beforeStartedAt() != null) {
            sql.append(" AND (r.started_at<:before OR (r.started_at=:before AND r.id<:beforeId))");
        }
        sql.append(" ORDER BY r.started_at DESC,r.id DESC LIMIT :limit");
        var query = jdbcClient.sql(sql.toString())
                .param("tenant", tenantId.toString())
                .param("agent", agentId.toString())
                .param("principal", principalId)
                .param("limit", page.limit());
        query = bindRunFilterParams(query, effective);
        if (page.beforeStartedAt() != null) {
            query = query.param("before", Timestamp.from(page.beforeStartedAt())).param("beforeId", page.beforeId().toString());
        }
        return query.query(this::mapRun).list();
    }
    @Override
    public boolean resumeWaitingApproval(RunRecord snapshot) {
        if (snapshot.status() != RunStatus.WAITING_APPROVAL) return false;
        // 审批决定和状态恢复共享上层短事务，归属条件不能由客户端提交的主体替代。
        return jdbcClient.sql("""
                UPDATE runs SET status = 'RUNNING'
                WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native=1 AND agent_id IS NULL AND source_kind=:source AND project_id=:project)) AND id = :runId
                  AND principal_id = :principalId AND status = 'WAITING_APPROVAL'
                """).param("tenantId", snapshot.tenantId().toString()).param("agentId", snapshot.agentId() == null ? null : snapshot.agentId().toString())
                .param("native", snapshot.agentId() == null ? 1 : 0).param("source", snapshot.sourceKind().name())
                .param("project", snapshot.projectId() == null ? null : snapshot.projectId().toString())
                .param("runId", snapshot.id().toString()).param("principalId", snapshot.principalId()).update() == 1;
    }
    @Override
    public boolean requestCancellation(RunRecord snapshot) {
        if (snapshot.status() != RunStatus.RUNNING && snapshot.status() != RunStatus.WAITING_APPROVAL) return false;
        // 使用仓储快照完整归属和原状态竞争，完成先提交时不能覆盖其结果。
        return jdbcClient.sql("""
                UPDATE runs SET status = 'CANCELLING'
                WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native=1 AND agent_id IS NULL AND source_kind=:source AND project_id=:project)) AND id = :runId
                  AND principal_id = :principalId AND status = :status
                """)
                .param("tenantId", snapshot.tenantId().toString()).param("agentId", snapshot.agentId() == null ? null : snapshot.agentId().toString())
                .param("native", snapshot.agentId() == null ? 1 : 0).param("source", snapshot.sourceKind().name())
                .param("project", snapshot.projectId() == null ? null : snapshot.projectId().toString())
                .param("runId", snapshot.id().toString()).param("principalId", snapshot.principalId())
                .param("status", snapshot.status().name()).update() == 1;
    }
    @Override
    public boolean expireWaitingApproval(RunRecord snapshot, Instant finishedAt) {
        // 必须只命中等待态，避免读写期间恢复为 RUNNING 后仍被扫描终结。
        return jdbcClient.sql("""
                UPDATE runs SET status = 'DENIED', output_text = NULL,
                    error_message = '工具审批已过期', finished_at = :finishedAt
                WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native=1 AND agent_id IS NULL AND source_kind=:source AND project_id=:project)) AND id = :runId
                  AND principal_id = :principalId AND status = 'WAITING_APPROVAL'
                """).param("finishedAt", Timestamp.from(finishedAt))
                .param("tenantId", snapshot.tenantId().toString()).param("agentId", snapshot.agentId() == null ? null : snapshot.agentId().toString())
                .param("native", snapshot.agentId() == null ? 1 : 0).param("source", snapshot.sourceKind().name())
                .param("project", snapshot.projectId() == null ? null : snapshot.projectId().toString())
                .param("runId", snapshot.id().toString()).param("principalId", snapshot.principalId()).update() == 1;
    }
    private final JdbcClient jdbcClient;

    /**
     * 创建运行仓储。
     *
     * @param jdbcClient 执行参数化 SQL 的 JDBC 客户端
     */
    public JdbcRunRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    /**
     * 保存新建运行，并在写入前验证参数租户与领域对象一致。
     *
     * @param tenantId 当前租户标识
     * @param run 待保存的运行记录
     * @return 已保存的运行记录
     */
    public RunRecord save(UUID tenantId, RunRecord run) {
        return saveWithWorkspaceProtocol(tenantId, run, 0);
    }
    /** 首次INSERT包含不可变见证，避免先暴露运行输入再补选择元数据的跨实例窗口。 */
    @Override public RunRecord saveWithWorkspaceProtocol(UUID tenantId, RunRecord run, int protocol) {
        if (protocol != 0 && protocol != 3 && protocol != 4 && protocol != 5) throw new IllegalArgumentException("工作区运行协议不合法");
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(run, "run 不能为空");
        if (!tenantId.equals(run.tenantId())) {
            throw new IllegalArgumentException("tenantId 与 run.tenantId 不匹配");
        }

        // 新来源的头与协议一次写入，避免未绑定时泄露为普通 Agent 运行。
        int expectedProtocol = switch (run.sourceKind()) {
            case AGENT -> protocol;
            case LOCAL_PROJECT -> 4;
            case CLIENT_PROJECT -> 5;
        };
        if (protocol != expectedProtocol) throw new IllegalArgumentException("运行来源与协议不匹配");
        jdbcClient.sql("""
                        INSERT INTO runs (
                            id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                            error_message, started_at, finished_at, workspace_protocol, source_kind, project_id,
                            prompt_tokens, completion_tokens, total_tokens
                        ) VALUES (
                            :id, :tenantId, :agentId, :principalId, :runKind, :status, :input, :output,
                            :errorMessage, :startedAt, :finishedAt, :workspaceProtocol, :sourceKind, :projectId,
                            :promptTokens, :completionTokens, :totalTokens
                        )
                        """)
                .param("id", run.id().toString())
                .param("tenantId", tenantId.toString())
                .param("agentId", run.agentId() == null ? null : run.agentId().toString())
                .param("sourceKind", run.sourceKind().name())
                .param("projectId", run.projectId() == null ? null : run.projectId().toString())
                .param("principalId", run.principalId())
                .param("runKind", run.kind().name())
                .param("status", run.status().name())
                .param("input", run.input())
                .param("output", nullIfBlank(run.output()))
                .param("errorMessage", nullIfBlank(run.errorMessage()))
                .param("startedAt", Timestamp.from(run.startedAt()))
                .param("finishedAt", run.finishedAt() == null ? null : Timestamp.from(run.finishedAt()))
                .param("workspaceProtocol", protocol)
                .param("promptTokens", run.promptTokens())
                .param("completionTokens", run.completionTokens())
                .param("totalTokens", run.totalTokens())
                .update();
        if (protocol == 5 && run.kind() == RunKind.NORMAL && run.status() == RunStatus.RUNNING) {
            // 只有同一事务中刚插入的运行才能建立首代归属；历史失联 Run 不能补造执行许可。
            ClientProjectRunCreationWitness.inserted(run);
        }
        return run;
    }
    /** 来源见证独立于选择/检查点；丢失Run不能伪装成旧记录。 */
    @Override public int workspaceProtocol(UUID tenant, UUID agent, UUID run) {
        // 空 Agent 是项目运行身份的一部分，不能读取同租户的历史 Agent 运行。
        var query = jdbcClient.sql("SELECT workspace_protocol FROM runs WHERE tenant_id=:tenant AND id=:run AND "
                + (agent == null ? "agent_id IS NULL" : "agent_id=:agent"))
                .param("tenant", tenant.toString()).param("run", run.toString());
        if (agent != null) query = query.param("agent", agent.toString());
        return query.query(Integer.class).optional().orElseThrow(() -> new NoSuchElementException("运行不存在"));
    }

    /** 选择行丢失也不能公开已派生的标题或回答，依据长期Run见证与原创建者判定。 */
    @Override public boolean visibleConversationFromWorkspace(com.cmagent.core.domain.Conversation conversation,String principal) {
        if (new JdbcConversationRepository(jdbcClient).hasLocalProjectSource(conversation.tenantId(), conversation.agentId(), conversation.id())) return false;
        if (new JdbcConversationRepository(jdbcClient).hasClientProjectSource(conversation.tenantId(), conversation.agentId(), conversation.id())) return false;
        String owner=JdbcOwnerPredicate.equal(jdbcClient,"r.principal_id",":principal");
        if(!conversation.createdBy().equals(principal)) owner="1=0";
        return jdbcClient.sql("SELECT COUNT(*) FROM messages m JOIN runs r ON r.tenant_id=m.tenant_id AND r.id=m.run_id"
                +" WHERE m.tenant_id=:tenant AND m.conversation_id=:conversation AND (r.workspace_protocol=4 OR (r.workspace_protocol=3 AND NOT ("+owner+")))")
                .param("tenant",conversation.tenantId().toString()).param("conversation",conversation.id().toString())
                .param("principal",principal).query(Long.class).single()==0;
    }

    @Override
    public RunRecord waitForApproval(UUID tenantId, UUID runId) {
        RunRecord existing = findByTenantAndId(tenantId, runId)
                .orElseThrow(() -> new NoSuchElementException("Run 不存在"));
        RunRecord waiting = existing.waitForApproval();
        int updated = jdbcClient.sql("""
                        UPDATE runs SET status = 'WAITING_APPROVAL'
                        WHERE tenant_id = :tenantId AND id = :runId AND status = 'RUNNING'
                        """)
                .param("tenantId", tenantId.toString()).param("runId", runId.toString()).update();
        if (updated != 1) {
            throw new NoSuchElementException("Run 不存在或状态已变化");
        }
        return waiting;
    }

    @Override
    /**
     * 按读取到的活动状态进行条件终态更新；停止中的运行不能被迟到成功覆盖。
     *
     * @param tenantId 当前租户标识
     * @param runId 待完成的运行标识
     * @param status 最终运行状态
     * @param output 模型输出，可为空白
     * @param errorMessage 失败说明，可为空白
     * @param finishedAt 完成时间
     * @return 更新后的运行记录
     */
    public RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt
    ) {
        return complete(tenantId, runId, status, output, errorMessage, finishedAt, null, null, null);
    }

    @Override
    /**
     * 按读取到的活动状态进行条件终态更新并写入可选 Token 用量；停止中的运行不能被迟到成功覆盖。
     */
    public RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt,
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens
    ) {
        RunRecord existing = findByTenantAndId(tenantId, runId)
                .orElseThrow(() -> new NoSuchElementException("Run 不存在"));
        // MySQL 8.4 的现有 TIMESTAMP(0) 列会把亚秒开始时间舍入到下一秒；快速运行的完成时间
        // 可能早于回读的开始时间。以持久化开始时间作为下界，保持领域不变量和双库一致语义。
        Instant persistedFinishedAt = finishedAt.isBefore(existing.startedAt()) ? existing.startedAt() : finishedAt;
        RunRecord completed = existing.complete(
                status, output, errorMessage, persistedFinishedAt, promptTokens, completionTokens, totalTokens);

        int updated = jdbcClient.sql("""
                        UPDATE runs
                        SET status = :status,
                            output_text = :output,
                            error_message = :errorMessage,
                            finished_at = :finishedAt,
                            prompt_tokens = :promptTokens,
                            completion_tokens = :completionTokens,
                            total_tokens = :totalTokens
                        WHERE tenant_id = :tenantId AND id = :runId
                          AND status = :expectedStatus
                        """)
                .param("status", completed.status().name())
                .param("output", nullIfBlank(completed.output()))
                .param("errorMessage", nullIfBlank(completed.errorMessage()))
                .param("finishedAt", Timestamp.from(completed.finishedAt()))
                .param("promptTokens", completed.promptTokens())
                .param("completionTokens", completed.completionTokens())
                .param("totalTokens", completed.totalTokens())
                .param("tenantId", tenantId.toString())
                .param("runId", runId.toString())
                .param("expectedStatus", existing.status().name())
                .update();
        if (updated != 1) {
            throw new NoSuchElementException("Run 不存在");
        }
        return completed;
    }

    @Override
    /**
     * 在租户和 Agent 双重边界内查询单条运行。
     *
     * @param tenantId 租户标识
     * @param agentId Agent 标识
     * @param runId 运行标识
     * @return 匹配的运行记录
     */
    public Optional<RunRecord> findByTenantAndAgentAndId(UUID tenantId, UUID agentId, UUID runId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                               error_message, started_at, finished_at, source_kind, project_id,
                               prompt_tokens, completion_tokens, total_tokens
                        FROM runs
                        WHERE tenant_id = :tenantId AND agent_id = :agentId AND id = :runId
                        """)
                .param("tenantId", tenantId.toString())
                .param("agentId", agentId.toString())
                .param("runId", runId.toString())
                .query(this::mapRun)
                .optional();
    }

    @Override
    /**
     * 使用“开始时间 + ID”复合游标倒序查询 Agent 的运行历史。
     *
     * @param tenantId 租户标识
     * @param agentId Agent 标识
     * @param pageRequest 游标位置和本页容量
     * @return 当前页运行记录
     */
    public List<RunRecord> listByTenantAndAgent(UUID tenantId, UUID agentId, RunPageRequest pageRequest) {
        return listByTenantAndAgent(tenantId, agentId, pageRequest, RunQueryFilter.EMPTY);
    }

    @Override
    /**
     * 在租户和 Agent 边界内叠加状态、关键词及时间条件并按复合游标倒序分页查询。
     */
    public List<RunRecord> listByTenantAndAgent(
            UUID tenantId, UUID agentId, RunPageRequest pageRequest, RunQueryFilter filter) {
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                       error_message, started_at, finished_at, source_kind, project_id,
                       prompt_tokens, completion_tokens, total_tokens
                FROM runs
                WHERE tenant_id = :tenantId AND agent_id = :agentId
                  AND run_kind = 'NORMAL'
                """);
        appendRunFilterSql(sql, "", effective);
        if (pageRequest.beforeStartedAt() != null) {
            sql.append(" AND (started_at < :beforeStartedAt OR (started_at = :beforeStartedAt AND id < :beforeId))");
        }
        sql.append(" ORDER BY started_at DESC, id DESC LIMIT :limit");
        var statement = jdbcClient.sql(sql.toString())
                .param("tenantId", tenantId.toString())
                .param("agentId", agentId.toString())
                .param("limit", pageRequest.limit());
        statement = bindRunFilterParams(statement, effective);
        if (pageRequest.beforeStartedAt() != null) {
            statement = statement
                    .param("beforeStartedAt", Timestamp.from(pageRequest.beforeStartedAt()))
                    .param("beforeId", pageRequest.beforeId().toString());
        }
        return statement.query(this::mapRun).list();
    }

    /**
     * 在租户边界内查询运行，供完成状态前读取当前记录。
     *
     * @param tenantId 租户标识
     * @param runId 运行标识
     * @return 匹配的运行记录
     */
    @Override
    public List<RunRecord> listByTenantAndAgentAndKind(
            UUID tenantId, UUID agentId, RunKind kind, RunPageRequest pageRequest) {
        Objects.requireNonNull(kind, "kind 不能为空");
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        if (pageRequest.beforeStartedAt() == null) {
            return jdbcClient.sql("""
                            SELECT id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                                   error_message, started_at, finished_at, source_kind, project_id,
                                   prompt_tokens, completion_tokens, total_tokens
                            FROM runs
                            WHERE tenant_id = :tenantId AND agent_id = :agentId AND run_kind = :runKind
                            ORDER BY started_at DESC, id DESC
                            LIMIT :limit
                            """)
                    .param("tenantId", tenantId.toString())
                    .param("agentId", agentId.toString())
                    .param("runKind", kind.name())
                    .param("limit", pageRequest.limit())
                    .query(this::mapRun)
                    .list();
        }
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                               error_message, started_at, finished_at, source_kind, project_id,
                               prompt_tokens, completion_tokens, total_tokens
                        FROM runs
                        WHERE tenant_id = :tenantId
                          AND agent_id = :agentId
                          AND run_kind = :runKind
                          AND (started_at < :beforeStartedAt
                               OR (started_at = :beforeStartedAt AND id < :beforeId))
                        ORDER BY started_at DESC, id DESC
                        LIMIT :limit
                        """)
                .param("tenantId", tenantId.toString())
                .param("agentId", agentId.toString())
                .param("runKind", kind.name())
                .param("beforeStartedAt", Timestamp.from(pageRequest.beforeStartedAt()))
                .param("beforeId", pageRequest.beforeId().toString())
                .param("limit", pageRequest.limit())
                .query(this::mapRun)
                .list();
    }

    /** 复用状态写回的租户查询；公开调用仍须使用已核验的会话关联。 */
    @Override
    public Optional<RunRecord> findByTenantAndId(UUID tenantId, UUID runId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, principal_id, run_kind, status, input_text, output_text,
                               error_message, started_at, finished_at, source_kind, project_id,
                               prompt_tokens, completion_tokens, total_tokens
                        FROM runs
                        WHERE tenant_id = :tenantId AND id = :runId
                        """)
                .param("tenantId", tenantId.toString())
                .param("runId", runId.toString())
                .query(this::mapRun)
                .optional();
    }

    /** 仅由本轮首发事务首次设置，防止审批恢复时把另一侧的文件或命令能力加入原运行。 */
    @Override
    public void fixConversationExecutionScope(UUID tenantId, UUID runId,
            com.cmagent.core.domain.ConversationExecutionScope scope) {
        int updated = jdbcClient.sql("""
                UPDATE runs SET conversation_execution_scope=:scope
                WHERE tenant_id=:tenant AND id=:id AND run_kind='NORMAL' AND agent_id IS NOT NULL
                  AND status='RUNNING' AND conversation_execution_scope IS NULL
                """).param("scope", scope.name()).param("tenant", tenantId.toString())
                .param("id", runId.toString()).update();
        if (updated != 1) throw new IllegalStateException("无法固定本轮执行范围");
    }

    /** 用原 Run 的租户读取固定范围；过期设备授权不能把该字段降级为空。 */
    @Override
    public Optional<com.cmagent.core.domain.ConversationExecutionScope> conversationExecutionScope(UUID tenantId, UUID runId) {
        return jdbcClient.sql("""
                SELECT conversation_execution_scope FROM runs WHERE tenant_id=:tenant AND id=:id
                    AND conversation_execution_scope IS NOT NULL
                """).param("tenant", tenantId.toString()).param("id", runId.toString()).query(String.class)
                .optional().map(com.cmagent.core.domain.ConversationExecutionScope::valueOf);
    }

    /**
     * 将当前结果集行转换为运行领域对象，并处理可空完成时间。
     *
     * @param resultSet 已定位到当前行的查询结果
     * @param rowNum 当前行序号，仅满足 JDBC 行映射器签名
     * @return 运行领域对象
     * @throws SQLException 读取列值失败时抛出
     */
    private RunRecord mapRun(ResultSet resultSet, int rowNum) throws SQLException {
        Timestamp finishedAt = resultSet.getTimestamp("finished_at");
        return new RunRecord(
                UUID.fromString(resultSet.getString("id")),
                UUID.fromString(resultSet.getString("tenant_id")),
                uuidOrNull(resultSet.getString("agent_id")),
                resultSet.getString("principal_id"),
                RunKind.valueOf(resultSet.getString("run_kind")),
                RunStatus.valueOf(resultSet.getString("status")),
                resultSet.getString("input_text"),
                resultSet.getString("output_text"),
                resultSet.getString("error_message"),
                resultSet.getTimestamp("started_at").toInstant(),
                finishedAt == null ? null : finishedAt.toInstant(),
                com.cmagent.core.domain.ChatSourceKind.valueOf(resultSet.getString("source_kind")),
                uuidOrNull(resultSet.getString("project_id")),
                nullableInt(resultSet, "prompt_tokens"),
                nullableInt(resultSet, "completion_tokens"),
                nullableInt(resultSet, "total_tokens")
        );
    }

    private static void appendRunFilterSql(StringBuilder sql, String prefix, RunQueryFilter filter) {
        if (filter.status() != null) {
            sql.append(" AND ").append(prefix).append("status = :filterStatus");
        }
        if (filter.from() != null) {
            sql.append(" AND ").append(prefix).append("started_at >= :filterFrom");
        }
        if (filter.to() != null) {
            sql.append(" AND ").append(prefix).append("started_at <= :filterTo");
        }
        if (filter.query() != null) {
            sql.append(" AND (LOWER(").append(prefix).append("id) LIKE :filterQuery ESCAPE '!'")
                    .append(" OR LOWER(").append(prefix).append("principal_id) LIKE :filterQuery ESCAPE '!'")
                    .append(" OR LOWER(COALESCE(").append(prefix).append("input_text, '')) LIKE :filterQuery ESCAPE '!'")
                    .append(" OR LOWER(COALESCE(").append(prefix).append("error_message, '')) LIKE :filterQuery ESCAPE '!')");
        }
    }

    private static JdbcClient.StatementSpec bindRunFilterParams(JdbcClient.StatementSpec statement, RunQueryFilter filter) {
        if (filter.status() != null) {
            statement = statement.param("filterStatus", filter.status().name());
        }
        if (filter.from() != null) {
            statement = statement.param("filterFrom", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            statement = statement.param("filterTo", Timestamp.from(filter.to()));
        }
        if (filter.query() != null) {
            statement = statement.param("filterQuery", JdbcLikePattern.containsIgnoreCase(filter.query()));
        }
        return statement;
    }

    private static Integer nullableInt(ResultSet resultSet, String column) throws SQLException {
        int value = resultSet.getInt(column);
        return resultSet.wasNull() ? null : value;
    }

    /**
     * 将空白输出或错误信息规范化为数据库 {@code NULL}。
     *
     * @param value 待规范化文本
     * @return 空白时返回 {@code null}，否则返回原值
     */
    private static UUID uuidOrNull(String value) { return value == null ? null : UUID.fromString(value); }

    private static String nullIfBlank(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
