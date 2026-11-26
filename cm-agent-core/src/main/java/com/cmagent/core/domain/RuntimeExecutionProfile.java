package com.cmagent.core.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * 运行宿主已确定并固定的模型与推理参数，不代表可管理的 Agent 资源。
 *
 * @param modelConfigId 当前租户中已选择的模型配置标识
 * @param name 运行时显示名称
 * @param systemPrompt 本轮系统提示词
 * @param modelName 可选模型名，空值使用模型配置默认值
 * @param temperature 模型采样温度，范围为 0 至 2
 * @param maxIterations 最大推理轮数，范围为 1 至 30
 */
public record RuntimeExecutionProfile(UUID modelConfigId, String name, String systemPrompt,
                                      String modelName, double temperature, int maxIterations) {
    public RuntimeExecutionProfile {
        Objects.requireNonNull(modelConfigId, "模型配置标识不能为空");
        if (temperature < 0 || temperature > 2)
            throw new IllegalArgumentException("采样温度必须在 0 到 2 之间");
        if (maxIterations < 1 || maxIterations > 30)
            throw new IllegalArgumentException("最大推理轮数必须在 1 到 30 之间");
    }

    /** 旧 Agent 运行使用已有定义形成同等执行参数。 */
    public static RuntimeExecutionProfile fromAgent(AgentDefinition agent) {
        Objects.requireNonNull(agent, "Agent 不能为空");
        return new RuntimeExecutionProfile(agent.modelProviderId(), agent.name(), agent.systemPrompt(),
                agent.modelName(), agent.temperature(), agent.maxIterations());
    }
}
