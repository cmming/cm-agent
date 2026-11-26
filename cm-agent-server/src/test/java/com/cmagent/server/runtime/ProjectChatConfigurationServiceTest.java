package com.cmagent.server.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.LocalProject;
import com.cmagent.core.repository.ClientProjectRepository;
import com.cmagent.core.repository.LocalProjectRepository;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ProjectChatConfigurationRepository;
import com.cmagent.server.audit.AuditAppender;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ProjectChatConfigurationServiceTest {
    private final ProjectChatConfigurationRepository configurations = mock(ProjectChatConfigurationRepository.class);
    private final ModelConfigRepository models = mock(ModelConfigRepository.class);
    private final AuditAppender audit = mock(AuditAppender.class);
    private final org.springframework.transaction.support.TransactionTemplate transaction = mock(org.springframework.transaction.support.TransactionTemplate.class);
    private final LocalProjectRepository projectRepository = mock(LocalProjectRepository.class);
    private final LocalProject storedProject = mock(LocalProject.class);
    private final ObjectProvider<LocalProjectRepository> localProjects = provider(projectRepository);
    private final ObjectProvider<ClientProjectRepository> clientProjects = provider(null);
    private final ProjectChatConfigurationService service = new ProjectChatConfigurationService(
            configurations, models, audit, transaction, localProjects, clientProjects);
    private final UUID tenant = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final UUID modelId = UUID.randomUUID();
    private final PrincipalRef principal = new PrincipalRef(tenant, "owner", "用户", Set.of());
    private final ProjectChatConfiguration.ProjectKind kind = ProjectChatConfiguration.ProjectKind.LOCAL;

    @org.junit.jupiter.api.BeforeEach
    void 事务内执行配置与审计() {
        when(projectRepository.lock(tenant, "owner", project)).thenReturn(Optional.of(storedProject));
        when(storedProject.state()).thenReturn(LocalProject.State.ACTIVE);
        when(transaction.execute(any())).thenAnswer(invocation -> {
            org.springframework.transaction.support.TransactionCallback<?> action = invocation.getArgument(0);
            return action.doInTransaction(mock(org.springframework.transaction.TransactionStatus.class));
        });
    }

    @Test
    void 首次选择限定认证租户和所有者并记录审计() {
        var model = mock(ModelConfig.class);
        when(model.id()).thenReturn(modelId);
        when(model.enabled()).thenReturn(true);
        when(models.findByTenantAndIdForUpdate(tenant, modelId)).thenReturn(Optional.of(model));
        var result = service.put(principal, kind, project, modelId, 0);
        assertThat(result).isEqualTo(new ProjectChatConfiguration(tenant, "owner", kind, project, modelId, 1));
        verify(configurations).insert(result);
        verify(audit).appendControlled(eq(tenant), eq("owner"), eq("PROJECT_CHAT_CONFIG_UPDATE"),
                eq("PROJECT"), eq(project.toString()), eq("SUCCEEDED"), anyString());
    }

    @Test
    void 模型不属于可信租户或已停用时拒绝保存() {
        when(models.findByTenantAndIdForUpdate(tenant, modelId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.put(principal, kind, project, modelId, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(configurations, never()).insert(any());
        verify(configurations, never()).update(any(), anyLong());
    }

    @Test
    void 过期版本不能覆盖已改变的项目选择() {
        var model = mock(ModelConfig.class);
        when(model.id()).thenReturn(modelId);
        when(model.enabled()).thenReturn(true);
        when(models.findByTenantAndIdForUpdate(tenant, modelId)).thenReturn(Optional.of(model));
        when(configurations.update(any(), eq(1L))).thenReturn(false);
        assertThatThrownBy(() -> service.put(principal, kind, project, modelId, 1))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(audit);
    }

    @Test
    void 无事务的内存模式拒绝写入避免未审计配置() {
        var withoutTransaction = new ProjectChatConfigurationService(configurations, models, audit, null, localProjects, clientProjects);
        assertThatThrownBy(() -> withoutTransaction.put(principal, kind, project, modelId, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(configurations, models, audit);
    }

    @Test
    void 内存仓储即使存在无关事务模板也不能写入() {
        var memory = new ProjectChatConfigurationService(
                new com.cmagent.server.store.InMemoryProjectChatConfigurationRepository(), models, audit, transaction,
                localProjects, clientProjects);
        assertThatThrownBy(() -> memory.put(principal, kind, project, modelId, 0))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verifyNoInteractions(models, audit);
        verify(transaction, never()).execute(any());
    }

    @Test
    void 归档项目在锁内拒绝更新模型配置() {
        when(storedProject.state()).thenReturn(LocalProject.State.ARCHIVED);

        assertThatThrownBy(() -> service.put(principal, kind, project, modelId, 0))
                .isInstanceOfSatisfying(RunControlException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(failure.getReason()).contains("项目已归档");
                });
        verifyNoInteractions(models, audit, configurations);
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        var provider = (ObjectProvider<T>) mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @Test
    void 审计失败向事务边界抛出而非伪装成功() {
        var model = mock(ModelConfig.class);
        when(model.id()).thenReturn(modelId);
        when(model.enabled()).thenReturn(true);
        when(models.findByTenantAndIdForUpdate(tenant, modelId)).thenReturn(Optional.of(model));
        doThrow(new IllegalStateException("审计不可用")).when(audit).appendControlled(any(), anyString(), anyString(),
                anyString(), anyString(), anyString(), anyString());
        assertThatThrownBy(() -> service.put(principal, kind, project, modelId, 0))
                .isInstanceOf(IllegalStateException.class).hasMessage("审计不可用");
    }
}
