package com.cmagent.persistence;

import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.repository.ConversationRepository;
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

/**
 * 使用 JDBC 保存和查询租户内 Agent 会话。
 *
 * <p>所有查询都同时限制租户；读取单条会话时额外限制 Agent，避免仅凭会话 UUID 跨 Agent 或跨租户读取。
 * 列表使用 {@code updated_at + id} 复合游标，保证数据库排序与 Core 分页语义一致。</p>
 */
public class JdbcConversationRepository implements ConversationRepository {
    @Override
    public Optional<Conversation> findProjectConversation(UUID tenantId, String ownerId,
            com.cmagent.core.domain.ChatSourceKind sourceKind, UUID projectId, UUID conversationId) {
        String binding = switch (sourceKind) {
            case LOCAL_PROJECT -> "local_project_conversations";
            case CLIENT_PROJECT -> "client_project_conversations";
            case AGENT -> throw new IllegalArgumentException("项目查询不能使用 Agent 来源");
        };
        int protocol = sourceKind == com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT ? 4 : 5;
        // 双重见证与认证主体共同限定私有项目，来源列或绑定损坏均不能回退普通会话。
        String owner = JdbcOwnerPredicate.equal(jdbcClient, "b.owner_id", ":owner");
        String creator = JdbcOwnerPredicate.equal(jdbcClient, "c.created_by", ":owner");
        return jdbcClient.sql("SELECT c.* FROM conversations c JOIN " + binding
                        + " b ON b.tenant_id=c.tenant_id AND b.conversation_id=c.id AND b.project_id=c.project_id"
                        + " WHERE c.tenant_id=:tenant AND c.id=:id AND c.project_id=:project AND c.deleted_at IS NULL"
                        + " AND c.source_kind=:source AND c.workspace_protocol=:protocol AND c.agent_id IS NULL"
                        + " AND b.agent_id IS NULL AND " + owner + " AND " + creator)
                .param("tenant", tenantId.toString()).param("id", conversationId.toString())
                .param("project", projectId.toString()).param("source", sourceKind.name())
                .param("protocol", protocol).param("owner", ownerId)
                .query((row, index) -> new Conversation(UUID.fromString(row.getString("id")),
                        UUID.fromString(row.getString("tenant_id")), null, row.getString("title"),
                        row.getString("created_by"), row.getTimestamp("created_at").toInstant(),
                        row.getTimestamp("updated_at").toInstant(), sourceKind, projectId)).optional();
    }
    /**
     * 已知项目来源不依赖可损坏的头字段；固定别名 c 仅供本仓储使用。
     * 不以绑定中的 owner/Agent 再缩小见证，否则这两个字段损坏也会使私有资料回退旧来源。
     * 实际资源仍先按 tenant/Agent 查询，权限由项目读取闸门完成；派生关联始终保持同一 tenant。
     */
    private static final String LOCAL_PROJECT_SOURCE = "(c.workspace_protocol=4"
            + " OR EXISTS (SELECT 1 FROM local_project_conversations lp WHERE lp.tenant_id=c.tenant_id AND lp.conversation_id=c.id)"
            + " OR EXISTS (SELECT 1 FROM messages lm JOIN runs lr ON lr.tenant_id=lm.tenant_id AND lr.id=lm.run_id"
            + " WHERE lm.tenant_id=c.tenant_id AND lm.conversation_id=c.id AND (lr.workspace_protocol=4"
            + " OR EXISTS (SELECT 1 FROM local_project_runs lpr WHERE lpr.tenant_id=lr.tenant_id AND lpr.run_id=lr.id))))";
    /** 已配对设备项目来源头或绑定任一存在都阻止回退旧列表。 */
    private static final String CLIENT_PROJECT_SOURCE = "(c.workspace_protocol=5"
            + " OR EXISTS (SELECT 1 FROM client_project_conversations cp WHERE cp.tenant_id=c.tenant_id"
            + " AND cp.conversation_id=c.id)"
            + " OR EXISTS (SELECT 1 FROM messages cm JOIN runs cr ON cr.tenant_id=cm.tenant_id AND cr.id=cm.run_id"
            + " WHERE cm.tenant_id=c.tenant_id AND cm.conversation_id=c.id AND (cr.workspace_protocol=5"
            + " OR EXISTS (SELECT 1 FROM client_project_runs cpr WHERE cpr.tenant_id=cr.tenant_id"
            + " AND cpr.run_id=cr.id))))";

