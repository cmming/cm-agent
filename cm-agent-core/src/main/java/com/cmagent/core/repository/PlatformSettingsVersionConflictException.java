package com.cmagent.core.repository;

/**
 * 平台系统配置写入时发生乐观锁版本冲突所抛出的领域异常。
 *
 * <p>上层服务与控制器将其映射为 HTTP {@code 409 Conflict} 与稳定错误码
 * {@code SYSTEM_SETTINGS_CONFLICT}，提示调用方刷新最新配置版本后重新提交。</p>
 */
public class PlatformSettingsVersionConflictException extends RuntimeException {
    private final long expectedVersion;
    private final long actualVersion;

    /**
     * 创建版本冲突异常。
     *
     * @param expectedVersion 调用方提交的条件版本号
     * @param actualVersion 服务端当前权威版本号
     */
    public PlatformSettingsVersionConflictException(long expectedVersion, long actualVersion) {
        super("系统配置版本已变化，请刷新页面核对最新配置后再保存");
        this.expectedVersion = expectedVersion;
        this.actualVersion = actualVersion;
    }

    /** @return 调用方预期的版本号 */
    public long expectedVersion() {
        return expectedVersion;
    }

    /** @return 服务端当前实际版本号 */
    public long actualVersion() {
        return actualVersion;
    }
}
