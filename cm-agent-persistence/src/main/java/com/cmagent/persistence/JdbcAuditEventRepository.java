package com.cmagent.persistence;

import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditPageRequest;
import com.cmagent.core.audit.AuditQueryFilter;
import com.cmagent.core.audit.AuditEventRepository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** 使用 JDBC 追加和分页读取不可变审计事件。 */
public class JdbcAuditEventRepository implements AuditEventRepository {

    private final JdbcClient jdbcClient;
    private final TransactionTemplate transactionTemplate;

    /**
     * 创建审计事件仓储。
     *
     * @param jdbcClient 执行参数化 SQL 的 JDBC 客户端
     * @param transactionTemplate 保证批量审计事件原子写入的事务模板
     */
    public JdbcAuditEventRepository(JdbcClient jdbcClient, TransactionTemplate transactionTemplate) {
        this.jdbcClient = Objects.requireNonNull(jdbcClient, "jdbcClient 不能为空");
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate, "transactionTemplate 不能为空");
    }

    @Override
    /**
     * 追加单条审计事件；已存在相同 ID 时不覆盖历史内容。
     *
     * @param event 待追加的审计事件
     */
    public void append(AuditEvent event) {
        jdbcClient.sql("""
                        INSERT INTO audit_events (
                            id,
                            tenant_id,
                            principal_id,
                            event_type,
                            resource_type,
                            resource_id,
                            status,
                            message,
                            created_at
                        ) VALUES (
                            :id,
                            :tenantId,
                            :principalId,
                            :eventType,
                            :resourceType,
                            :resourceId,
                            :status,
                            :message,
                            :createdAt
                        )
                        """)
                .param("id", event.id().toString())
                .param("tenantId", event.tenantId().toString())
                .param("principalId", event.principalId())
                .param("eventType", event.eventType())
                .param("resourceType", event.resourceType())
                .param("resourceId", event.resourceId())
                .param("status", event.status())
                .param("message", event.message())
                .param("createdAt", Timestamp.from(event.createdAt()))
                .update();
    }

    @Override
    /**
     * 在同一事务中按输入顺序追加多条审计事件。
     *
     * @param events 待追加的审计事件列表
     */
    public void appendAll(List<AuditEvent> events) {
        List<AuditEvent> batch = List.copyOf(Objects.requireNonNull(events, "events 不能为空"));
        transactionTemplate.executeWithoutResult(status -> batch.forEach(this::append));
    }

    @Override
    /**
     * 查询租户最新的指定数量审计事件。
     *
     * @param tenantId 租户标识
     * @param limit 最大返回数量
     * @return 按创建时间倒序排列的审计事件
     */
    public List<AuditEvent> listByTenant(UUID tenantId, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit 必须大于 0");
        }
        return query(tenantId, limit, null, AuditQueryFilter.EMPTY);
    }

    @Override
    /**
     * 声明 JDBC 实现支持稳定的复合游标分页。
     *
     * @return 始终返回 {@code true}
     */
    public boolean supportsCursorPagination() {
        return true;
    }

    @Override
    /** 声明 JDBC 实现支持在分页截断前执行多条件参数化筛选。 */
    public boolean supportsFiltering() {
        return true;
    }

    @Override
    /**
     * 使用“创建时间 + ID”复合游标查询租户审计事件。
     *
     * @param tenantId 租户标识
     * @param pageRequest 游标位置和本页容量
     * @return 当前页审计事件
     */
    public List<AuditEvent> listByTenant(UUID tenantId, AuditPageRequest pageRequest) {
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        return query(tenantId, pageRequest.limit(), pageRequest, AuditQueryFilter.EMPTY);
    }

    @Override
    /**
     * 在租户隔离与复合游标基础上按状态、事件类型、主体、关键字及时间范围筛选审计事件。
     *
     * @param tenantId 租户标识
     * @param pageRequest 游标位置和本页容量
     * @param filter 可选筛选条件
     * @return 当前页匹配的审计事件
     */
    public List<AuditEvent> listByTenant(UUID tenantId, AuditPageRequest pageRequest, AuditQueryFilter filter) {
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        return query(tenantId, pageRequest.limit(), pageRequest, filter == null ? AuditQueryFilter.EMPTY : filter);
    }

    /**
     * 根据筛选条件与游标组装参数化 SQL，并始终将 {@code tenant_id} 作为首个强制条件。
     *
     * @param tenantId 租户标识
     * @param limit 最大返回数量
     * @param pageRequest 可选的复合游标请求
     * @param filter 已校验的审计筛选条件
     * @return 查询得到的审计事件
     */
    private List<AuditEvent> query(UUID tenantId, int limit, AuditPageRequest pageRequest, AuditQueryFilter filter) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        StringBuilder sql = new StringBuilder("""
                SELECT
                    id,
                    tenant_id,
                    principal_id,
                    event_type,
                    resource_type,
                    resource_id,
                    status,
                    message,
                    created_at
                FROM audit_events
                WHERE tenant_id = :tenantId
                """);
        if (filter.status() != null) {
            sql.append(" AND UPPER(status) = :status");
        }
        if (filter.eventType() != null) {
            sql.append(" AND UPPER(event_type) = :eventType");
        }
        if (filter.principalId() != null) {
            sql.append(" AND principal_id = :principalId");
        }
        if (filter.from() != null) {
            sql.append(" AND created_at >= :fromTime");
        }
        if (filter.to() != null) {
            sql.append(" AND created_at <= :toTime");
        }
        if (filter.query() != null) {
            sql.append("""
                     AND (LOWER(event_type) LIKE :queryPattern ESCAPE '!'
                          OR LOWER(resource_type) LIKE :queryPattern ESCAPE '!'
                          OR LOWER(resource_id) LIKE :queryPattern ESCAPE '!'
                          OR LOWER(principal_id) LIKE :queryPattern ESCAPE '!'
                          OR LOWER(message) LIKE :queryPattern ESCAPE '!')
                    """);
        }
        if (pageRequest != null && pageRequest.beforeCreatedAt() != null) {
            sql.append(" AND (created_at < :beforeCreatedAt OR (created_at = :beforeCreatedAt AND id < :beforeId))");
        }
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT :limit");

        JdbcClient.StatementSpec statement = jdbcClient.sql(sql.toString())
                .param("tenantId", tenantId.toString())
                .param("limit", limit);
        if (filter.status() != null) {
            statement = statement.param("status", filter.status().toUpperCase(Locale.ROOT));
        }
        if (filter.eventType() != null) {
            statement = statement.param("eventType", filter.eventType().toUpperCase(Locale.ROOT));
        }
        if (filter.principalId() != null) {
            statement = statement.param("principalId", filter.principalId());
        }
        if (filter.from() != null) {
            statement = statement.param("fromTime", Timestamp.from(filter.from()));
        }
        if (filter.to() != null) {
            statement = statement.param("toTime", Timestamp.from(filter.to()));
        }
        if (filter.query() != null) {
            statement = statement.param("queryPattern", JdbcLikePattern.containsIgnoreCase(filter.query()));
        }
        if (pageRequest != null && pageRequest.beforeCreatedAt() != null) {
            statement = statement
                    .param("beforeCreatedAt", Timestamp.from(pageRequest.beforeCreatedAt()))
                    .param("beforeId", pageRequest.beforeId().toString());
        }
        return statement.query((rs, rowNum) -> new AuditEvent(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                rs.getString("principal_id"),
                rs.getString("event_type"),
                rs.getString("resource_type"),
                rs.getString("resource_id"),
                rs.getString("status"),
                rs.getString("message"),
                rs.getTimestamp("created_at").toInstant()
        )).list();
    }
}
