package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.AgentRuntimeResult;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ToolDefinitionRepository;
import com.cmagent.core.repository.ToolGrantRepository;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.security.ToolAuthorizationPolicy;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证流式运行增量在服务端脱敏边界保留纯空白分片（换行与代码缩进），同时继续脱敏敏感片段。
 */
class RunExecutionStreamDeltaTest {

    @Test
    @SuppressWarnings("unchecked")
    void 流式文本分片保留换行和缩进且脱敏密钥并跳过空串() {
        UUID tenant = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        UUID modelId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        Instant now = Instant.now();
        var principal = new PrincipalRef(tenant, "tester", "测试用户", Set.of("agent:run"));
        var run = RunRecord.create(runId, tenant, agentId, principal.principalId(), "输出代码示例", now);
        var model = new ModelConfig(modelId, tenant, ModelProviderType.OPENAI_COMPATIBLE,
                "测试模型", "https://example.invalid/v1", "test-model", true);
        var agent = new AgentDefinition(agentId, tenant, "代码助手", "", "", modelId, "test-model",
                0.2, 5, true, List.of(), principal.principalId(), principal.principalId());

        var runtime = mock(AgentRuntime.class);
        var agents = mock(AgentDefinitionRepository.class);
        var models = mock(ModelConfigRepository.class);
        var persistence = mock(RunPersistenceService.class);
        var skills = mock(SkillRuntimeService.class);
        when(agents.findByTenantAndId(tenant, agentId)).thenReturn(Optional.of(agent));
        when(models.findByTenantAndId(tenant, modelId)).thenReturn(Optional.of(model));
        when(runtime.runStructured(any(), any(), any())).thenAnswer(invocation -> {
            Consumer<AgentTextDelta> deltaConsumer = invocation.getArgument(1);
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "##"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", " "));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "示例"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "\n\n"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "```java"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "\n"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "    "));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "String cfg = \"apiKey=stream-secret-token\";"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", ""));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "\n"));
            deltaConsumer.accept(new AgentTextDelta("r1", "b1", "```"));
            return new AgentRuntimeResult(
                    new AgentRunResult(runId, RunStatus.SUCCEEDED, "## 示例\n\n```java\n    String cfg = \"ok\";\n```",
                            List.of(), now, now.plusMillis(5), ""), null);
        });
        when(persistence.complete(eq(principal), eq(run), any(), anyList()))
                .thenReturn(run.complete(RunStatus.SUCCEEDED, "ok", "", now.plusMillis(5)));

        var service = new RunExecutionService(
                runtime, agents, models, mock(ToolDefinitionRepository.class), mock(ToolGrantRepository.class),
                mock(ToolAuthorizationPolicy.class), persistence, new SensitiveDataRedactor(),
                mock(ErrorDiagnosticLogger.class), skills);

        List<String> received = new ArrayList<>();
        service.runPreparedAndFinalize(
                principal, agentId, run, "输出代码示例", conversationId,
                null, delta -> received.add(delta.delta()), ignored -> {}, Supplier::get);

        assertThat(received).containsExactly(
                "##",
                " ",
                "示例",
                "\n\n",
                "```java",
                "\n",
                "    ",
                "String cfg = apiKey=<已脱敏>;",
                "\n",
                "```"
        );
        assertThat(String.join("", received))
                .isEqualTo("## 示例\n\n```java\n    String cfg = apiKey=<已脱敏>;\n```")
                .doesNotContain("stream-secret-token");
    }
}
