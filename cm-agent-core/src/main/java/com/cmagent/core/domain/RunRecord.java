package com.cmagent.core.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 记录一次 Agent 运行的主体、类型、状态、输入输出、起止时间与可选模型 Token 用量。
 *
 * @param id 运行记录唯一标识
 * @param tenantId 运行归属租户
 * @param agentId 被运行的 Agent 标识
 * @param principalId 发起运行的租户内主体标识
 * @param kind 正式运行或技能试运行
 * @param status 当前运行状态
 * @param input 调用方输入，保存前已脱敏
 * @param output 模型或工具输出，保存前已脱敏
 * @param errorMessage 已脱敏的错误说明
 * @param startedAt 运行开始时间
 * @param finishedAt 运行完成时间；非终态必须为空
 * @param sourceKind 运行归属类型
 * @param projectId 原生项目运行的项目标识，Agent 运行为空
 * @param promptTokens 本轮累计输入 Token 数，供应商未返回或尚未完成时为空
 * @param completionTokens 本轮累计输出 Token 数，供应商未返回或尚未完成时为空
 * @param totalTokens 本轮累计总 Token 数，供应商未返回或尚未完成时为空
 */
public record RunRecord(
        UUID id,
        UUID tenantId,
        UUID agentId,
        String principalId,
        RunKind kind,
        RunStatus status,
        String input,
        String output,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt,
        ChatSourceKind sourceKind,
        UUID projectId,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens
) {
    /** 校验租户上下文、运行类型、状态时间及 Token 非负不变量。 */
    public RunRecord {
        Objects.requireNonNull(id, "id 不能为空");
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(sourceKind, "sourceKind 不能为空");
        if (sourceKind == ChatSourceKind.AGENT) {
            Objects.requireNonNull(agentId, "Agent 运行的 agentId 不能为空");
            if (projectId != null) throw new IllegalArgumentException("Agent 运行不能包含 projectId");
        } else if (agentId != null || projectId == null || kind != RunKind.NORMAL) {
            throw new IllegalArgumentException("项目运行必须指定 projectId 且不能绑定 Agent 或试运行");
        }
        if (principalId == null || principalId.isBlank()) {
            throw new IllegalArgumentException("principalId 不能为空");
        }
        Objects.requireNonNull(kind, "kind 不能为空");
        Objects.requireNonNull(status, "status 不能为空");
        input = input == null ? "" : input;
        output = output == null ? "" : output;
        errorMessage = errorMessage == null ? "" : errorMessage;
        Objects.requireNonNull(startedAt, "startedAt 不能为空");
        if (status.isActive() && finishedAt != null) {
            throw new IllegalArgumentException(status + " 状态不能有 finishedAt");
        }
        if (!status.isActive() && finishedAt == null) {
            throw new IllegalArgumentException("终态必须有 finishedAt");
        }
        if (finishedAt != null && finishedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("finishedAt 不能早于 startedAt");
        }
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

    /** 兼容未携带 Token 用量的 13 参数构造调用。 */
    public RunRecord(UUID id, UUID tenantId, UUID agentId, String principalId, RunKind kind,
                     RunStatus status, String input, String output, String errorMessage,
                     Instant startedAt, Instant finishedAt, ChatSourceKind sourceKind, UUID projectId) {
        this(id, tenantId, agentId, principalId, kind, status, input, output, errorMessage,
                startedAt, finishedAt, sourceKind, projectId, null, null, null);
    }

    /** 旧构造调用保留 Agent 运行身份。 */
    public RunRecord(UUID id, UUID tenantId, UUID agentId, String principalId, RunKind kind,
                     RunStatus status, String input, String output, String errorMessage,
                     Instant startedAt, Instant finishedAt) {
        this(id, tenantId, agentId, principalId, kind, status, input, output, errorMessage,
                startedAt, finishedAt, ChatSourceKind.AGENT, null, null, null, null);
    }

    /** 兼容旧持久化映射和调用方，缺省为正式运行。 */
    public RunRecord(
            UUID id, UUID tenantId, UUID agentId, String principalId, RunStatus status,
            String input, String output, String errorMessage, Instant startedAt, Instant finishedAt
    ) {
        this(id, tenantId, agentId, principalId, RunKind.NORMAL, status,
                input, output, errorMessage, startedAt, finishedAt, ChatSourceKind.AGENT, null, null, null, null);
    }

    /** 创建正式运行中的初始记录。 */
    public static RunRecord create(
            UUID id, UUID tenantId, UUID agentId, String principalId, String input, Instant startedAt
    ) {
        return create(id, tenantId, agentId, principalId, RunKind.NORMAL, input, startedAt);
    }

    /**
     * 创建指定类型的运行中记录。
     *
     * @param id 运行标识
     * @param tenantId 可信租户标识
     * @param agentId 已校验归属的 Agent 标识
     * @param principalId 发起主体标识
     * @param kind 正式或试运行类型
     * @param input 已脱敏输入
     * @param startedAt 开始时间
     * @return 新建的运行中记录
     */
    public static RunRecord create(
            UUID id, UUID tenantId, UUID agentId, String principalId,
            RunKind kind, String input, Instant startedAt
    ) {
        return new RunRecord(id, tenantId, agentId, principalId, kind,
                RunStatus.RUNNING, input, "", "", startedAt, null);
    }

    /**
     * 将活动记录收口为终态；已登记停止只能以 CANCELLED 或真实基础设施失败收口。
     * @param status 不再活动的目标状态
     * @param output 已脱敏正文，可为空
     * @param errorMessage 已脱敏失败原因，正常停止时为空
     * @param finishedAt 实际执行退出时间，不能早于开始时间
     * @return 保留运行身份的终态快照
     * @throws IllegalStateException 已结束或已停止运行被迟到完成覆盖时拒绝
     */
    public RunRecord complete(RunStatus status, String output, String errorMessage, Instant finishedAt) {
        return complete(status, output, errorMessage, finishedAt, null, null, null);
    }

    /**
     * 将活动记录收口为终态并记录可选模型 Token 用量；已登记停止只能以 CANCELLED 或真实基础设施失败收口。
     *
     * @param status 不再活动的目标状态
     * @param output 已脱敏正文，可为空
     * @param errorMessage 已脱敏失败原因，正常停止时为空
     * @param finishedAt 实际执行退出时间，不能早于开始时间
     * @param promptTokens 累计输入 Token 数，未知时为空
     * @param completionTokens 累计输出 Token 数，未知时为空
     * @param totalTokens 累计总 Token 数，未知时为空
     * @return 保留运行身份的终态快照
     * @throws IllegalStateException 已结束或已停止运行被迟到完成覆盖时拒绝
     */
    public RunRecord complete(
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt,
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens
    ) {
        if (status.isActive()) throw new IllegalArgumentException("finalStatus 不能为 " + status);
        if (this.status == RunStatus.CANCELLING && status != RunStatus.CANCELLED && status != RunStatus.FAILED) {
            throw new IllegalStateException("已登记停止不能被正常完成覆盖");
        }
        if (!this.status.isActive()) {
            throw new IllegalStateException("只能完成 RUNNING 状态的运行");
        }
        return new RunRecord(
                id, tenantId, agentId, principalId, kind, status, input, output, errorMessage,
                startedAt, Objects.requireNonNull(finishedAt, "finishedAt 不能为空"), sourceKind, projectId,
                promptTokens, completionTokens, totalTokens);
    }

    /**
     * 将运行中记录转换为等待审批状态。
     *
     * <p>暂停不是完成，因此不写入完成时间；正式和试运行审批均保留原运行类型。</p>
     */
    public RunRecord waitForApproval() {
        if (status != RunStatus.RUNNING) {
            throw new IllegalStateException("只能暂停 RUNNING 状态的运行");
        }
        return new RunRecord(id, tenantId, agentId, principalId, kind,
                RunStatus.WAITING_APPROVAL, input, "", "", startedAt, null, sourceKind, projectId,
                promptTokens, completionTokens, totalTokens);
    }

    /** 登记停止并保留原运行身份与开始时间，仍不写入完成时间。 */
    public RunRecord requestCancellation() {
        if (status != RunStatus.RUNNING && status != RunStatus.WAITING_APPROVAL) {
            throw new IllegalStateException("当前运行不能登记停止");
        }
        return new RunRecord(id, tenantId, agentId, principalId, kind, RunStatus.CANCELLING,
                input, output, errorMessage, startedAt, null, sourceKind, projectId,
                promptTokens, completionTokens, totalTokens);
    }

    /** 审批接受后重新进入执行态，不重建运行身份、开始时间或新轮次。 */
    public RunRecord resumeAfterApproval() {
        if (status != RunStatus.WAITING_APPROVAL) throw new IllegalStateException("只能恢复等待审批的运行");
        return new RunRecord(id, tenantId, agentId, principalId, kind, RunStatus.RUNNING,
                input, output, errorMessage, startedAt, null, sourceKind, projectId,
                promptTokens, completionTokens, totalTokens);
    }

    /** 派生本次运行的总耗时（毫秒）；运行未结束时为空。 */
    public Long getDurationMillis() {
        return finishedAt == null ? null : Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
    }

    /** 与即时运行结果保持一致的失败错误码；由状态派生，无需扩展历史数据库结构。 */
    public String getErrorCode() {
        return status == RunStatus.FAILED ? "RUNTIME_EXECUTION_FAILED" : null;
    }

    /** 历史失败沿用已有 Run 标识，便于前端查询按钮与后台诊断日志关联；非失败时为空。 */
    public String getErrorId() {
        return status == RunStatus.FAILED ? id.toString() : null;
    }
}
