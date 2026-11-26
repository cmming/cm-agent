package com.cmagent.core.repository;

import java.util.UUID;

/** 查询服务端持久化的项目运行工具授权。 */
public interface ProjectRunAuthorizationRepository {
    /**
     * 核验工具是否属于原生项目运行的冻结工具集合。
     *
     * <p>实现必须同时核验可信租户、原发起主体、有效运行状态、项目来源绑定和活动项目。
     * 缺少绑定、快照或记录时返回 {@code false}，不能从调用参数重建授权。</p>
     *
     * @param tenantId 来自可信运行主体的租户
     * @param ownerId 当前认证主体
     * @param runId 服务端创建的运行标识
     * @param toolId 待调用的固定项目工具标识
     * @return 持久化来源和冻结工具集合均允许时为 {@code true}
     */
    boolean isToolAllowed(UUID tenantId, String ownerId, UUID runId, UUID toolId);
}
