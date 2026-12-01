package com.cmagent.server.store;

import com.cmagent.core.domain.PlatformSettingOverride;
import com.cmagent.core.domain.PlatformSettingsState;
import com.cmagent.core.repository.PlatformSettingRepository;
import com.cmagent.core.repository.PlatformSettingsVersionConflictException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 仅供本地开发与自动化测试使用的内存版平台配置仓储。
 *
 * <p>所有在线修改仅在当前 JVM 进程生命周期内有效，重启后将自动还原为部署 YAML/环境变量基线；
 * 生产环境由 {@code ProfileSafetyValidator} 强制禁用 memory 模式。</p>
 */
public final class InMemoryPlatformSettingRepository implements PlatformSettingRepository {
    private long version = 0L;
    private String updatedBy = "system:bootstrap";
    private Instant updatedAt = Instant.now();
    private final Map<String, PlatformSettingOverride> overrides = new LinkedHashMap<>();

    @Override
    public synchronized PlatformSettingsState loadState() {
        return new PlatformSettingsState(version, updatedBy, updatedAt, overrides);
    }

    @Override
    public synchronized long currentVersion() {
        return version;
    }

    @Override
    public synchronized PlatformSettingsState applyChanges(
            long expectedVersion,
            Map<String, String> upserts,
            Set<String> resetKeys,
            String actor,
            Instant now
    ) {
        Objects.requireNonNull(upserts, "upserts 不能为空");
        Objects.requireNonNull(resetKeys, "resetKeys 不能为空");
        Objects.requireNonNull(actor, "actor 不能为空");
        Objects.requireNonNull(now, "now 不能为空");
        if (version != expectedVersion) {
            throw new PlatformSettingsVersionConflictException(expectedVersion, version);
        }
        for (String key : resetKeys) {
            if (upserts.containsKey(key)) {
                throw new IllegalArgumentException("同一配置键不能同时更新与恢复默认：" + key);
            }
        }
        Map<String, PlatformSettingOverride> next = new LinkedHashMap<>(overrides);
        for (String resetKey : resetKeys) {
            next.remove(resetKey);
        }
        for (Map.Entry<String, String> entry : upserts.entrySet()) {
            PlatformSettingOverride override = new PlatformSettingOverride(
                    entry.getKey(), entry.getValue(), actor, now);
            next.put(override.settingKey(), override);
        }
        overrides.clear();
        overrides.putAll(next);
        version = expectedVersion + 1;
        updatedBy = actor.trim();
        updatedAt = now;
        return loadState();
    }
}
