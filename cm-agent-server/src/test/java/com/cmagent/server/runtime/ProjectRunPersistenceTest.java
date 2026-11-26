package com.cmagent.server.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ToolCallRepository;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.SensitiveDataRedactor;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

class ProjectRunPersistenceTest {
    @Test
    void 项目运行只在可信主体和活动数据库事务内创建() {
        var tenant = UUID.randomUUID();
        var project = UUID.randomUUID();
        var now = Instant.now();
        var principal = new PrincipalRef(tenant, "owner", "用户", Set.of());
        var conversation = new Conversation(UUID.randomUUID(), tenant, null, "新会话", "owner", now, now,
                ChatSourceKind.CLIENT_PROJECT, project);
        var runs = mock(RunRepository.class);
        var audit = mock(AuditAppender.class);
        var service = new RunPersistenceService(runs, mock(ToolCallRepository.class), audit,
                new SensitiveDataRedactor(), mock(TransactionTemplate.class));
        var runId = UUID.randomUUID();
        assertThatThrownBy(() -> service.startProject(principal, conversation, "测试", runId))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(runs, audit);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var wrongOwner = new PrincipalRef(tenant, "other", "用户", Set.of());
            assertThatThrownBy(() -> service.startProject(wrongOwner, conversation, "测试", runId))
                    .isInstanceOf(IllegalArgumentException.class);
            when(runs.saveWithWorkspaceProtocol(eq(tenant), any(), eq(ClientProjectBinding.PROTOCOL)))
                    .thenAnswer(call -> call.getArgument(1));
            var run = service.startProject(principal, conversation, "测试", runId);
            assertThat(run.agentId()).isNull();
            assertThat(run.sourceKind()).isEqualTo(ChatSourceKind.CLIENT_PROJECT);
            assertThat(run.projectId()).isEqualTo(project);
            verify(audit).append(eq(tenant), eq("owner"), eq("AGENT_RUN"), eq("RUN"),
                    eq(runId.toString()), eq("RUNNING"), anyString());
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
}
