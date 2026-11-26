package com.cmagent.server.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.server.audit.AuditAppender;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class WorkspaceImportNativeProjectTest {
    @Test
    void 空智能体运行只能通过认证主体的唯一项目来源解析() {
        var tenant = UUID.randomUUID();
        var project = UUID.randomUUID();
        var runId = UUID.randomUUID();
        var principal = new PrincipalRef(tenant, "owner", "用户", Set.of());
        var runs = mock(RunRepository.class);
        var local = mock(LocalProjectBindingRepository.class);
        var client = mock(ClientProjectBindingRepository.class);
        @SuppressWarnings("unchecked") ObjectProvider<LocalProjectBindingRepository> localProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked") ObjectProvider<ClientProjectBindingRepository> clientProvider = mock(ObjectProvider.class);
        when(localProvider.getIfAvailable()).thenReturn(local);
        when(clientProvider.getIfAvailable()).thenReturn(client);
        var access = new WorkspaceImportAccess(mock(WorkspaceSelectionRepository.class),
                mock(ConversationRepository.class), runs, mock(AuditAppender.class));
        access.configureNativeBindings(localProvider, clientProvider);
        var localBinding = new LocalProjectBinding(tenant, "owner", project, null, UUID.randomUUID(), runId,
                UUID.randomUUID(), "a".repeat(64), "node", 1, Instant.now());
        var run = new RunRecord(runId, tenant, null, "owner", RunKind.NORMAL, RunStatus.RUNNING,
                "", "", "", Instant.now(), null, ChatSourceKind.LOCAL_PROJECT, project);
        when(local.run(tenant, "owner", runId)).thenReturn(Optional.of(localBinding));
        when(runs.findProjectRun(tenant, "owner", ChatSourceKind.LOCAL_PROJECT, project, runId)).thenReturn(Optional.of(run));
        assertThat(access.nativeRun(principal, runId)).isEqualTo(run);

        var other = new PrincipalRef(tenant, "other", "用户", Set.of());
        assertThat(access.nativeRun(other, runId)).isNull();
        verify(runs, never()).findProjectRun(eq(tenant), eq("other"), any(), any(), any());

        var clientBinding = new ClientProjectBinding(tenant, "owner", project, null, UUID.randomUUID(), runId,
                UUID.randomUUID(), UUID.randomUUID(), "a".repeat(64), 1, Instant.now());
        when(client.run(tenant, "owner", runId)).thenReturn(Optional.of(clientBinding));
        assertThat(access.nativeRun(principal, runId)).isNull();
    }
}
