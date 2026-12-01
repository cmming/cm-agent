package com.cmagent.core.domain;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 平台系统配置在线覆盖的全局一致快照。
 *
 * <p>采用单调递增的全局乐观锁版本号协调多实例并发修改与跨节点刷新；当无任何在线覆盖时，
 * {@code overrides} 为空映射，系统完全遵循部署基线配置。</p>
 *
 * @param version 全局乐观锁版本号，初始值为 {@code 0}，每次有效提交递增 {@code 1}
 * @param updatedBy 最近一次提交配置变更的可信主体标识；尚无变更时为初始化标识
 * @param updatedAt 最近一次提交配置变更的服务端 UTC 时间
 * @param overrides 当前全部生效的在线配置覆盖映射，键为规范配置键，副本不可变
 */
public record PlatformSettingsState(
        long version,
        String updatedBy,
        Instant updatedAt,
        Map<String, PlatformSettingOverride> overrides
) {
    public PlatformSettingsState {
        if (version < 0) {
            throw new IllegalArgumentException("配置版本号不能为负数");
        }
        Objects.requireNonNull(updatedBy, "updatedBy 不能为空");
        Objects.requireNonNull(updatedAt, "updatedAt 不能为空");
        Objects.requireNonNull(overrides, "overrides 不能为空");
        updatedBy = updatedBy.trim();
        if (updatedBy.isEmpty()) {
            throw new IllegalArgumentException("更新人标识不能为空");
        }
        Map<String, PlatformSettingOverride> copy = new LinkedHashMap<>();
        for (Map.Entry<String, PlatformSettingOverride> entry : overrides.entrySet()) {
            PlatformSettingOverride override = Objects.requireNonNull(entry.getValue(), "覆盖记录不能为空");
            if (!override.settingKey().equals(entry.getKey())) {
                throw new IllegalArgumentException("覆盖映射键与记录键不一致：" + entry.getKey());
            }
            copy.put(entry.getKey(), override);
        }
        overrides = Collections.unmodifiableMap(copy);
    }

    /**
     * 构造尚未产生任何在线覆盖的初始状态。
     *
     * @param initializedAt 初始化基准时间
     * @return 版本号为 {@code 0} 且覆盖映射为空的初始快照
     */
    public static PlatformSettingsState empty(Instant initializedAt) {
        return new PlatformSettingsState(0L, "system:bootstrap", initializedAt, Map.of());
    }
}
