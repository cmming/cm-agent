package com.cmagent.server.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.ClientProjectBinding;
import com.cmagent.core.domain.ClientProjectRunOwnership;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.ClientProjectBindingRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.persistence.JdbcClientProjectRunOwnershipRepository;
import com.cmagent.persistence.JdbcClientProjectRunRecoveryRepository;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.ClientProjectProperties;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionTemplate;

class ClientProjectRunRecoveryServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-11T00:00:00Z");

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 过期代次先接管再等设备确认后才收口且保留未知任务(boolean projectOwned) {
        var ownership = mock(JdbcClientProjectRunOwnershipRepository.class);
        var recovery = mock(JdbcClientProjectRunRecoveryRepository.class);
        var bindings = mock(ClientProjectBindingRepository.class);
        var runs = mock(RunRepository.class);
        var transaction = mock(TransactionTemplate.class);
        var approvals = mock(ToolApprovalService.class);
        var audit = mock(AuditAppender.class);
        var diagnostics = mock(ErrorDiagnosticLogger.class);
        var identity = new ClientProjectRuntimeIdentity(UUID.randomUUID());
        var tenant = UUID.randomUUID();
        var owner = "owner";
        var runId = UUID.randomUUID();
        var old = new ClientProjectRunOwnership(tenant, runId, owner, UUID.randomUUID(), 1,
                ClientProjectRunOwnership.Phase.EXECUTING, NOW.minusSeconds(1));
        var recovering = new ClientProjectRunOwnership(tenant, runId, owner, identity.instanceId(), 2,
                ClientProjectRunOwnership.Phase.RECOVERING, NOW.plusSeconds(30));
        var expired = new JdbcClientProjectRunRecoveryRepository.Candidate(tenant, owner, runId,
                old.instanceId(), 1, old.phase());
        var acknowledged = new JdbcClientProjectRunRecoveryRepository.Candidate(tenant, owner, runId,
                identity.instanceId(), 2, recovering.phase());
        when(recovery.findExpired(any(Integer.class))).thenReturn(List.of(expired));
        when(recovery.findAcknowledgedRecovering(identity.instanceId(), 100)).thenReturn(List.of(acknowledged));
        when(ownership.takeOverForRecovery(tenant, owner, runId, 1, identity.instanceId(), Duration.ofSeconds(30)))
                .thenReturn(Optional.of(recovering));
        when(ownership.lockRecovery(tenant, owner, runId, identity.instanceId(), 2))
                .thenReturn(Optional.of(recovering));
        var binding = mock(ClientProjectBinding.class);
        when(binding.protocol()).thenReturn(ClientProjectBinding.PROTOCOL);
        UUID agentId = projectOwned ? null : UUID.randomUUID();
        var projectId = UUID.randomUUID();
        var conversationId = UUID.randomUUID();
        when(binding.agentId()).thenReturn(agentId);
        when(binding.projectId()).thenReturn(projectId);
        when(binding.conversationId()).thenReturn(conversationId);
        when(bindings.run(tenant, owner, runId)).thenReturn(Optional.of(binding));
        var run = mock(RunRecord.class);
        when(run.id()).thenReturn(runId);
        when(run.tenantId()).thenReturn(tenant);
        when(run.agentId()).thenReturn(agentId);
        when(run.principalId()).thenReturn(owner);
        when(run.status()).thenReturn(projectOwned ? RunStatus.WAITING_APPROVAL : RunStatus.RUNNING);
        if (projectOwned) {
            when(runs.findProjectRun(tenant, owner, ChatSourceKind.CLIENT_PROJECT, projectId, runId))
                    .thenReturn(Optional.of(run));
        } else {
            when(runs.findByTenantAndAgentAndId(tenant, agentId, runId)).thenReturn(Optional.of(run));
        }
        when(runs.failClientProjectRecovered(run, NOW)).thenReturn(true);
        when(ownership.closeCurrent(tenant, owner, runId, identity.instanceId())).thenReturn(true);
        doAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>) call.getArgument(0))
                .doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)))
                .when(transaction).execute(any());
        var properties = new ClientProjectProperties();
        properties.setOwnershipLease(Duration.ofSeconds(30));
        properties.setRecoveryScanInterval(Duration.ofSeconds(5));
        var service = new ClientProjectRunRecoveryService(ownership, recovery, bindings, runs, identity,
                transaction, () -> approvals, audit, diagnostics, Clock.fixed(NOW, ZoneOffset.UTC), properties);

        service.maintain();

        verify(recovery).renewInstance(identity.instanceId(), Duration.ofSeconds(30));
        verify(ownership).takeOverForRecovery(tenant, owner, runId, 1, identity.instanceId(),
                Duration.ofSeconds(30));
        if (projectOwned) {
            verify(runs).findProjectRun(tenant, owner, ChatSourceKind.CLIENT_PROJECT, projectId, runId);
            verify(runs, org.mockito.Mockito.never()).findByTenantAndAgentAndId(any(), any(), any());
        }
        var actor = new PrincipalRef(tenant, "system:client-project-recovery",
                "设备项目恢复任务", Set.of());
        var order = inOrder(ownership, approvals, runs);
        order.verify(ownership).lockRecovery(tenant, owner, runId, identity.instanceId(), 2);
        order.verify(approvals).cancelWaiting(actor, run, conversationId);
        order.verify(runs).failClientProjectRecovered(run, NOW);
        order.verify(ownership).closeCurrent(tenant, owner, runId, identity.instanceId());
        verify(audit).appendControlled(tenant, "system:client-project-recovery",
                "CLIENT_PROJECT_RUN_RECOVERY_ACK", "CLIENT_PROJECT_RUN", runId.toString(),
                "FAILED", "epoch=2");
        verifyNoInteractions(diagnostics);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void 恢复代次和失去执行归属的实例均不能继续审批(boolean recovering) {
        var ownership = mock(JdbcClientProjectRunOwnershipRepository.class);
        var runs = mock(RunRepository.class);
        var identity = new ClientProjectRuntimeIdentity(UUID.randomUUID());
        var run = mock(RunRecord.class);
        UUID tenant = UUID.randomUUID(), agent = UUID.randomUUID(), runId = UUID.randomUUID();
        when(run.tenantId()).thenReturn(tenant);
        when(run.agentId()).thenReturn(agent);
        when(run.id()).thenReturn(runId);
        when(run.principalId()).thenReturn("owner");
        when(runs.workspaceProtocol(tenant, agent, runId)).thenReturn(ClientProjectBinding.PROTOCOL);
        when(ownership.lockCurrentForInstance(tenant, "owner", runId, identity.instanceId()))
                .thenReturn(recovering ? Optional.of(new ClientProjectRunOwnership(tenant, runId,
                        "owner", identity.instanceId(), 2, ClientProjectRunOwnership.Phase.RECOVERING,
                        NOW.plusSeconds(30))) : Optional.empty());
        var properties = new ClientProjectProperties();
        properties.setOwnershipLease(Duration.ofSeconds(30));
        properties.setRecoveryScanInterval(Duration.ofSeconds(5));
        var service = new ClientProjectRunRecoveryService(ownership,
                mock(JdbcClientProjectRunRecoveryRepository.class), mock(ClientProjectBindingRepository.class),
                runs, identity, mock(TransactionTemplate.class), () -> mock(ToolApprovalService.class),
                mock(AuditAppender.class), mock(ErrorDiagnosticLogger.class),
                Clock.fixed(NOW, ZoneOffset.UTC), properties);

        org.springframework.transaction.support.TransactionSynchronizationManager
                .setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.requireCurrentOwnership(run))
                    .isInstanceOfSatisfying(RunControlException.class, failure -> {
                        assertThat(failure.getStatusCode().value()).isEqualTo(409);
                        assertThat(failure.errorCode()).isEqualTo(ApiErrorCode.RUN_CONTROL_UNAVAILABLE);
                        assertThat(failure.getReason()).contains("请刷新核对状态", "等待设备确认恢复");
                    });
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager
                    .setActualTransactionActive(false);
        }
    }
}
