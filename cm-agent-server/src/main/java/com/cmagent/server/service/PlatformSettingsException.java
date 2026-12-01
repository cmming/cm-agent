package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import org.springframework.http.HttpStatus;

import java.util.Objects;

/**
 * 平台系统配置校验、生产门禁或并发冲突产生的受控业务异常。
 *
 * <p>异常消息仅承载面向运维人员的可行动脱敏中文提示，不包含凭据、宿主路径或底层堆栈，
 * 由 {@code ApiExceptionHandler} 结合请求级 {@code errorId} 统一转换为稳定 JSON 错误响应。</p>
 */
public final class PlatformSettingsException extends RuntimeException {
    private final HttpStatus status;
    private final ApiErrorCode errorCode;

    /**
     * 创建受控系统配置异常。
     *
     * @param status HTTP 状态码
     * @param errorCode 稳定业务错误码
     * @param message 已脱敏的可行动中文说明
     */
    public PlatformSettingsException(HttpStatus status, ApiErrorCode errorCode, String message) {
        super(Objects.requireNonNull(message, "message 不能为空"));
        this.status = Objects.requireNonNull(status, "status 不能为空");
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode 不能为空");
    }

    /** @return 对应的 HTTP 状态码 */
    public HttpStatus status() {
        return status;
    }

    /** @return 对应的稳定错误码 */
    public ApiErrorCode errorCode() {
        return errorCode;
    }
}
