package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ToolDefinitionRepository;
import com.cmagent.core.repository.ToolGrantRepository;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.RuntimeApprovalDecisions;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.core.security.OperationAuthorizationSnapshot;
import com.cmagent.core.security.OperationCategory;
import com.cmagent.core.security.ToolAuthorizationPolicy;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.SensitiveDataRedactor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 用可控 Runtime 验证首发与审批恢复的生产编排没有读取 Agent 或其授权。 */
class NativeProjectRunExecutionTest {
    @ParameterizedTest
    @EnumSource(ConversationExecutionScope.class)
    void 项目归属保留时只把本轮固定执行范围交给运行时(ConversationExecutionScope scope) {
        UUID tenant = UUID.randomUUID(), project = UUID.randomUUID(), runId = UUID.randomUUID();
        UUID conversation = UUID.randomUUID(), modelId = UUID.randomUUID(), agentId = UUID.randomUUID();
        Instant now = Instant.now();
        var owner = new PrincipalRef(tenant, "owner", "项目所有者", Set.of("project:read", "agent:run"));
        var run = RunRecord.create(runId, tenant, agentId, owner.principalId(), "测试", now);
        var model = new ModelConfig(modelId, tenant, ModelProviderType.OPENAI_COMPATIBLE,
                "测试模型", "https://example.invalid", "model", true);
        var agent = new AgentDefinition(agentId, tenant, "选定 Agent", "", "测试提示", modelId, "model",
                0.1, 5, true, List.of(), owner.principalId(), owner.principalId());
        var runtime = mock(AgentRuntime.class);
        var agents = mock(AgentDefinitionRepository.class);
        var models = mock(ModelConfigRepository.class);
        var persistence = mock(RunPersistenceService.class);
        var scopes = mock(com.cmagent.core.repository.RunRepository.class);
        var devices = mock(LocalClientAuthorizationService.class);
        var local = mock(LocalProjectRunService.class);
        var skills = mock(SkillRuntimeService.class);
        var execution = new RunExecutionService(runtime, agents, models, mock(ToolDefinitionRepository.class),
                mock(ToolGrantRepository.class), mock(ToolAuthorizationPolicy.class), persistence, new SensitiveDataRedactor(),
                mock(ErrorDiagnosticLogger.class), skills);
        execution.configureExecutionScopes(scopes);
        execution.configureProjectRuns(provider(local));
        execution.configureLocalClients(provider(devices));
        when(scopes.conversationExecutionScope(tenant, runId)).thenReturn(Optional.of(scope));
        when(agents.findByTenantAndId(tenant, agentId)).thenReturn(Optional.of(agent));
        when(models.findByTenantAndId(tenant, modelId)).thenReturn(Optional.of(model));
        var binding = new LocalProjectBinding(tenant, owner.principalId(), project, agentId, conversation, runId,
                UUID.randomUUID(), "0".repeat(64), "node", 1, now);
        var projectContext = new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_EFFECT);
        when(local.prepare(eq(owner), eq(run), eq(conversation), anyList(), eq(false))).thenReturn(projectContext);
        var grant = new OperationAuthorizationSnapshot(UUID.randomUUID(), tenant, owner.principalId(), agentId,
                conversation, runId, UUID.randomUUID(), OperationAuthorizationMode.ASK_ON_EFFECT,
                Set.of(OperationCategory.COMMAND), 1, now, now.plusSeconds(90));
        boolean paired = scope == ConversationExecutionScope.PAIRED_DEVICE;
        when(devices.active(owner, runId)).thenReturn(paired ? Optional.of(grant) : Optional.empty());
        when(runtime.runStructured(any(), any(), any())).thenReturn(new AgentRuntimeResult(
                new AgentRunResult(runId, RunStatus.SUCCEEDED, "完成", List.of(), now, now.plusMillis(1), ""), null));
        when(persistence.complete(eq(owner), eq(run), any(), anyList()))
                .thenReturn(run.complete(RunStatus.SUCCEEDED, "完成", "", now.plusMillis(1)));

        assertThat(execution.runPreparedAndFinalize(owner, agentId, run, "测试", conversation,
                null, ignored -> {}, ignored -> {}, Supplier::get).run().status()).isEqualTo(RunStatus.SUCCEEDED);
        var request = org.mockito.ArgumentCaptor.forClass(AgentRunRequest.class);
        verify(runtime).runStructured(request.capture(), any(), any());
        assertThat(request.getValue().agentId()).isEqualTo(agentId);
        assertThat(request.getValue().projectContext()).isEqualTo(paired ? null : projectContext);
        assertThat(request.getValue().localClientAuthorization()).isEqualTo(paired ? grant : null);
        verify(skills).prepare(owner, run, null);

