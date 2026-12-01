package com.cmagent.persistence;

import com.cmagent.core.domain.PlatformSettingOverride;
import com.cmagent.core.domain.PlatformSettingsState;
import com.cmagent.core.repository.PlatformSettingRepository;
import com.cmagent.core.repository.PlatformSettingsVersionConflictException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 基于 JDBC 的平台级热生效系统配置仓储实现。
 *
 * <p>写路径通过 {@code SELECT ... FROM platform_settings_meta WHERE id = 1 FOR UPDATE}
 * 获取数据库排他行锁串行化多实例并发提交，再校验乐观锁版本后逐条更新覆盖记录，
 * 使用标准 {@code UPDATE + INSERT} 兼容 PostgreSQL 16 与 MySQL 8.4。</p>
 *
 * <p>由于 Spring {@link TransactionTemplate} 默认采用 {@code PROPAGATION_REQUIRED}，
 * 当上层服务在同一事务中组合本仓储写入与严格审计落库时，审计失败可自动回滚配置表修改。</p>
 */
public final class JdbcPlatformSettingRepository implements PlatformSettingRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    /**
     * 创建 JDBC 平台配置仓储。
     *
     * @param jdbc 已完成 V36 迁移的数据源客户端
     * @param transactions 与业务审计共享同一数据源的短事务模板
     */
    public JdbcPlatformSettingRepository(JdbcClient jdbc, TransactionTemplate transactions) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc 不能为空");
        this.transactions = Objects.requireNonNull(transactions, "transactions 不能为空");
    }

    @Override
    public PlatformSettingsState loadState() {
        return transactions.execute(status -> readStateInCurrentConnection());
    }

    @Override
    public long currentVersion() {
        return jdbc.sql("SELECT version FROM platform_settings_meta WHERE id = 1")
                .query(Long.class)
                .single();
    }

    @Override
    public PlatformSettingsState applyChanges(
            long expectedVersion,
            Map<String, String> upserts,
            Set<String> resetKeys,
            String updatedBy,
            Instant now
    ) {
        Objects.requireNonNull(upserts, "upserts 不能为空");
        Objects.requireNonNull(resetKeys, "resetKeys 不能为空");
        Objects.requireNonNull(updatedBy, "updatedBy 不能为空");
        Objects.requireNonNull(now, "now 不能为空");
        String actor = updatedBy.trim();
        if (actor.isEmpty() || actor.length() > 200) {
            throw new IllegalArgumentException("更新人标识不合法");
        }
        for (String key : resetKeys) {
            if (upserts.containsKey(key)) {
                throw new IllegalArgumentException("同一配置键不能同时更新与恢复默认：" + key);
            }
        }
        Timestamp timestamp = Timestamp.from(now);
        return transactions.execute(status -> {
            // 先对全局单行元数据加排他锁再核对版本，避免两个并发实例同时通过版本校验造成覆盖丢失。
            long currentVersion = jdbc.sql("SELECT version FROM platform_settings_meta WHERE id = 1 FOR UPDATE")
                    .query(Long.class)
                    .single();
            if (currentVersion != expectedVersion) {
                throw new PlatformSettingsVersionConflictException(expectedVersion, currentVersion);
            }
            for (String resetKey : resetKeys) {
                jdbc.sql("DELETE FROM platform_setting_overrides WHERE setting_key = :settingKey")
                        .param("settingKey", resetKey)
                        .update();
            }
            for (Map.Entry<String, String> entry : upserts.entrySet()) {
                PlatformSettingOverride validated = new PlatformSettingOverride(
                        entry.getKey(), entry.getValue(), actor, now);
                // 已有全局行锁串行化写操作，采用标准 UPDATE 回退 INSERT 避免依赖方言专属 UPSERT 语法。
                int updated = jdbc.sql("""
                                UPDATE platform_setting_overrides
                                SET value_json = :valueJson, updated_by = :updatedBy, updated_at = :updatedAt
                                WHERE setting_key = :settingKey
                                """)
                        .param("settingKey", validated.settingKey())
                        .param("valueJson", validated.valueJson())
                        .param("updatedBy", validated.updatedBy())
                        .param("updatedAt", timestamp)
                        .update();
                if (updated == 0) {
                    jdbc.sql("""
                                    INSERT INTO platform_setting_overrides
                                        (setting_key, value_json, updated_by, updated_at)
                                    VALUES (:settingKey, :valueJson, :updatedBy, :updatedAt)
                                    """)
                            .param("settingKey", validated.settingKey())
                            .param("valueJson", validated.valueJson())
                            .param("updatedBy", validated.updatedBy())
                            .param("updatedAt", timestamp)
                            .update();
                }
            }
            long nextVersion = currentVersion + 1;
            jdbc.sql("""
                            UPDATE platform_settings_meta
                            SET version = :version, updated_by = :updatedBy, updated_at = :updatedAt
                            WHERE id = 1
                            """)
                    .param("version", nextVersion)
                    .param("updatedBy", actor)
                    .param("updatedAt", timestamp)
                    .update();
            return readStateInCurrentConnection();
        });
    }

    private PlatformSettingsState readStateInCurrentConnection() {
        MetaRow meta = jdbc.sql("SELECT version, updated_by, updated_at FROM platform_settings_meta WHERE id = 1")
                .query((rs, rowNum) -> new MetaRow(
                        rs.getLong("version"),
                        rs.getString("updated_by"),
                        rs.getTimestamp("updated_at").toInstant()))
                .single();
        List<PlatformSettingOverride> rows = jdbc.sql("""
                        SELECT setting_key, value_json, updated_by, updated_at
                        FROM platform_setting_overrides
                        ORDER BY setting_key ASC
                        """)
                .query((rs, rowNum) -> new PlatformSettingOverride(
                        rs.getString("setting_key"),
                        rs.getString("value_json"),
                        rs.getString("updated_by"),
                        rs.getTimestamp("updated_at").toInstant()))
                .list();
        Map<String, PlatformSettingOverride> overrides = new LinkedHashMap<>();
        for (PlatformSettingOverride row : rows) {
            overrides.put(row.settingKey(), row);
        }
        return new PlatformSettingsState(meta.version(), meta.updatedBy(), meta.updatedAt(), overrides);
    }

    private record MetaRow(long version, String updatedBy, Instant updatedAt) {
    }
}
