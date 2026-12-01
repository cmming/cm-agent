package com.cmagent.server.store;

import com.cmagent.core.domain.ExecutionModeDrainSnapshot;
import com.cmagent.core.repository.RuntimeExecutionModeRepository;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/** 仅供本地和测试的进程内模式门禁；memory 重启本身会丢失全部运行状态，不能用于生产。 */
public final class InMemoryRuntimeExecutionModeRepository implements RuntimeExecutionModeRepository {
    /** 系统级排空探测，仅返回是否存在阻塞，不返回其他租户资源。 */
    private final BooleanSupplier occupied;
    /** 可选的聚合计数探测函数，仅用于平台级只读诊断视图。 */
    private final Function<String, ExecutionModeDrainSnapshot> drainReader;
    /** 与 activate/currentMode 同一实例锁保护当前模式。 */
    private String mode = "react";

    /**
     * 创建仅具备阻塞探测的内存模式门禁。
     *
     * @param occupied 排空阻塞判定回调
     */
    public InMemoryRuntimeExecutionModeRepository(BooleanSupplier occupied) {
        this(occupied, ExecutionModeDrainSnapshot::unavailable);
    }

    /**
     * 创建同时支持排空聚合计数诊断的内存模式门禁。
     *
     * @param occupied 排空阻塞判定回调
     * @param drainReader 按当前模式构造聚合计数快照的回调
     */
    public InMemoryRuntimeExecutionModeRepository(
            BooleanSupplier occupied,
            Function<String, ExecutionModeDrainSnapshot> drainReader
    ) {
        this.occupied = Objects.requireNonNull(occupied, "occupied 不能为空");
        this.drainReader = Objects.requireNonNull(drainReader, "drainReader 不能为空");
    }

    @Override
    public synchronized void activate(String target) {
        if (!"react".equals(target) && !"harness".equals(target)) {
            throw new IllegalArgumentException("执行模式只支持 react 或 harness");
        }
        if (mode.equals(target)) {
            return;
        }
        if (occupied.getAsBoolean()) {
            throw new IllegalStateException("切换执行模式前必须排空非终态 Run、TEST 和检查点");
        }
        mode = target;
    }

    @Override
    public synchronized String currentMode() {
        return mode;
    }

    @Override
    public synchronized ExecutionModeDrainSnapshot drainSnapshot() {
        return drainReader.apply(mode);
    }
}
