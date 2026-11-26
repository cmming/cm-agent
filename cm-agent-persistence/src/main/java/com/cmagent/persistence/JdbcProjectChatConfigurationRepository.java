package com.cmagent.persistence;

import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.repository.ProjectChatConfigurationRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 使用同租户模型外键与精确所有者条件保存项目聊天配置。 */
public final class JdbcProjectChatConfigurationRepository implements ProjectChatConfigurationRepository {
    private final JdbcClient jdbc;

    /** @param jdbc 与调用方事务共享数据源的 JDBC 客户端 */
    public JdbcProjectChatConfigurationRepository(JdbcClient jdbc) {
        this.jdbc = java.util.Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<ProjectChatConfiguration> find(UUID tenantId, String ownerId,
                                                    ProjectChatConfiguration.ProjectKind kind, UUID projectId) {
        // 所有者来自认证上下文。MySQL 默认排序规则忽略大小写，不能用于私有项目授权。
        String owner = JdbcOwnerPredicate.equal(jdbc, "owner_id", ":owner");
        return jdbc.sql("SELECT * FROM project_chat_configurations WHERE tenant_id=:tenant AND project_kind=:kind"
                        + " AND project_id=:project AND " + owner)
                .param("tenant", tenantId.toString()).param("owner", ownerId)
                .param("kind", kind.name()).param("project", projectId.toString())
                .query((row, index) -> new ProjectChatConfiguration(UUID.fromString(row.getString("tenant_id")),
                        row.getString("owner_id"), ProjectChatConfiguration.ProjectKind.valueOf(row.getString("project_kind")),
                        UUID.fromString(row.getString("project_id")), UUID.fromString(row.getString("model_config_id")),
                        row.getLong("version"))).optional();
    }

    @Override
    public boolean isReferencedByModel(UUID tenantId, UUID modelId) {
        // 模型配置按租户隔离，其他租户的项目不能影响本租户的删除判断。
        return jdbc.sql("SELECT COUNT(*) FROM project_chat_configurations WHERE tenant_id=:tenant AND model_config_id=:model")
                .param("tenant", tenantId.toString()).param("model", modelId.toString())
                .query(Long.class).single() > 0;
    }

    @Override
    public void insert(ProjectChatConfiguration configuration) {
        if (configuration.version() != 1) throw new IllegalArgumentException("新配置版本必须为一");
        jdbc.sql("INSERT INTO project_chat_configurations (tenant_id,owner_id,project_kind,project_id,model_config_id,version)"
                        + " VALUES (:tenant,:owner,:kind,:project,:model,:version)")
                .param("tenant", configuration.tenantId().toString()).param("owner", configuration.ownerId())
                .param("kind", configuration.projectKind().name()).param("project", configuration.projectId().toString())
                .param("model", configuration.modelConfigId().toString()).param("version", configuration.version()).update();
    }

    @Override
    public boolean update(ProjectChatConfiguration configuration, long expectedVersion) {
        if (expectedVersion < 1 || configuration.version() != expectedVersion + 1) {
            throw new IllegalArgumentException("配置版本必须递增一");
        }
        String owner = JdbcOwnerPredicate.equal(jdbc, "owner_id", ":owner");
        return jdbc.sql("UPDATE project_chat_configurations SET model_config_id=:model,version=:version,updated_at=CURRENT_TIMESTAMP"
                        + " WHERE tenant_id=:tenant AND project_kind=:kind AND project_id=:project AND version=:expected AND " + owner)
                .param("tenant", configuration.tenantId().toString()).param("owner", configuration.ownerId())
                .param("kind", configuration.projectKind().name()).param("project", configuration.projectId().toString())
                .param("model", configuration.modelConfigId().toString()).param("version", configuration.version())
                .param("expected", expectedVersion).update() == 1;
    }
}
