package com.cmagent.agentscope;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.ModelCredential;
import com.cmagent.core.runtime.ToolInvocationResult;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.state.InMemoryAgentStateStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证 AgentScope 执行器在接入动态 {@link AgentScopeRuntimeOptions} 供应器后的热生效与单轮冻结契约。
 */
class AgentScopeRuntimeDynamicOptionsTest {

    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID AGENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000201");
    private static final UUID MODEL_ID = UUID.fromString("00000000-0000-0000-0000-000000000401");
    private static final String OK_RESPONSE = """
            {"id":"chatcmpl-dyn","object":"chat.completion","created":1,"model":"test-model","choices":[{"index":0,"message":{"role":"assistant","content":"动态策略生效"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
            """;

    private HttpServer server;
    private ExecutorService serverExecutor;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverExecutor = Executors.newCachedThreadPool();
        server.setExecutor(serverExecutor);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
    }

    @Test
    void 热更新后的modelMaxAttempts立即作用于新建Run且支持Harness模式() {
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/v1/chat/completions", exchange -> {
            int current = attempts.incrementAndGet();
            byte[] body;
            int status;
            if (current == 1 || current == 2) {
                status = 500;
                body = "{\"error\":{\"message\":\"transient\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
            } else {
                status = 200;
                body = ("data: " + OK_RESPONSE.strip() + "\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
            }
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        AtomicReference<AgentScopeRuntimeOptions> currentOptions = new AtomicReference<>(
                new AgentScopeRuntimeOptions(Duration.ofSeconds(10), Duration.ofSeconds(10), 1, false));
        AgentRuntime runtime = AgentScopeRuntimeAdapter.create(
                (tenantId, modelConfigId) -> new ModelCredential("test-key-only"),
                ignored -> ToolInvocationResult.succeeded("ok"),
                currentOptions::get,
                Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC),
                new InMemoryAgentStateStore(),
                (req, loader) -> { throw new AssertionError("不应访问技能"); },
                AgentScopeExecutionMode.HARNESS);

        // 首次 Run 使用 modelMaxAttempts=1，遇到第 1 次 500 即失败。
        AgentRunResult first = runtime.run(request(UUID.randomUUID()));
        assertThat(first.status()).isEqualTo(RunStatus.FAILED);
        assertThat(attempts.get()).isEqualTo(1);

        // 在线热调高 modelMaxAttempts=3，无需重建 Runtime，新建 Run 在第 2 次 500 后重试并成功。
        currentOptions.set(new AgentScopeRuntimeOptions(Duration.ofSeconds(10), Duration.ofSeconds(10), 3, false));
        AgentRunResult second = runtime.run(request(UUID.randomUUID()));
        assertThat(second.status()).isEqualTo(RunStatus.SUCCEEDED);
        assertThat(second.output()).isEqualTo("动态策略生效");
        assertThat(attempts.get()).isEqualTo(3);
    }

    @Test
    void 单次Run开始时冻结选项快照不受执行中途外部配置修改影响() throws Exception {
        CountDownLatch requestEntered = new CountDownLatch(1);
        CountDownLatch releaseResponse = new CountDownLatch(1);
        server.createContext("/v1/chat/completions", exchange -> {
            requestEntered.countDown();
            try {
                releaseResponse.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = ("data: " + OK_RESPONSE.strip() + "\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        AtomicReference<AgentScopeRuntimeOptions> currentOptions = new AtomicReference<>(
                new AgentScopeRuntimeOptions(Duration.ofSeconds(15), Duration.ofSeconds(10), 2, false));
        AgentRuntime runtime = AgentScopeRuntimeAdapter.create(
                (tenantId, modelConfigId) -> new ModelCredential("test-key-only"),
                ignored -> ToolInvocationResult.succeeded("ok"),
                currentOptions::get,
                Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC),
                new InMemoryAgentStateStore(),
                (req, loader) -> { throw new AssertionError("不应访问技能"); },
                AgentScopeExecutionMode.REACT);

        ExecutorService runner = Executors.newSingleThreadExecutor();
        try {
            Future<AgentRunResult> future = runner.submit(() -> runtime.run(request(UUID.randomUUID())));
            assertThat(requestEntered.await(5, TimeUnit.SECONDS)).isTrue();
            // 在途期间将外部超时压缩为极小值，不得污染已经开始且冻结了 15s 超时的在途 Run。
            currentOptions.set(new AgentScopeRuntimeOptions(Duration.ofMillis(100), Duration.ofMillis(100), 1, true));
            assertThat(runtime.supportsLocalProjects()).isTrue();
            releaseResponse.countDown();

            AgentRunResult result = future.get(10, TimeUnit.SECONDS);
            assertThat(result.status()).isEqualTo(RunStatus.SUCCEEDED);
            assertThat(result.output()).isEqualTo("动态策略生效");
        } finally {
            runner.shutdownNow();
        }
    }

    private AgentRunRequest request(UUID runId) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        AgentDefinition agent = new AgentDefinition(
                AGENT_ID, TENANT_ID, "动态测试 Agent", "", "你是助手", MODEL_ID,
                "test-model", 0.2, 5, true, List.of(), "tester", "tester");
        ModelConfig modelConfig = new ModelConfig(
                MODEL_ID, TENANT_ID, ModelProviderType.OPENAI_COMPATIBLE,
                "本地测试模型", baseUrl, "test-model", true);
        PrincipalRef principal = new PrincipalRef(TENANT_ID, "tester", "测试员", Set.of("agent:run"));
        return new AgentRunRequest(runId, TENANT_ID, agent, modelConfig, principal, "你好", List.of());
    }
}
