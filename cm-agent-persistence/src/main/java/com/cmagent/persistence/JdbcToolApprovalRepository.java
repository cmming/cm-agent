package com.cmagent.persistence;

import com.cmagent.core.domain.ToolApprovalDecision;
import com.cmagent.core.domain.ToolApprovalItem;
import com.cmagent.core.domain.ToolApprovalPolicy;
import com.cmagent.core.domain.ToolApprovalRequest;
import com.cmagent.core.domain.ToolApprovalScope;
import com.cmagent.core.domain.ToolApprovalStatus;
import com.cmagent.core.domain.ToolApprovalHistoryPageRequest;
import com.cmagent.core.domain.ToolRiskLevel;
import com.cmagent.core.repository.ToolApprovalRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 使用短事务保存审批请求、明细及条件决定，资源操作均包含 tenant 边界。
 * 仅系统扫描候选发现允许跨租户；返回持久化归属，不能作为客户端越权查询入口。
 */
public final class JdbcToolApprovalRepository implements ToolApprovalRepository {
    @Override
    public boolean cancelPending(ToolApprovalRequest snapshot, String actor, String displayName, Instant now) {
        if (snapshot.status() != ToolApprovalStatus.PENDING || snapshot.conversationId() == null) return false;
        // 请求头和原版本竞争，明细保持未决定；取消不是逐项拒绝，也不能覆盖已经提交的允许。
        return jdbcClient.sql("""
                UPDATE tool_approval_requests SET status = 'CANCELLED', version_no = version_no + 1,
                    decided_by = :actor, decided_by_display_name = :displayName,
                    decided_at = :now, updated_at = :now
                WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND conversation_id = :conversationId
                  AND run_id = :runId AND id = :id AND requested_by = :requestedBy
                  AND status = 'PENDING' AND version_no = :version AND approval_scope = 'CONVERSATION'
                """)
                .param("actor", actor).param("displayName", displayName).param("now", Timestamp.from(now))
                .param("tenantId", snapshot.tenantId().toString()).param("agentId", snapshot.agentId() == null ? null : snapshot.agentId().toString()).param("native", snapshot.agentId() == null ? 1 : 0)
                .param("conversationId", snapshot.conversationId().toString()).param("runId", snapshot.runId().toString())
                .param("id", snapshot.id().toString()).param("requestedBy", snapshot.requestedBy())
                .param("version", snapshot.version()).update() == 1;
    }
    @Override
    public List<ToolApprovalRequest> findExpiredPending(com.cmagent.core.domain.ApprovalExpiryPage page) {
        // 系统边界内跨租户发现，V14 的 status/expires_at/id 索引支持有界游标扫描。
        String cursor = page.afterId() == null ? "" : """
                AND (expires_at > :afterTime OR (expires_at = :afterTime AND id > :afterId))
                """;
        var query = jdbcClient.sql("""
                SELECT * FROM tool_approval_requests
                WHERE status = 'PENDING' AND expires_at <= :cutoff
                """ + cursor + " ORDER BY expires_at, id LIMIT :limit")
                .param("cutoff", Timestamp.from(page.cutoff())).param("limit", page.limit());
        if (page.afterId() != null) {
            query = query.param("afterTime", Timestamp.from(page.afterExpiresAt()))
                    .param("afterId", page.afterId().toString());
        }
        return query.query((rs, row) -> mapRequest(rs, items(UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("id"))))).list();
    }

    @Override
    public boolean expirePending(ToolApprovalRequest snapshot, String actor, Instant cutoff) {
        // 审批行锁与决定竞争，输家没有资格清理运行；发现候选不会锁住整个批次。
        String scopeCondition = snapshot.scope() == com.cmagent.core.domain.ToolApprovalScope.RUN
                ? " AND conversation_id IS NULL" : " AND conversation_id = :conversationId";
        var query = jdbcClient.sql("""
                UPDATE tool_approval_requests
                SET status = 'EXPIRED', version_no = version_no + 1, decided_by = :actor,
                    decided_by_display_name = :actor, decided_at = :cutoff, updated_at = :cutoff
                WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND run_id = :runId AND id = :id
                  AND approval_scope = :scope AND status = 'PENDING' AND version_no = :version
                  AND expires_at = :expiresAt AND expires_at <= :cutoff
                """ + scopeCondition)
                .param("actor", actor).param("cutoff", Timestamp.from(cutoff))
                .param("tenantId", snapshot.tenantId().toString()).param("agentId", snapshot.agentId() == null ? null : snapshot.agentId().toString()).param("native", snapshot.agentId() == null ? 1 : 0)
                .param("runId", snapshot.runId().toString()).param("id", snapshot.id().toString())
                .param("scope", snapshot.scope().name()).param("version", snapshot.version())
                .param("expiresAt", Timestamp.from(snapshot.expiresAt()));
        if (snapshot.conversationId() != null) {
            query = query.param("conversationId", snapshot.conversationId().toString());
        }
        return query.update() == 1;
    }
    private final JdbcClient jdbcClient;
    private final TransactionTemplate transactionTemplate;

    public JdbcToolApprovalRepository(JdbcClient jdbcClient, TransactionTemplate transactionTemplate) {
        this.jdbcClient = java.util.Objects.requireNonNull(jdbcClient, "jdbcClient 不能为空");
        this.transactionTemplate = java.util.Objects.requireNonNull(transactionTemplate, "transactionTemplate 不能为空");
    }

    @Override
    public ToolApprovalRequest save(ToolApprovalRequest request) {
        return java.util.Objects.requireNonNull(transactionTemplate.execute(status -> {
            if (request.agentId() == null && !hasProjectSource(request)) {
                throw new IllegalArgumentException("项目审批来源不匹配");
            }
            jdbcClient.sql("""
                            INSERT INTO tool_approval_requests (
                                id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                                requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                                decided_by, decided_by_display_name, decided_at, created_at, updated_at)
                            VALUES (:id, :tenantId, :agentId, :approvalScope, :conversationId, :runId, :requestedBy,
                                    :requestedByDisplayName, :status, :expiresAt, :version, :checkpointRef,
                                    :decidedBy, :decidedByDisplayName, :decidedAt, :createdAt, :updatedAt)
                            """)
                    .param("id", request.id().toString()).param("tenantId", request.tenantId().toString())
                    .param("agentId", request.agentId() == null ? null : request.agentId().toString())
                    .param("approvalScope", request.scope().name())
                    .param("conversationId", request.conversationId() == null ? null : request.conversationId().toString())
                    .param("runId", request.runId().toString()).param("requestedBy", request.requestedBy())
                    .param("requestedByDisplayName", request.requestedByDisplayName())
                    .param("status", request.status().name()).param("expiresAt", Timestamp.from(request.expiresAt()))
                    .param("version", request.version()).param("checkpointRef", request.checkpointRef())
                    .param("decidedBy", request.decidedBy()).param("decidedByDisplayName", request.decidedByDisplayName())
                    .param("decidedAt", request.decidedAt() == null ? null : Timestamp.from(request.decidedAt()))
                    .param("createdAt", Timestamp.from(request.createdAt())).param("updatedAt", Timestamp.from(request.updatedAt()))
                    .update();
            for (ToolApprovalItem item : request.items()) {
                jdbcClient.sql("""
                                INSERT INTO tool_approval_items (
                                    id, tenant_id, approval_id, tool_call_id, tool_id, tool_name, risk_level,
                                    input_summary, input_hash, approval_policy, policy_version, decision,
                                    created_at, updated_at)
                                VALUES (:id, :tenantId, :approvalId, :toolCallId, :toolId, :toolName, :riskLevel,
                                        :inputSummary, :inputHash, :policy, :policyVersion, :decision,
                                        :createdAt, :updatedAt)
                                """)
                        .param("id", item.id().toString()).param("tenantId", request.tenantId().toString())
                        .param("approvalId", request.id().toString()).param("toolCallId", item.toolCallId())
                        .param("toolId", item.toolId().toString()).param("toolName", item.toolName())
                        .param("riskLevel", item.riskLevel().name()).param("inputSummary", item.inputSummary())
                        .param("inputHash", item.inputHash()).param("policy", item.policy().name())
                        .param("policyVersion", item.policyVersion())
                        .param("decision", item.decision() == null ? null : item.decision().name())
                        .param("createdAt", Timestamp.from(request.createdAt()))
                        .param("updatedAt", Timestamp.from(request.updatedAt())).update();
            }
            return request;
        }), "审批保存结果不能为空");
    }

    /**
     * 空 Agent 不代表放宽审批边界：会话头、运行头及两条项目绑定必须指向同一可信主体。
     * 调用方仍须在同一业务事务内校验项目状态及工具授权。
     */
    private boolean hasProjectSource(ToolApprovalRequest request) {
        String owner = JdbcOwnerPredicate.equal(jdbcClient, "r.principal_id", ":owner")
                + " AND " + JdbcOwnerPredicate.equal(jdbcClient, "c.created_by", ":owner");
        String localOwner = JdbcOwnerPredicate.equal(jdbcClient, "lb.owner_id", ":owner")
                + " AND " + JdbcOwnerPredicate.equal(jdbcClient, "lc.owner_id", ":owner");
        String clientOwner = JdbcOwnerPredicate.equal(jdbcClient, "db.owner_id", ":owner")
                + " AND " + JdbcOwnerPredicate.equal(jdbcClient, "dc.owner_id", ":owner");
        return jdbcClient.sql("SELECT COUNT(*) FROM runs r JOIN conversations c ON c.tenant_id=r.tenant_id"
                + " AND c.id=:conversation AND c.project_id=r.project_id AND c.source_kind=r.source_kind"
                + " WHERE r.tenant_id=:tenant AND r.id=:run AND r.agent_id IS NULL AND c.agent_id IS NULL AND " + owner
                + " AND ((r.source_kind='LOCAL_PROJECT' AND EXISTS (SELECT 1 FROM local_project_runs lb"
                + " JOIN local_project_conversations lc ON lc.tenant_id=lb.tenant_id AND lc.conversation_id=lb.conversation_id"
                + " WHERE lb.tenant_id=r.tenant_id AND lb.run_id=r.id AND lb.conversation_id=c.id"
                + " AND lb.project_id=r.project_id AND lc.project_id=r.project_id AND lb.agent_id IS NULL AND lc.agent_id IS NULL AND " + localOwner + "))"
                + " OR (r.source_kind='CLIENT_PROJECT' AND EXISTS (SELECT 1 FROM client_project_runs db"
                + " JOIN client_project_conversations dc ON dc.tenant_id=db.tenant_id AND dc.conversation_id=db.conversation_id"
                + " WHERE db.tenant_id=r.tenant_id AND db.run_id=r.id AND db.conversation_id=c.id"
                + " AND db.project_id=r.project_id AND dc.project_id=r.project_id AND db.agent_id IS NULL AND dc.agent_id IS NULL AND " + clientOwner + ")))" )
                .param("tenant", request.tenantId().toString()).param("run", request.runId().toString())
                .param("conversation", request.conversationId().toString()).param("owner", request.requestedBy())
                .query(Long.class).single() == 1;
    }

    @Override
    public Optional<ToolApprovalRequest> find(UUID tenantId, UUID agentId, UUID conversationId, UUID approvalId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                               requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                               decided_by, decided_by_display_name, decided_at, created_at, updated_at
                        FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                          AND conversation_id = :conversationId AND id = :approvalId
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("conversationId", conversationId.toString()).param("approvalId", approvalId.toString())
                .query((rs, row) -> mapRequest(rs, items(tenantId, approvalId)))
                .optional();
    }

    @Override
    public List<ToolApprovalRequest> listPending(
            UUID tenantId, UUID agentId, UUID conversationId, Instant now, int limit) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                               requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                               decided_by, decided_by_display_name, decided_at, created_at, updated_at
                        FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND conversation_id = :conversationId
                          AND status = 'PENDING' AND expires_at > :now
                        ORDER BY created_at, id LIMIT :limit
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("conversationId", conversationId.toString()).param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, row) -> {
                    UUID id = UUID.fromString(rs.getString("id"));
                    return mapRequest(rs, items(tenantId, id));
                }).list();
    }

    @Override
    public boolean hasPending(UUID tenantId, UUID agentId, UUID conversationId, Instant now) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND conversation_id = :conversationId
                          AND status = 'PENDING' AND expires_at > :now
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("conversationId", conversationId.toString()).param("now", Timestamp.from(now))
                .query(Integer.class).single() > 0;
    }

    @Override
    public List<ToolApprovalRequest> listHistory(
            UUID tenantId, UUID agentId, UUID conversationId, ToolApprovalHistoryPageRequest page) {
        return history(tenantId, agentId, conversationId, page, false);
    }

    /** 会话与 Run 的权限由服务层逐项核验，来访者不能借选择下一轮 Agent 改变历史集合。 */
    @Override
    public List<ToolApprovalRequest> listHistoryByConversation(UUID tenantId, UUID conversationId,
            ToolApprovalHistoryPageRequest page) {
        return history(tenantId, null, conversationId, page, true);
    }

    private List<ToolApprovalRequest> history(UUID tenantId, UUID agentId, UUID conversationId,
            ToolApprovalHistoryPageRequest page, boolean allAgents) {
        // 先以可信 tenant/conversation 限定范围，再按决定时间与 ID 定位。
        // 不用 OFFSET，避免新决定插入首屏后导致下一页重复；读取历史绝不能顺便改变审批状态。
        String cursorCondition = page.beforeId() == null ? "" : """
                AND (decided_at < :beforeTime OR (decided_at = :beforeTime AND id < :beforeId))
                """;
        var query = jdbcClient.sql("""
                SELECT id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                       requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                       decided_by, decided_by_display_name, decided_at, created_at, updated_at
                FROM tool_approval_requests
                WHERE tenant_id = :tenantId AND approval_scope='CONVERSATION' AND conversation_id = :conversationId
                  AND status <> 'PENDING' AND decided_at IS NOT NULL
                """ + (allAgents ? "" : " AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))")
                + cursorCondition + " ORDER BY decided_at DESC, id DESC LIMIT :limit")
                .param("tenantId", tenantId.toString()).param("conversationId", conversationId.toString()).param("limit", page.limit());
        if (!allAgents) query = query.param("agentId", agentId == null ? null : agentId.toString())
                .param("native", agentId == null ? 1 : 0);
        if (page.beforeId() != null) {
            query = query.param("beforeTime", Timestamp.from(page.beforeDecidedAt()))
                    .param("beforeId", page.beforeId().toString());
        }
        return query.query((rs, row) -> mapRequest(rs, items(tenantId, UUID.fromString(rs.getString("id"))))).list();
    }

    @Override
    public boolean decide(
            UUID tenantId, UUID agentId, UUID conversationId, UUID approvalId, long expectedVersion,
            ToolApprovalStatus status, Map<UUID, ToolApprovalDecision> decisions,
            String decidedBy, String decidedByDisplayName, Instant decidedAt) {
        return Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
            int updated = jdbcClient.sql("""
                            UPDATE tool_approval_requests
                            SET status = :status, version_no = version_no + 1, decided_by = :decidedBy,
                                decided_by_display_name = :displayName, decided_at = :decidedAt, updated_at = :decidedAt
                            WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                              AND conversation_id = :conversationId AND id = :approvalId
                              AND approval_scope = 'CONVERSATION' AND expires_at > :decidedAt
                              AND status = 'PENDING' AND version_no = :expectedVersion
                            """)
                    .param("status", status.name()).param("decidedBy", decidedBy).param("displayName", decidedByDisplayName)
                    .param("decidedAt", Timestamp.from(decidedAt)).param("tenantId", tenantId.toString())
                    .param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0).param("conversationId", conversationId.toString())
                    .param("approvalId", approvalId.toString()).param("expectedVersion", expectedVersion).update();
            if (updated != 1) {
                return false;
            }
            int itemUpdates = 0;
            for (var entry : decisions.entrySet()) {
                itemUpdates += jdbcClient.sql("""
                                UPDATE tool_approval_items SET decision = :decision, updated_at = :decidedAt
                                WHERE tenant_id = :tenantId AND approval_id = :approvalId
                                  AND id = :itemId AND decision IS NULL
                                """)
                        .param("decision", entry.getValue().name()).param("decidedAt", Timestamp.from(decidedAt))
                        .param("tenantId", tenantId.toString()).param("approvalId", approvalId.toString())
                        .param("itemId", entry.getKey().toString()).update();
            }
            if (itemUpdates != decisions.size()) {
                tx.setRollbackOnly();
                return false;
            }
            return true;
        }));
    }

    @Override
    public boolean expire(
            UUID tenantId, UUID agentId, UUID conversationId, UUID approvalId, long expectedVersion,
            String decidedBy, Instant decidedAt) {
        return jdbcClient.sql("""
                        UPDATE tool_approval_requests
                        SET status = 'EXPIRED', version_no = version_no + 1, decided_by = :decidedBy,
                            decided_by_display_name = :decidedBy, decided_at = :decidedAt, updated_at = :decidedAt
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                          AND conversation_id = :conversationId AND id = :approvalId
                          AND status = 'PENDING' AND version_no = :expectedVersion
                        """)
                .param("decidedBy", decidedBy).param("decidedAt", Timestamp.from(decidedAt))
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("conversationId", conversationId.toString()).param("approvalId", approvalId.toString())
                .param("expectedVersion", expectedVersion).update() == 1;
    }

    private List<ToolApprovalItem> items(UUID tenantId, UUID approvalId) {
        return jdbcClient.sql("""
                        SELECT id, approval_id, tool_call_id, tool_id, tool_name, risk_level,
                               input_summary, input_hash, approval_policy, policy_version, decision
                        FROM tool_approval_items
                        WHERE tenant_id = :tenantId AND approval_id = :approvalId ORDER BY created_at, id
                        """)
                .param("tenantId", tenantId.toString()).param("approvalId", approvalId.toString())
                .query(this::mapItem).list();
    }

    @Override
    public Optional<ToolApprovalRequest> findByRun(
            UUID tenantId, UUID agentId, UUID runId, UUID approvalId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                               requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                               decided_by, decided_by_display_name, decided_at, created_at, updated_at
                        FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                          AND run_id = :runId AND id = :approvalId
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("runId", runId.toString()).param("approvalId", approvalId.toString())
                .query((rs, row) -> mapRequest(rs, items(tenantId, approvalId)))
                .optional();
    }

    @Override
    public List<ToolApprovalRequest> listPendingByRun(UUID tenantId, UUID agentId, UUID runId, Instant now, int limit) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, approval_scope, conversation_id, run_id, requested_by,
                               requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                               decided_by, decided_by_display_name, decided_at, created_at, updated_at
                        FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND run_id = :runId
                          AND status = 'PENDING' AND expires_at > :now
                        ORDER BY created_at, id LIMIT :limit
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("runId", runId.toString()).param("now", Timestamp.from(now))
                .param("limit", limit)
                .query((rs, row) -> mapRequest(rs, items(tenantId, UUID.fromString(rs.getString("id")))))
                .list();
    }

    @Override
    public boolean hasPendingByRun(UUID tenantId, UUID agentId, UUID runId, Instant now) {
        return jdbcClient.sql("""
                        SELECT COUNT(*) FROM tool_approval_requests
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL)) AND run_id = :runId
                          AND status = 'PENDING' AND expires_at > :now
                        """)
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("runId", runId.toString()).param("now", Timestamp.from(now))
                .query(Integer.class).single() > 0;
    }

    @Override
    public boolean decideByRun(
            UUID tenantId, UUID agentId, UUID runId, UUID approvalId, long expectedVersion,
            ToolApprovalStatus status, Map<UUID, ToolApprovalDecision> decisions,
            String decidedBy, String decidedByDisplayName, Instant decidedAt) {
        return Boolean.TRUE.equals(transactionTemplate.execute(tx -> {
            int updated = jdbcClient.sql("""
                            UPDATE tool_approval_requests
                            SET status = :status, version_no = version_no + 1, decided_by = :decidedBy,
                                decided_by_display_name = :displayName, decided_at = :decidedAt, updated_at = :decidedAt
                            WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                              AND run_id = :runId AND id = :approvalId
                              AND approval_scope = 'RUN' AND expires_at > :decidedAt
                              AND status = 'PENDING' AND version_no = :expectedVersion
                            """)
                    .param("status", status.name()).param("decidedBy", decidedBy)
                    .param("displayName", decidedByDisplayName)
                    .param("decidedAt", Timestamp.from(decidedAt)).param("tenantId", tenantId.toString())
                    .param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0).param("runId", runId.toString())
                    .param("approvalId", approvalId.toString()).param("expectedVersion", expectedVersion)
                    .update();
            if (updated != 1) {
                return false;
            }
            for (var entry : decisions.entrySet()) {
                int revised = jdbcClient.sql("""
                                UPDATE tool_approval_items SET decision = :decision, updated_at = :decidedAt
                                WHERE tenant_id = :tenantId AND approval_id = :approvalId
                                  AND id = :itemId AND decision IS NULL
                                """)
                        .param("decision", entry.getValue().name())
                        .param("decidedAt", Timestamp.from(decidedAt))
                        .param("tenantId", tenantId.toString())
                        .param("approvalId", approvalId.toString())
                        .param("itemId", entry.getKey().toString()).update();
                if (revised != 1) {
                    tx.setRollbackOnly();
                    return false;
                }
            }
            return true;
        }));
    }

    @Override
    public boolean expireByRun(
            UUID tenantId, UUID agentId, UUID runId, UUID approvalId,
            long expectedVersion, String decidedBy, Instant decidedAt) {
        return jdbcClient.sql("""
                        UPDATE tool_approval_requests
                        SET status = 'EXPIRED', version_no = version_no + 1, decided_by = :decidedBy,
                            decided_by_display_name = :decidedBy, decided_at = :decidedAt, updated_at = :decidedAt
                        WHERE tenant_id = :tenantId AND (agent_id = :agentId OR (:native = 1 AND agent_id IS NULL))
                          AND run_id = :runId AND id = :approvalId
                          AND status = 'PENDING' AND version_no = :expectedVersion
                        """)
                .param("decidedBy", decidedBy).param("decidedAt", Timestamp.from(decidedAt))
                .param("tenantId", tenantId.toString()).param("agentId", agentId == null ? null : agentId.toString()).param("native", agentId == null ? 1 : 0)
                .param("runId", runId.toString()).param("approvalId", approvalId.toString())
                .param("expectedVersion", expectedVersion).update() == 1;
    }

    private ToolApprovalRequest mapRequest(ResultSet rs, List<ToolApprovalItem> items) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        String conversationId = rs.getString("conversation_id");
        return new ToolApprovalRequest(
                UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("tenant_id")),
                (rs.getString("agent_id") == null ? null : UUID.fromString(rs.getString("agent_id"))), ToolApprovalScope.valueOf(rs.getString("approval_scope")),
                conversationId == null ? null : UUID.fromString(conversationId),
                UUID.fromString(rs.getString("run_id")), rs.getString("requested_by"),
                rs.getString("requested_by_display_name"), ToolApprovalStatus.valueOf(rs.getString("status")),
                rs.getTimestamp("expires_at").toInstant(), rs.getLong("version_no"), rs.getString("checkpoint_ref"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getString("decided_by"), rs.getString("decided_by_display_name"),
                decidedAt == null ? null : decidedAt.toInstant(), items);
    }

    private ToolApprovalItem mapItem(ResultSet rs, int row) throws SQLException {
        String decision = rs.getString("decision");
        return new ToolApprovalItem(
                UUID.fromString(rs.getString("id")), UUID.fromString(rs.getString("approval_id")),
                rs.getString("tool_call_id"), UUID.fromString(rs.getString("tool_id")), rs.getString("tool_name"),
                ToolRiskLevel.valueOf(rs.getString("risk_level")), rs.getString("input_summary"),
                rs.getString("input_hash"), ToolApprovalPolicy.valueOf(rs.getString("approval_policy")),
                rs.getLong("policy_version"), decision == null ? null : ToolApprovalDecision.valueOf(decision));
    }
}
