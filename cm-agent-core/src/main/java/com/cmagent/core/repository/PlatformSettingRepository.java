package com.cmagent.core.repository;

import com.cmagent.core.domain.PlatformSettingsState;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * 平台级热生效系统配置覆盖的持久化仓储接口。
 *
 * <p>本仓储仅保存白名单内非敏感运行策略的覆盖值及全局乐观锁版本，不承载租户业务数据或密钥。
 * 所有写入必须校验 {@code expectedVersion} 并在并发竞争下串行化更新，防止后写静默覆盖先写。</p>
 */
public interface PlatformSettingRepository {

    /**
     * 读取当前全局配置版本及全部在线覆盖记录。
     *
     * @return 不可变的平台配置快照，永不返回 {@code null}
     */
    PlatformSettingsState loadState();

    /**
     * 读取当前全局配置版本号，用于多实例部署下的轻量级变更检测。
     *
     * @return 当前单调递增的配置版本号（非负整数）
     */
    long currentVersion();

    /**
     * 在条件乐观锁保护下批量写入覆盖项并清除需恢复部署默认值的键。
     *
     * <p>JDBC 实现必须在短事务中对元数据行加排他锁后再核对版本；当本方法被上层服务包含在
     * 同一外部事务中时，需与严格审计写入共享事务边界，使审计失败可完整回滚配置变更。</p>
     *
     * @param expectedVersion 调用方提交的条件版本号，必须与当前权威版本完全一致
     * @param upserts 待新增或更新的覆盖键值映射（值为规范 JSON 文本）
     * @param resetKeys 待删除覆盖以恢复部署默认值的配置键集合
     * @param updatedBy 当前可信认证主体标识
     * @param now 服务端统一 UTC 变更时间
     * @return 更新成功后的最新全局配置快照（版本号为 {@code expectedVersion + 1}）
     * @throws PlatformSettingsVersionConflictException 当权威版本与 {@code expectedVersion} 不一致时抛出
     */
    PlatformSettingsState applyChanges(
            long expectedVersion,
            Map<String, String> upserts,
            Set<String> resetKeys,
            String updatedBy,
            Instant now
    );
}
