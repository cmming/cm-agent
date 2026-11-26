package com.cmagent.core.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 描述 Agent 运行的终态、输出、工具调用记录、时间范围与可选 Token 用量。
 *
 * @param runId 运行标识
 * @param status 运行终态
 * @param output 模型或工具的最终输出，已在适配器内脱敏
 * @param toolCalls 本次运行产生的工具调用摘要列表，不可变
 * @param startedAt 运行开始时间
 * @param finishedAt 运行完成时间
 * @param errorMessage 已脱敏的错误说明；成功时为空字符串
 * @param promptTokens 本轮模型累计输入 Token 数，供应商未返回时为空
 * @param completionTokens 本轮模型累计输出 Token 数，供应商未返回时为空
 * @param totalTokens 本轮模型累计总 Token 数，供应商未返回时为空
 */
public record AgentRunResult(
        UUID runId,
        RunStatus status,
        String output,
        List<ToolCallRecord> toolCalls,
        Instant startedAt,
        Instant finishedAt,
        String errorMessage,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens
) {

    /**
     * 校验并规范化 Agent 运行结果、工具调用列表、时间范围与可选 Token 用量。
     *
     * <p>运行结果属于 Runtime 输出边界：{@code output}、{@code errorMessage} 和工具摘要
     * 必须已在适配器内脱敏；工具调用列表防御性复制，防止保存后被调用方修改。</p>
     *
     * @param runId 目标运行标识
     * @param status 目标运行状态
     * @param output 模型或工具输出
     * @param toolCalls 本次运行产生的工具调用记录
     * @param startedAt 流程开始时间
     * @param finishedAt 流程完成时间
     * @param errorMessage 已控制敏感信息的错误说明
     * @param promptTokens 累计输入 Token 数
     * @param completionTokens 累计输出 Token 数
     * @param totalTokens 累计总 Token 数
     */
    public AgentRunResult {
        toolCalls = List.copyOf(toolCalls);
        if (promptTokens != null && promptTokens < 0) {
            throw new IllegalArgumentException("promptTokens 不能为负数");
        }
        if (completionTokens != null && completionTokens < 0) {
            throw new IllegalArgumentException("completionTokens 不能为负数");
        }
        if (totalTokens != null && totalTokens < 0) {
            throw new IllegalArgumentException("totalTokens 不能为负数");
        }
    }

    /** 兼容未携带 Token 用量的 7 参数构造方式。 */
    public AgentRunResult(
            UUID runId,
            RunStatus status,
            String output,
            List<ToolCallRecord> toolCalls,
            Instant startedAt,
            Instant finishedAt,
            String errorMessage
    ) {
        this(runId, status, output, toolCalls, startedAt, finishedAt, errorMessage, null, null, null);
    }

    /** 派生本次运行总耗时（毫秒）；起止时间不完整时返回空。 */
    public Long getDurationMillis() {
        return startedAt == null || finishedAt == null
                ? null
                : Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
    }

    /** 返回失败运行的稳定错误码；成功、停止和拒绝等其他状态没有运行错误码。 */
    public String getErrorCode() {
        return status == RunStatus.FAILED ? "RUNTIME_EXECUTION_FAILED" : null;
    }

    /** 失败诊断沿用服务端生成的 Run 标识，使立即响应、历史查询和诊断日志使用同一编号。 */
    public String getErrorId() {
        return status == RunStatus.FAILED ? runId.toString() : null;
    }
}