        if (paired) {
            // 恢复阶段找不到原设备授权时，原项目范围不能成为备用执行侧。
            when(devices.active(owner, runId)).thenReturn(Optional.empty());
            var decisions = new RuntimeApprovalDecisions(List.of(new RuntimeApprovalDecisions.Item(
                    "call", UUID.randomUUID(), "b".repeat(64), ToolApprovalDecision.APPROVE)));
            assertThatThrownBy(() -> execution.runPreparedAndFinalize(owner, agentId, run, "", conversation,
                    decisions, ignored -> {}, ignored -> {}, Supplier::get))
                    .isInstanceOf(RunControlException.class).hasMessageContaining("执行设备授权不可用");
            verify(runtime, never()).resumeStructured(any(), any(), any(), any());
            verifyNoInteractions(local);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ChatSourceKind.class, names = {"LOCAL_PROJECT", "CLIENT_PROJECT"})
    void 首发和恢复把相同项目模型与凭据版本交给运行时(ChatSourceKind kind) {
        UUID tenant = UUID.randomUUID(), project = UUID.randomUUID(), runId = UUID.randomUUID();
        UUID conversation = UUID.randomUUID(), modelId = UUID.randomUUID();
        Instant now = Instant.now();
        var owner = new PrincipalRef(tenant, "owner", "项目所有者", Set.of("project:read", "agent:run"));
        var run = new RunRecord(runId, tenant, null, owner.principalId(), RunKind.NORMAL, RunStatus.RUNNING,
                "测试", "", "", now, null, kind, project);
        var model = new ModelConfig(modelId, tenant, ModelProviderType.OPENAI_COMPATIBLE,
                "测试模型", "https://example.invalid", "model", true);
        var profile = new RuntimeExecutionProfile(modelId, "项目助手", "测试提示", model.modelName(), 0.7, 10);
        String fingerprint = "a".repeat(64);
        var runtime = mock(AgentRuntime.class);
        var agents = mock(AgentDefinitionRepository.class);
        var agentGrants = mock(ToolGrantRepository.class);
        var modelRepository = mock(ModelConfigRepository.class);
        var skills = mock(SkillRuntimeService.class);
        var persistence = mock(RunPersistenceService.class);
        var execution = new RunExecutionService(runtime, agents, modelRepository, mock(ToolDefinitionRepository.class),
                agentGrants, mock(ToolAuthorizationPolicy.class), persistence, new SensitiveDataRedactor(),
                mock(ErrorDiagnosticLogger.class), skills);

        ProjectRuntimeContext context;
        if (kind == ChatSourceKind.LOCAL_PROJECT) {
            var binding = new LocalProjectBinding(tenant, owner.principalId(), project, null, conversation, runId,
                    UUID.randomUUID(), "0".repeat(64), "node", 1, now);
            context = new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_EFFECT);
            var local = mock(LocalProjectRunService.class);
            when(local.prepare(eq(owner), eq(run), eq(conversation), anyList(), anyBoolean())).thenReturn(context);
            execution.configureProjectRuns(provider(local));
        } else {
            var binding = new ClientProjectBinding(tenant, owner.principalId(), project, null, conversation, runId,
                    UUID.randomUUID(), UUID.randomUUID(), "0".repeat(64), 1, now);
            context = new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_EFFECT);
            var client = mock(ClientProjectRunService.class);
            when(client.prepare(eq(owner), eq(run), eq(conversation), anyList(), isNull(), anyBoolean()))
                    .thenReturn(context);
            execution.configureClientProjectRuns(provider(client));
        }

        var snapshots = mock(ProjectRuntimeModelService.class);
        when(snapshots.prepare(eq(owner), eq(run), eq(context), anyBoolean()))
                .thenReturn(new ProjectRuntimeModelService.Prepared(model, profile, fingerprint));
        execution.configureProjectModels(snapshots);
        var result = new AgentRuntimeResult(new AgentRunResult(runId, RunStatus.SUCCEEDED,
                "完成", List.of(), now, now.plusMillis(1), ""), null);
        when(runtime.runStructured(any(), any(), any())).thenReturn(result);
        when(runtime.resumeStructured(any(), any(), any(), any())).thenReturn(result);
        when(persistence.complete(eq(owner), eq(run), any(), anyList()))
                .thenReturn(run.complete(RunStatus.SUCCEEDED, "完成", "", now.plusMillis(1)));

        assertThat(execution.runPreparedAndFinalize(owner, null, run, "测试", conversation,
                null, ignored -> {}, ignored -> {}, Supplier::get).run().status()).isEqualTo(RunStatus.SUCCEEDED);
        var decisions = new RuntimeApprovalDecisions(List.of(new RuntimeApprovalDecisions.Item(
                "call", UUID.randomUUID(), "b".repeat(64), ToolApprovalDecision.APPROVE)));
        assertThat(execution.runPreparedAndFinalize(owner, null, run, "", conversation,
                decisions, ignored -> {}, ignored -> {}, Supplier::get).run().status()).isEqualTo(RunStatus.SUCCEEDED);

        var requests = org.mockito.ArgumentCaptor.forClass(AgentRunRequest.class);
        verify(runtime).runStructured(requests.capture(), any(), any());
        verify(runtime).resumeStructured(requests.capture(), eq(decisions), any(), any());
        assertThat(requests.getAllValues()).allSatisfy(request -> {
            assertThat(request.agent()).isNull();
            assertThat(request.runId()).isEqualTo(runId);
            assertThat(request.modelConfig()).isEqualTo(model);
            assertThat(request.executionProfile()).isEqualTo(profile);
            assertThat(request.credentialFingerprint()).isEqualTo(fingerprint);
            assertThat(request.projectContext()).isEqualTo(context);
        });
        verify(snapshots).prepare(owner, run, context, false);
        verify(snapshots).prepare(owner, run, context, true);
        verifyNoInteractions(agents, agentGrants, modelRepository, skills);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T object) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(object);
        return provider;
    }
}