    @Override public boolean hasLocalProjectSource(UUID tenantId, UUID agentId, UUID conversationId) {
        return hasProjectSource(tenantId, agentId, conversationId, LOCAL_PROJECT_SOURCE);
    }
    @Override public boolean hasClientProjectSource(UUID tenantId, UUID agentId, UUID conversationId) {
        return hasProjectSource(tenantId, agentId, conversationId, CLIENT_PROJECT_SOURCE);
    }

    /** 仅做内部来源分流；空 Agent 精确匹配空值，不是忽略身份或项目授权。 */
    private boolean hasProjectSource(UUID tenantId, UUID agentId, UUID conversationId, String witness) {
        var query = jdbcClient.sql("SELECT COUNT(*) FROM conversations c WHERE c.tenant_id=:tenant AND c.id=:id AND "
                + (agentId == null ? "c.agent_id IS NULL" : "c.agent_id=:agent") + " AND " + witness)
                .param("tenant", tenantId.toString()).param("id", conversationId.toString());
        if (agentId != null) query = query.param("agent", agentId.toString());
        return query.query(Long.class).single() != 0;
    }
    @Override public boolean supportsWorkspaceProtocol() { return true; }

    /** 直接读取原会话列，不从可能丢失的绑定行推断；缺失和非法协议都不能降为0。 */
    @Override public int workspaceProtocol(UUID tenantId, UUID agentId, UUID conversationId) {
        // 调用方传入的空 Agent 只能匹配原生会话，不能跨到历史 Agent 会话。
        var query = jdbcClient.sql("SELECT workspace_protocol FROM conversations WHERE tenant_id=:tenant AND id=:id AND deleted_at IS NULL AND "
                + (agentId == null ? "agent_id IS NULL" : "agent_id=:agent"))
                .param("tenant", tenantId.toString()).param("id", conversationId.toString());
        if (agentId != null) query = query.param("agent", agentId.toString());
        int protocol = query.query(Integer.class).optional().orElseThrow(() -> new NoSuchElementException("会话不存在"));
        // 项目协议4先由读取闸门明确拒绝；不能把已登记的新来源当未知数据绕回旧来源。
        if (protocol != 0 && protocol != 3
                && protocol != com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                && protocol != com.cmagent.core.domain.ClientProjectBinding.PROTOCOL)
            throw new IllegalStateException("会话来源见证不合法");
        return protocol;
    }

    /** 只更新来源头；空会话、版本及控制锁由宿主验证，不能通过此方法重置历史内容来改绑。 */
    @Override public void updateWorkspaceProtocol(UUID tenantId, UUID agentId, UUID conversationId, int protocol) {
        requireProtocol(protocol);
        int updated = jdbcClient.sql("UPDATE conversations SET workspace_protocol=:protocol WHERE tenant_id=:tenant AND agent_id=:agent AND id=:id AND deleted_at IS NULL")
                .param("protocol", protocol).param("tenant", tenantId.toString()).param("agent", agentId.toString())
                .param("id", conversationId.toString()).update();
        // MySQL连接可按实际变更数返回0；重复写相同见证合法，但不存在不能被当作更新成功。
        if (updated == 0 && workspaceProtocol(tenantId, agentId, conversationId) != protocol)
            throw new NoSuchElementException("会话来源见证未能更新");
    }

