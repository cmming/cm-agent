package com.cmagent.agentscope;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.runtime.ModelCredential;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentScopeTokenUsageTest {

    @Test
    void completedResult从最终消息提取ChatUsage并透传到AgentRunResult() {
        Msg finalMsg = Msg.builder()
                .name("assistant")
                .role(MsgRole.ASSISTANT)
                .textContent("最终回答")
                .usage(new ChatUsage(150, 90, 240, 0.5))
                .build();

        AgentScopeExecutionResult execution = AgentScopeReActExecutor.completedResult(finalMsg, List.of());
        assertThat(execution.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(execution.promptTokens()).isEqualTo(150);
        assertThat(execution.completionTokens()).isEqualTo(90);
        assertThat(execution.totalTokens()).isEqualTo(240);

        UUID tenantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID modelId = UUID.randomUUID();
        AgentRunRequest request = sampleRequest(tenantId, runId, modelId);
        AgentScopeRuntimeAdapter adapter = new AgentScopeRuntimeAdapter(
                (t, m) -> new ModelCredential("test-key"),
                (invocation) -> {
                    throw new AssertionError("本用例不应触发工具调用");
                },
                new AgentScopeExecutor() {
                    @Override
                    public AgentScopeExecutionResult execute(
                            AgentScopeRunSpec spec, ModelCredential credential,
                            com.cmagent.core.runtime.ToolInvocationGateway toolGateway) {
                        return execution;
                    }

                    @Override
                    public AgentScopeExecutionResult execute(
                            AgentScopeRunSpec spec, ModelCredential credential,
                            com.cmagent.core.runtime.ToolInvocationGateway toolGateway,
                            java.util.function.Consumer<String> outputDeltaConsumer) {
                        return execution;
                    }

                    @Override
                    public AgentScopeExecutionResult executeStructured(
                            AgentScopeRunSpec spec, ModelCredential credential,
                            com.cmagent.core.runtime.ToolInvocationGateway toolGateway,
                            java.util.function.Consumer<com.cmagent.core.domain.AgentTextDelta> outputDeltaConsumer,
                            java.util.function.Consumer<com.cmagent.core.domain.AgentProgressEvent> progressConsumer) {
                        return execution;
                    }
                },
                Clock.fixed(Instant.parse("2026-11-25T10:00:00Z"), ZoneOffset.UTC)
        );

        AgentRunResult plain = adapter.run(request);
        assertThat(plain.promptTokens()).isEqualTo(150);
        assertThat(plain.completionTokens()).isEqualTo(90);
        assertThat(plain.totalTokens()).isEqualTo(240);

        AgentRuntimeResult structured = adapter.runStructured(request, ignored -> {});
        assertThat(structured.run().promptTokens()).isEqualTo(150);
        assertThat(structured.run().completionTokens()).isEqualTo(90);
        assertThat(structured.run().totalTokens()).isEqualTo(240);
    }

    @Test
    void 多步ReAct执行累计全部ModelCallEndEvent中的Token用量() {
        UUID tenantId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID modelId = UUID.randomUUID();
        AgentRunRequest request = sampleRequest(tenantId, runId, modelId);

        AgentScopeModelFactory modelFactory = mock(AgentScopeModelFactory.class);
        when(modelFactory.create(any(), any(com.cmagent.core.domain.RuntimeExecutionProfile.class), any(), any()))
                .thenReturn(mock(Model.class));

        Msg finalMsg = Msg.builder()
                .name("assistant")
                .role(MsgRole.ASSISTANT)
                .textContent("两轮推理后的最终结论")
                .usage(new ChatUsage(30, 10, 40, 0.2))
                .build();

        AgentScopeReActExecutor.AgentLifecycle lifecycle = new AgentScopeReActExecutor.AgentLifecycle() {
            @Override
            public Flux<AgentEvent> streamEvents(ReActAgent agent, Msg message, RuntimeContext context) {
                return Flux.just(
                        new ModelCallEndEvent("reply-1", new ChatUsage(100, 40, 140, 0.3)),
                        new ModelCallEndEvent("reply-2", new ChatUsage(180, 60, 240, 0.4)),
                        new AgentResultEvent(finalMsg)
                );
            }

            @Override
            public void interrupt(ReActAgent agent, RuntimeContext context) {
            }

            @Override
            public void close(ReActAgent agent) {
            }
        };

        AgentScopeReActExecutor executor = new AgentScopeReActExecutor(
                new AgentScopeRuntimeOptions(Duration.ofSeconds(30), Duration.ofSeconds(15), 1, true),
                modelFactory,
                lifecycle
        );

        AgentScopeExecutionResult result = executor.executeStructured(
                new AgentScopeRunSpec(request),
                new ModelCredential("test-key"),
                invocation -> {
                    throw new AssertionError("本用例不应调用工具");
                },
                ignored -> {}
        );

        assertThat(result.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(result.promptTokens()).isEqualTo(280);
        assertThat(result.completionTokens()).isEqualTo(100);
        assertThat(result.totalTokens()).isEqualTo(380);
    }

    private static AgentRunRequest sampleRequest(UUID tenantId, UUID runId, UUID modelId) {
        AgentDefinition agent = new AgentDefinition(
                UUID.randomUUID(), tenantId, "用量测试助手", "", "sys",
                modelId, "qwen-plus", 0.2, 4, true, List.of(), "tester", "tester"
        );
        ModelConfig model = new ModelConfig(
                modelId, tenantId, ModelProviderType.OPENAI_COMPATIBLE, "测试模型",
                "https://models.example.test/v1", "qwen-plus", true
        );
        PrincipalRef principal = new PrincipalRef(tenantId, "tester", "测试用户", Set.of("agent:run"));
        return new AgentRunRequest(runId, tenantId, agent, model, principal, "你好", List.of());
    }
}
