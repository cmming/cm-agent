package com.cmagent.core.domain;

import java.util.Objects;

/**
 * 全数据集执行策略的只读排空状态诊断快照。
 *
 * <p>仅汇总影响 {@code react} 与 {@code harness} 切换门禁的全局聚合数量，
 * 不携带任何租户标识、运行标识或业务正文，且仅允许向具备平台级配置读取权限的运维主体返回。</p>
 *
 * @param currentMode 当前持久化的全数据集执行策略（{@code react} 或 {@code harness}）
 * @param nonTerminalRuns 当前尚未到达终态的运行总数，不可用时为 {@code -1}
 * @param nonTerminalTrials 当前尚未到达终态的技能试运行总数，不可用时为 {@code -1}
 * @param checkpoints 当前尚未清理的运行时加密检查点总数，不可用时为 {@code -1}
 * @param available 是否成功读取到权威聚合计数；自定义仓储未提供计数能力时为 {@code false}
 */
public record ExecutionModeDrainSnapshot(
        String currentMode,
        long nonTerminalRuns,
        long nonTerminalTrials,
        long checkpoints,
        boolean available
) {
    public ExecutionModeDrainSnapshot {
        Objects.requireNonNull(currentMode, "currentMode 不能为空");
        currentMode = currentMode.trim();
        if (currentMode.isEmpty()) {
            throw new IllegalArgumentException("currentMode 不能为空白");
        }
        if (available && (nonTerminalRuns < 0 || nonTerminalTrials < 0 || checkpoints < 0)) {
            throw new IllegalArgumentException("可用排空快照的计数不能为负数");
        }
    }

    /**
     * 构造不可获取明细计数时的降级诊断快照。
     *
     * @param currentMode 当前生效的执行策略标识
     * @return {@code available=false} 的只读快照
     */
    public static ExecutionModeDrainSnapshot unavailable(String currentMode) {
        return new ExecutionModeDrainSnapshot(currentMode, -1L, -1L, -1L, false);
    }

    /**
     * 判断当前数据集是否已满足执行策略切换的前置排空条件。
     *
     * @return 仅当计数可用且三类阻塞记录均为 {@code 0} 时返回 {@code true}
     */
    public boolean isDrained() {
        return available && nonTerminalRuns == 0 && nonTerminalTrials == 0 && checkpoints == 0;
    }
}
