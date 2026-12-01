package com.cmagent.core.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * 平台级热生效系统配置的单条持久化覆盖记录。
 *
 * <p>仅用于保存白名单内允许在线调整的非敏感运行策略，绝不承载密钥、密码或宿主文件系统路径。</p>
 *
 * @param settingKey 规范配置键，对应服务端受控白名单中的完整 Spring 属性路径（如 {@code cm-agent.agentscope.model-timeout}）
 * @param valueJson 序列化后的 JSON 配置值，不包含任何凭据或敏感原文
 * @param updatedBy 最后修改该配置项的可信认证主体标识
 * @param updatedAt 最后写入该覆盖记录的服务端 UTC 时间
 */
public record PlatformSettingOverride(
        String settingKey,
        String valueJson,
        String updatedBy,
        Instant updatedAt
) {
    /** 单个配置键允许的最大字符长度，与数据库列宽保持一致。 */
    public static final int MAX_KEY_LENGTH = 160;
    /** 单个配置项序列化 JSON 允许的最大字符长度，避免超大列表挤占数据库或内存。 */
    public static final int MAX_VALUE_JSON_LENGTH = 16_384;

    public PlatformSettingOverride {
        Objects.requireNonNull(settingKey, "settingKey 不能为空");
        Objects.requireNonNull(valueJson, "valueJson 不能为空");
        Objects.requireNonNull(updatedBy, "updatedBy 不能为空");
        Objects.requireNonNull(updatedAt, "updatedAt 不能为空");
        settingKey = settingKey.trim();
        updatedBy = updatedBy.trim();
        if (settingKey.isEmpty() || settingKey.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("配置键不能为空且长度不能超过 " + MAX_KEY_LENGTH);
        }
        if (valueJson.isBlank() || valueJson.length() > MAX_VALUE_JSON_LENGTH) {
            throw new IllegalArgumentException("配置值不能为空且长度不能超过 " + MAX_VALUE_JSON_LENGTH);
        }
        if (updatedBy.isEmpty() || updatedBy.length() > 200) {
            throw new IllegalArgumentException("更新人标识不能为空且长度不能超过 200");
        }
    }
}
