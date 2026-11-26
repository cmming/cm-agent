package com.cmagent.core.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * 项目聊天的模型配置。项目和模型均须由服务端依据可信租户校验，版本用于识别配置变化。
 *
 * @param tenantId 项目所属租户
 * @param ownerId 项目所有者，必须与认证主体逐字匹配
 * @param projectKind 项目来源
 * @param projectId 对应来源中的项目标识
 * @param modelConfigId 同租户模型配置标识
 * @param version 配置版本，从一开始递增
 */
public record ProjectChatConfiguration(UUID tenantId, String ownerId, ProjectKind projectKind,
                                       UUID projectId, UUID modelConfigId, long version) {
    /** 项目来源决定关联哪一类项目，不能由客户端选择绕过资源校验。 */
    public enum ProjectKind {
        /** 服务端本机项目。 */
        LOCAL,
        /** 已配对设备上的项目。 */
        CLIENT
    }

    public ProjectChatConfiguration {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        if (ownerId == null || ownerId.isBlank()) throw new IllegalArgumentException("ownerId 不能为空");
        Objects.requireNonNull(projectKind, "projectKind 不能为空");
        Objects.requireNonNull(projectId, "projectId 不能为空");
        Objects.requireNonNull(modelConfigId, "modelConfigId 不能为空");
        if (version < 1) throw new IllegalArgumentException("version 必须大于零");
    }
}
