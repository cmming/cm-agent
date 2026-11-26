package com.cmagent.server.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.server.config.AgentScopeRuntimeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ProjectRuntimeModelServiceTest {
    @Test
    void 恢复只接受首发冻结的模型凭据和项目配置() {
        UUID tenant = UUID.randomUUID(), project = UUID.randomUUID(), runId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID(), modelId = UUID.randomUUID();
        var principal = new PrincipalRef(tenant, "owner", "用户", Set.of());
        var run = new RunRecord(runId, tenant, null, "owner", RunKind.NORMAL, RunStatus.RUNNING,
                "", "", "", Instant.now(), null, ChatSourceKind.LOCAL_PROJECT, project);
        var binding = new LocalProjectBinding(tenant, "owner", project, null, conversationId, runId,
                UUID.randomUUID(), "a".repeat(64), "node", 1, Instant.now());
        var context = new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
        var configurations = mock(ProjectChatConfigurationRepository.class);
        var models = mock(ModelConfigRepository.class);
        var checkpoints = mock(RuntimeCheckpointRepository.class);
        var runs = mock(RunRepository.class);
        var local = mock(LocalProjectRepository.class);
        @SuppressWarnings("unchecked") ObjectProvider<LocalProjectRepository> localProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked") ObjectProvider<ClientProjectRepository> clientProvider = mock(ObjectProvider.class);
        var authorizations = mock(ProjectRunAuthorizationService.class);
        var transaction = mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(call -> ((TransactionCallback<?>) call.getArgument(0))
                .doInTransaction(mock(TransactionStatus.class)));
        when(localProvider.getIfAvailable()).thenReturn(local);
        when(local.lock(tenant, "owner", project)).thenReturn(Optional.of(mock(LocalProject.class)));
        when(runs.findProjectRun(tenant, "owner", ChatSourceKind.LOCAL_PROJECT, project, runId)).thenReturn(Optional.of(run));
        var config = new ProjectChatConfiguration(tenant, "owner", ProjectChatConfiguration.ProjectKind.LOCAL, project, modelId, 1);
        when(configurations.find(tenant, "owner", ProjectChatConfiguration.ProjectKind.LOCAL, project)).thenReturn(Optional.of(config));
        var model = new ModelConfig(modelId, tenant, ModelProviderType.OPENAI_COMPATIBLE, "模型", "https://example.test", "model", true);
        when(models.findByTenantAndIdForUpdate(tenant, modelId)).thenReturn(Optional.of(model));
        when(models.findEncryptedApiKeyByTenantAndId(tenant, modelId)).thenReturn(Optional.of("密文版本一"));
        var row = new AtomicReference<RuntimeCheckpoint>();
        when(checkpoints.find(eq(tenant), anyString(), eq(runId.toString()), anyString()))
                .thenAnswer(call -> Optional.ofNullable(row.get()));
        when(checkpoints.save(any())).thenAnswer(call -> { row.set(call.getArgument(0)); return row.get(); });
        var cipher = new ModelCredentialCipher(new SecretKeySpec(new byte[32], "AES"));
        var service = new ProjectRuntimeModelService(configurations, models, checkpoints, runs, localProvider,
                clientProvider, authorizations, cipher, new ObjectMapper().findAndRegisterModules(),
                new AgentScopeRuntimeProperties(), transaction);

        var first = service.prepare(principal, run, context, false);
        assertThat(first.profile().modelConfigId()).isEqualTo(modelId);
        assertThat(first.model()).isEqualTo(model);
        assertThat(row.get().encryptedPayload()).doesNotContain("密文版本一", "example.test");
        assertThat(service.prepare(principal, run, context, true)).isEqualTo(first);
        verify(authorizations).freeze(eq(context), any(), eq(false));
        verify(authorizations).freeze(eq(context), any(), eq(true));

        when(runs.findProjectRun(tenant, "owner", ChatSourceKind.LOCAL_PROJECT, project, runId))
                .thenReturn(Optional.of(run.waitForApproval()));
        var approvalDeadline = Instant.now().plusSeconds(1200);
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.retainForApproval(run, approvalDeadline);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        assertThat(row.get().expiresAt()).isEqualTo(approvalDeadline);

        when(models.findEncryptedApiKeyByTenantAndId(tenant, modelId)).thenReturn(Optional.of("密文版本二"));
        assertThatThrownBy(() -> service.prepare(principal, run, context, true))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("项目模型配置已变化");
        verify(authorizations, times(2)).freeze(any(), any(), anyBoolean());
    }
}
