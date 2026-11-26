package com.cmagent.core.repository;

import com.cmagent.core.domain.ProjectChatConfiguration;
import java.util.Optional;
import java.util.UUID;

/** 项目聊天模型配置的持久化契约。 */
public interface ProjectChatConfigurationRepository {
    /**
     * 按可信租户、所有者和项目来源读取配置。
     *
     * @param tenantId 已认证的租户标识
     * @param ownerId 已认证的主体标识
     * @param kind 已校验的项目来源
     * @param projectId 项目标识
     * @return 匹配配置，未配置或不可见时为空
     */
    Optional<ProjectChatConfiguration> find(UUID tenantId, String ownerId,
                                             ProjectChatConfiguration.ProjectKind kind, UUID projectId);

    /**
     * 检查可信租户内是否存在项目引用指定模型，供删除前保护使用。
     *
     * @param tenantId 已认证租户标识
     * @param modelId 模型配置标识
     * @return 至少一个项目引用时为 true
     */
    boolean isReferencedByModel(UUID tenantId, UUID modelId);

    /**
     * 首次插入版本一的配置。项目存在性、所有者和模型启用状态须由调用方校验。
     *
     * @param configuration 新配置，版本必须为一
     */
    void insert(ProjectChatConfiguration configuration);

    /**
     * 以旧版本条件更新配置，防止并发覆盖。调用方负责在事务中校验项目与模型。
     *
     * @param configuration 新配置，其版本必须为旧版本加一
     * @param expectedVersion 已读取的旧版本
     * @return 更新成功为 true，版本变化或资源不匹配为 false
     */
    boolean update(ProjectChatConfiguration configuration, long expectedVersion);
}
