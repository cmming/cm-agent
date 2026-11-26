package com.cmagent.core.runtime;

import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.AgentMessageSnapshot;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.AgentProgressEvent;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.MessageContentBlock;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 定义执行一次 Agent 运行并返回结构化结果的运行时契约。
 *
 * <p>运行时属于可替换 SPI：本地与测试使用 {@code FakeAgentRuntime}，真实模型执行由
 * {@code cm-agent-agentscope-adapter} 落地。实现方必须遵守的边界：
 * 租户与主体以请求中已校验的字段为准，不得接受客户端覆盖；模型凭据只能经
 * {@link ModelCredentialProvider} 解析，API Key 不得进入结果、日志或审计。</p>
 */
public interface AgentRuntime {

    /**
     * 是否消费请求中的停止信号并等待在途调用退出。
     * 默认关闭以保护旧 SPI：服务端不得将不具备实际控制能力的 Runtime 宣称为可停止。
     */
    default boolean supportsCancellation() {
        return false;
    }

    /** @return 是否明确消费可信参考快照；旧运行时默认不支持，不能启用后静默忽略资料 */
    default boolean supportsWorkspaceContext() { return false; }

    /** @return 是否明确支持项目上下文、受保护工具载荷与精确审批；旧SPI默认拒绝，不能忽略后继续运行 */
    default boolean supportsLocalProjects() { return false; }

    /**
     * 执行一次 Agent 运行并返回结构化结果。
     *
     * @param request 当前运行请求，其租户一致性已在构造期校验
     * @return 运行终态，包含输出与工具调用摘要
     */
    AgentRunResult run(AgentRunRequest request);

    /**
     * 执行一次运行，并在运行时可以提供模型文本增量时通知调用方。
     *
     * <p>该默认实现保留既有 Runtime 的兼容性。无法提供增量输出的实现仍会完整执行，
     * 调用方应以最终 {@link AgentRunResult} 作为权威结果；支持流式模型的实现会覆盖此方法，
     * 使控制台能够在持久化终态前逐步展示文本。</p>
     *
     * @param request 当前运行请求
     * @param outputDeltaConsumer 接收已经形成的文本增量；实现不得传入 {@code null}
     * @return 运行完成后的终态结果
     */
    default AgentRunResult run(AgentRunRequest request, Consumer<String> outputDeltaConsumer) {
        Objects.requireNonNull(outputDeltaConsumer, "outputDeltaConsumer 不能为空");
        return run(request);
    }

    /**
     * 执行并返回结构化 assistant 消息。旧 Runtime 无需修改，默认实现会从既有结果构造安全内容块。
     *
     * @param request 当前运行请求
     * @param deltaConsumer 接收带消息关联键的文本增量
     * @return 运行终态和可选 assistant 消息快照
     */
    default AgentRuntimeResult runStructured(
            AgentRunRequest request,
            Consumer<AgentTextDelta> deltaConsumer
    ) {
        Objects.requireNonNull(request, "request 不能为空");
        Objects.requireNonNull(deltaConsumer, "deltaConsumer 不能为空");
        AgentRunResult result = run(request, delta -> {
            // 旧 Runtime 可能用 null 表示“本次没有可流式输出”，兼容层不把它伪造成消息事件。
            if (delta != null && !delta.isBlank()) {
                deltaConsumer.accept(new AgentTextDelta(request.runId().toString(), "text", delta));
            }
        });
        List<MessageContentBlock> blocks = new ArrayList<>();
        for (int index = 0; index < result.toolCalls().size(); index++) {
            var toolCall = result.toolCalls().get(index);
            String toolCallId = request.runId() + ":tool:" + index;
            blocks.add(MessageContentBlock.toolUse(
                    toolCallId, toolCall.toolName(), toolCall.inputSummary()));
            String summary = toolCall.status() == com.cmagent.core.domain.RunStatus.SUCCEEDED
                    ? toolCall.outputSummary()
                    : toolCall.errorMessage();
            blocks.add(MessageContentBlock.toolResult(toolCallId, toolCall.status(), summary));
        }
        if (result.output() != null && !result.output().isBlank()) {
            blocks.add(MessageContentBlock.text(result.output()));
        }
        AgentMessageSnapshot message = blocks.isEmpty() ? null : new AgentMessageSnapshot(
                request.runId().toString(), request.executionProfile().name(), blocks);
        return new AgentRuntimeResult(result, message);
    }

    /**
     * 执行并同时通知受控的思考与工具生命周期进度。
     *
     * <p>默认实现回退到既有结构化执行入口，使不支持进度事件的 Runtime 保持源码兼容；
     * 实现方不得通过进度事件传递原始工具参数、原始工具结果或凭据。</p>
     *
     * @param request 当前运行请求
     * @param deltaConsumer 接收最终回答文本增量
     * @param progressConsumer 接收受控执行进度
     * @return 运行终态和可选 assistant 消息快照
     */
    default AgentRuntimeResult runStructured(
            AgentRunRequest request,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        Objects.requireNonNull(progressConsumer, "progressConsumer 不能为空");
        return runStructured(request, deltaConsumer);
    }

    /** 非流式结构化执行的便利入口。 */
    default AgentRuntimeResult runStructured(AgentRunRequest request) {
        return runStructured(request, ignored -> {
        });
    }

    /**
     * 使用服务端已原子接受的全量决定恢复一次 WAITING_APPROVAL 运行。
     *
     * <p>默认实现显式拒绝恢复，保证旧 Runtime 不会静默忽略审批并重复执行；支持 AgentScope
     * 检查点的实现必须覆盖本方法，并继续使用原 runId、原发起主体和受治理工具网关。</p>
     *
     * @param request 使用原 runId 重建的可信运行请求
     * @param decisions 覆盖当前 ASK 全部工具调用的决定
     * @param deltaConsumer 接收最终回答文本增量
     * @param progressConsumer 接收受控执行进度
     * @return 恢复后的终态或下一次待审批状态
     */
    default AgentRuntimeResult resumeStructured(
            AgentRunRequest request,
            RuntimeApprovalDecisions decisions,
            Consumer<AgentTextDelta> deltaConsumer,
            Consumer<AgentProgressEvent> progressConsumer
    ) {
        throw new UnsupportedOperationException("当前 Runtime 不支持审批恢复");
    }
}