    /** owner条件在游标和LIMIT前执行；原三态仍保留原租户权限，不扩大为全部会话私有。
     * 项目及已知派生资源仅由项目专页和项目闸门读取，来源头损坏也不能进入旧列表。 */
    @Override public List<Conversation> listVisible(UUID tenantId, UUID agentId, String principalId, ConversationPageRequest page) {
        return listIndependent(tenantId, Objects.requireNonNull(agentId), principalId, page);
    }

    /** 汇总各 Agent 的独立会话，沿用项目见证和导入 owner 的前置过滤。 */
    @Override public List<Conversation> listStandalone(UUID tenantId, String principalId, ConversationPageRequest page) {
        return listIndependent(tenantId, null, principalId, page);
    }

    /** 在可见独立会话范围内按标题与消息正文检索，始终叠加租户隔离、软删除排除及导入主体隔离。 */
    @Override
    public List<Conversation> searchStandalone(UUID tenantId, String principalId, String query, int limit) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(principalId, "principalId 不能为空");
        if (query == null || query.isBlank() || query.trim().length() > 200) {
            throw new IllegalArgumentException("搜索关键词长度必须为 1 到 200");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit 必须在 1 到 100 之间");
        }
        String owner = JdbcOwnerPredicate.equal(jdbcClient, "b.principal_id", ":principal");
        String creator = JdbcOwnerPredicate.equal(jdbcClient, "c.created_by", ":principal");
        String pattern = JdbcLikePattern.containsIgnoreCase(query.trim());
        return jdbcClient.sql("""
                SELECT c.id,c.tenant_id,c.agent_id,c.title,c.created_by,c.created_at,c.updated_at,c.source_kind,c.project_id FROM conversations c
                WHERE c.tenant_id=:tenant AND c.deleted_at IS NULL AND c.agent_id IS NOT NULL AND c.workspace_protocol NOT IN (4,5)
                """ + " AND (c.workspace_protocol=0 OR " + creator + ") "
                + """
                AND NOT EXISTS (SELECT 1 FROM conversation_workspace_bindings b WHERE b.tenant_id=c.tenant_id
                  AND b.agent_id=c.agent_id AND b.resource_id=c.id AND b.selection_mode='IMPORTED'
                  AND NOT (
                """ + owner + " AND " + creator + "))"
                + " AND NOT EXISTS (SELECT 1 FROM messages m JOIN runs r ON r.tenant_id=m.tenant_id AND r.id=m.run_id"
                + " WHERE m.tenant_id=c.tenant_id AND m.conversation_id=c.id AND r.workspace_protocol=3 AND NOT ("
                + JdbcOwnerPredicate.equal(jdbcClient, "r.principal_id", ":principal") + " AND " + creator + "))"
                + " AND NOT " + LOCAL_PROJECT_SOURCE + " AND NOT " + CLIENT_PROJECT_SOURCE
                + " AND (LOWER(c.title) LIKE :pattern ESCAPE '!'"
                + " OR EXISTS (SELECT 1 FROM messages sm WHERE sm.tenant_id=c.tenant_id AND sm.conversation_id=c.id"
                + " AND LOWER(sm.content_blocks_json) LIKE :pattern ESCAPE '!'))"
                + " ORDER BY c.updated_at DESC,c.id DESC LIMIT :limit")
                .param("tenant", tenantId.toString())
                .param("principal", principalId)
                .param("pattern", pattern)
                .param("limit", limit)
                .query(this::mapConversation)
                .list();
    }

    /** 标记会话软删除时间，保留历史 Run、消息与审批的外键完整性。 */
    @Override
    public boolean softDelete(UUID tenantId, UUID conversationId, Instant deletedAt) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(conversationId, "conversationId 不能为空");
        Objects.requireNonNull(deletedAt, "deletedAt 不能为空");
        return jdbcClient.sql("""
                        UPDATE conversations
                        SET deleted_at = :deletedAt
                        WHERE tenant_id = :tenantId AND id = :conversationId AND deleted_at IS NULL
                        """)
                .param("deletedAt", Timestamp.from(deletedAt))
                .param("tenantId", tenantId.toString())
                .param("conversationId", conversationId.toString())
                .update() == 1;
    }

    private List<Conversation> listIndependent(UUID tenantId, UUID agentId, String principalId, ConversationPageRequest page) {
        String owner = JdbcOwnerPredicate.equal(jdbcClient, "b.principal_id", ":principal");
        String creator = JdbcOwnerPredicate.equal(jdbcClient, "c.created_by", ":principal");
        var query = jdbcClient.sql("""
                SELECT c.id,c.tenant_id,c.agent_id,c.title,c.created_by,c.created_at,c.updated_at,c.source_kind,c.project_id FROM conversations c
                WHERE c.tenant_id=:tenant AND c.deleted_at IS NULL AND c.agent_id IS NOT NULL AND c.workspace_protocol NOT IN (4,5)
                """ + (agentId == null ? "" : " AND c.agent_id=:agent")
                + " AND (c.workspace_protocol=0 OR " + creator + ") "
                + """
                AND NOT EXISTS (SELECT 1 FROM conversation_workspace_bindings b WHERE b.tenant_id=c.tenant_id
                  AND b.agent_id=c.agent_id AND b.resource_id=c.id AND b.selection_mode='IMPORTED'
                  AND NOT (
                """ + owner + " AND " + creator + "))"
                + " AND NOT EXISTS (SELECT 1 FROM messages m JOIN runs r ON r.tenant_id=m.tenant_id AND r.id=m.run_id"
                + " WHERE m.tenant_id=c.tenant_id AND m.conversation_id=c.id AND r.workspace_protocol=3 AND NOT ("
                + JdbcOwnerPredicate.equal(jdbcClient,"r.principal_id",":principal")+" AND "+creator+"))"
                + " AND NOT " + LOCAL_PROJECT_SOURCE + " AND NOT " + CLIENT_PROJECT_SOURCE
                + (page.beforeUpdatedAt() == null ? "" : " AND (c.updated_at<:before OR (c.updated_at=:before AND c.id<:beforeId))")
                + " ORDER BY c.updated_at DESC,c.id DESC LIMIT :limit")
                .param("tenant", tenantId.toString()).param("principal", principalId).param("limit", page.limit());
        if (agentId != null) query = query.param("agent", agentId.toString());
        if (page.beforeUpdatedAt() != null) query = query.param("before", Timestamp.from(page.beforeUpdatedAt())).param("beforeId", page.beforeId().toString());
        return query.query(this::mapConversation).list();
    }
    /** 同一事务内持有数据库行锁，跨实例也不能在首发创建 Run 的同时修改目录。 */
    @Override public Optional<Conversation> lock(UUID tenantId, UUID agentId, UUID conversationId) {
        return jdbcClient.sql("SELECT * FROM conversations WHERE tenant_id=:tenant AND agent_id=:agent AND id=:id AND deleted_at IS NULL FOR UPDATE")
                .param("tenant",tenantId.toString()).param("agent",agentId.toString()).param("id",conversationId.toString())
                .query(this::mapConversation).optional();
    }
    /** 消息与会话同时限制 tenant，避免仅凭 runId 把另一租户关联进当前下载。 */
    @Override
    public Optional<Conversation> findByRun(UUID tenantId,UUID runId) {
        return jdbcClient.sql("""
            SELECT DISTINCT c.id,c.tenant_id,c.agent_id,c.title,c.created_by,c.created_at,c.updated_at,c.source_kind,c.project_id
            FROM conversations c JOIN messages m ON m.conversation_id=c.id AND m.tenant_id=c.tenant_id
            WHERE c.tenant_id=:tenant AND m.run_id=:run
            """).param("tenant",tenantId.toString()).param("run",runId.toString()).query(this::mapConversation).optional();
    }

    /** 只用于定位原始归属，后续由服务层复核资料、项目与主体的可见性。 */
    @Override
    public Optional<Conversation> findByTenantAndId(UUID tenantId, UUID conversationId) {
        return jdbcClient.sql("SELECT * FROM conversations WHERE tenant_id=:tenant AND id=:id AND deleted_at IS NULL")
                .param("tenant", tenantId.toString()).param("id", conversationId.toString())
                .query(this::mapConversation).optional();
    }
    private final JdbcClient jdbcClient;

    /**
     * 创建会话 JDBC 仓储。
     *
     * @param jdbcClient 执行具名参数 SQL 的客户端
     */
    public JdbcConversationRepository(JdbcClient jdbcClient) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient 不能为空");
    }

    @Override
    /**
     * 保存新会话，并在写入前拒绝参数租户与领域对象不一致的调用。
     */
    public Conversation save(UUID tenantId, Conversation conversation) {
        return saveWithWorkspaceProtocol(tenantId, conversation, 0);
    }

    /** 与首次会话INSERT一次提交来源头，绑定行丢失后仍能识别尚未首发的私有会话。 */
    @Override public Conversation saveWithWorkspaceProtocol(UUID tenantId, Conversation conversation, int protocol) {
        requireTenant(tenantId, conversation.tenantId());
        requireProtocol(protocol);
        // 项目来源必须在首条 INSERT 同时写入协议，防止半成品会话被误当成旧来源。
        int expectedProtocol = switch (conversation.sourceKind()) {
            case AGENT -> protocol;
            case LOCAL_PROJECT -> 4;
            case CLIENT_PROJECT -> 5;
        };
        if (protocol != expectedProtocol) throw new IllegalArgumentException("会话来源与协议不匹配");
        jdbcClient.sql("""
                        INSERT INTO conversations (
                            id, tenant_id, agent_id, title, created_by, created_at, updated_at, workspace_protocol, source_kind, project_id
                        ) VALUES (
                            :id, :tenantId, :agentId, :title, :createdBy, :createdAt, :updatedAt, :protocol, :sourceKind, :projectId
                        )
                        """)
                .param("id", conversation.id().toString())
                .param("tenantId", tenantId.toString())
                .param("agentId", conversation.agentId() == null ? null : conversation.agentId().toString())
                .param("sourceKind", conversation.sourceKind().name())
                .param("projectId", conversation.projectId() == null ? null : conversation.projectId().toString())
                .param("title", conversation.title())
                .param("createdBy", conversation.createdBy())
                .param("createdAt", Timestamp.from(conversation.createdAt()))
                .param("updatedAt", Timestamp.from(conversation.updatedAt()))
                .param("protocol", protocol)
                .update();
        return conversation;
    }

    @Override
    /**
     * 以租户、Agent 和会话标识三重条件读取会话，使不存在和越权读取统一表现为空结果。
     */
    public Optional<Conversation> findByTenantAndAgentAndId(
            UUID tenantId, UUID agentId, UUID conversationId) {
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, title, created_by, created_at, updated_at, source_kind, project_id
                        FROM conversations
                        WHERE tenant_id = :tenantId AND agent_id = :agentId AND id = :conversationId AND deleted_at IS NULL
                        """)
                .param("tenantId", tenantId.toString())
                .param("agentId", agentId.toString())
                .param("conversationId", conversationId.toString())
                .query(this::mapConversation)
                .optional();
    }

    @Override
    /**
     * 使用与 API 游标一致的复合排序分页读取会话。
     *
     * <p>当多个会话拥有相同 {@code updated_at} 时，UUID 字符串顺序作为稳定的次级排序，避免翻页重复。</p>
     */
    public List<Conversation> listByTenantAndAgent(
            UUID tenantId, UUID agentId, ConversationPageRequest pageRequest) {
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        if (pageRequest.beforeUpdatedAt() == null) {
            return jdbcClient.sql("""
                            SELECT id, tenant_id, agent_id, title, created_by, created_at, updated_at, source_kind, project_id
                            FROM conversations
                            WHERE tenant_id = :tenantId AND agent_id = :agentId AND deleted_at IS NULL
                            ORDER BY updated_at DESC, id DESC
                            LIMIT :limit
                            """)
                    .param("tenantId", tenantId.toString())
                    .param("agentId", agentId.toString())
                    .param("limit", pageRequest.limit())
                    .query(this::mapConversation)
                    .list();
        }
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, title, created_by, created_at, updated_at, source_kind, project_id
                        FROM conversations
                        WHERE tenant_id = :tenantId AND agent_id = :agentId AND deleted_at IS NULL
                          AND (updated_at < :beforeUpdatedAt
                               OR (updated_at = :beforeUpdatedAt AND id < :beforeId))
                        ORDER BY updated_at DESC, id DESC
                        LIMIT :limit
                        """)
                .param("tenantId", tenantId.toString())
                .param("agentId", agentId.toString())
                .param("beforeUpdatedAt", Timestamp.from(pageRequest.beforeUpdatedAt()))
                .param("beforeId", pageRequest.beforeId().toString())
                .param("limit", pageRequest.limit())
                .query(this::mapConversation)
                .list();
    }

    @Override
    /**
     * 更新标题和最后活动时间，并重新读取持久化结果。
     *
     * <p>更新条件始终包含可信租户和未删除条件；影响行数不是一时拒绝访问，说明会话已不存在、已删除或不属于当前租户。</p>
     */
    public Conversation touch(UUID tenantId, UUID conversationId, String title, Instant updatedAt) {
        int updated = jdbcClient.sql("""
                        UPDATE conversations
                        SET title = :title, updated_at = :updatedAt
                        WHERE tenant_id = :tenantId AND id = :conversationId AND deleted_at IS NULL
                        """)
                .param("title", title)
                .param("updatedAt", Timestamp.from(updatedAt))
                .param("tenantId", tenantId.toString())
                .param("conversationId", conversationId.toString())
                .update();
        if (updated != 1) {
            throw new NoSuchElementException("会话不存在");
        }
        return jdbcClient.sql("""
                        SELECT id, tenant_id, agent_id, title, created_by, created_at, updated_at, source_kind, project_id
                        FROM conversations
                        WHERE tenant_id = :tenantId AND id = :conversationId AND deleted_at IS NULL
                        """)
                .param("tenantId", tenantId.toString())
                .param("conversationId", conversationId.toString())
                .query(this::mapConversation)
                .single();
    }

    private Conversation mapConversation(ResultSet resultSet, int rowNum) throws SQLException {
        return new Conversation(
                UUID.fromString(resultSet.getString("id")),
                UUID.fromString(resultSet.getString("tenant_id")),
                uuidOrNull(resultSet.getString("agent_id")),
                resultSet.getString("title"),
                resultSet.getString("created_by"),
                resultSet.getTimestamp("created_at").toInstant(),
                resultSet.getTimestamp("updated_at").toInstant(),
                com.cmagent.core.domain.ChatSourceKind.valueOf(resultSet.getString("source_kind")),
                uuidOrNull(resultSet.getString("project_id")));
    }

    private static UUID uuidOrNull(String value) { return value == null ? null : UUID.fromString(value); }

    private static void requireTenant(UUID expected, UUID actual) {
        if (!Objects.requireNonNull(expected, "tenantId 不能为空").equals(actual)) {
            throw new IllegalArgumentException("tenantId 与会话不匹配");
        }
    }

    private static void requireProtocol(int protocol) {
        if (protocol != 0 && protocol != 3 && protocol != 4 && protocol != 5) throw new IllegalArgumentException("会话工作区协议不合法");
    }
}
