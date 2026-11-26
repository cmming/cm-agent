package com.cmagent.server.store;

import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.repository.ProjectChatConfigurationRepository;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** 本地和测试模式的项目聊天配置；重启后丢失，生产恢复使用 JDBC 仓储。 */
public final class InMemoryProjectChatConfigurationRepository implements ProjectChatConfigurationRepository {
    private final ConcurrentHashMap<Key, ProjectChatConfiguration> configurations = new ConcurrentHashMap<>();

    @Override
    public Optional<ProjectChatConfiguration> find(UUID tenantId, String ownerId,
            ProjectChatConfiguration.ProjectKind kind, UUID projectId) {
        // 私有项目的主体必须精确匹配；不能仅凭客户端传入的项目编号判断可见性。
        return Optional.ofNullable(configurations.get(new Key(tenantId, kind, projectId)))
                .filter(value -> value.ownerId().equals(ownerId));
    }

    @Override
    public void insert(ProjectChatConfiguration configuration) {
        if (configuration.version() != 1) throw new IllegalArgumentException("新配置版本必须为一");
        if (configurations.putIfAbsent(key(configuration), configuration) != null)
            throw new IllegalStateException("项目聊天配置已存在");
    }

    @Override
    public boolean update(ProjectChatConfiguration configuration, long expectedVersion) {
        if (expectedVersion < 1 || configuration.version() != expectedVersion + 1)
            throw new IllegalArgumentException("配置版本必须递增一");
        var updated = new AtomicBoolean();
        configurations.computeIfPresent(key(configuration), (key, current) -> {
            if (!current.ownerId().equals(configuration.ownerId()) || current.version() != expectedVersion)
                return current;
            updated.set(true);
            return configuration;
        });
        return updated.get();
    }

    @Override
    public boolean isReferencedByModel(UUID tenantId, UUID modelConfigId) {
        return configurations.values().stream().anyMatch(value -> value.tenantId().equals(tenantId)
                && value.modelConfigId().equals(modelConfigId));
    }

    private static Key key(ProjectChatConfiguration value) {
        return new Key(value.tenantId(), value.projectKind(), value.projectId());
    }

    /** @param tenantId 可信租户 @param kind 已校验项目来源 @param projectId 项目标识 */
    private record Key(UUID tenantId, ProjectChatConfiguration.ProjectKind kind, UUID projectId) { }
}
