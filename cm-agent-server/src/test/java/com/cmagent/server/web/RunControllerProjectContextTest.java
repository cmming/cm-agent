package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ClientProject;
import com.cmagent.core.domain.ClientProjectBinding;
import com.cmagent.core.domain.LocalProject;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.ClientProjectBindingRepository;
import com.cmagent.core.repository.ClientProjectRepository;
import com.cmagent.core.repository.LocalProjectBindingRepository;
import com.cmagent.core.repository.LocalProjectRepository;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.runtime.RunExecutionService;
import com.cmagent.server.runtime.RunPersistenceService;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.service.SkillLoadQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunControllerProjectContextTest {

    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID AGENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID RUN_ID = UUID.fromString("00000000-0000-4000-8000-000000000003");
    private static final UUID CONVERSATION_ID = UUID.fromString("00000000-0000-4000-8000-000000000004");
    private static final UUID PROJECT_ID = UUID.fromString("00000000-0000-4000-8000-000000000005");
    private static final UUID DEVICE_ID = UUID.fromString("00000000-0000-4000-8000-000000000006");
    private static final Instant NOW = Instant.parse("2026-12-01T02:00:00Z");

    @Test
    void 拥有项目查看权限的原主体读取本机项目运行详情时返回安全项目元数据() {
        var harness = createHarness(Set.of("agent:read", "project:read"));
        UUID rootBindingId = UUID.randomUUID();
        var binding = new LocalProjectBinding(
                TENANT_ID, "owner-1", PROJECT_ID, AGENT_ID, CONVERSATION_ID, RUN_ID,
                rootBindingId, "a".repeat(64), "node-a", 1L, NOW
        );
        var project = new LocalProject(
                PROJECT_ID, TENANT_ID, "owner-1", "演示项目", "node-a",
                rootBindingId, "a".repeat(64), LocalProject.State.ACTIVE, 1L, NOW, NOW
        );
        when(harness.localBindings.run(TENANT_ID, "owner-1", RUN_ID)).thenReturn(Optional.of(binding));
        when(harness.localProjects.find(TENANT_ID, "owner-1", PROJECT_ID)).thenReturn(Optional.of(project));

        RunController.RunDetailResponse response = harness.controller.get(AGENT_ID, RUN_ID, harness.auth);

        assertThat(response.projectContext()).isEqualTo(
                new RunController.ProjectRunContext("local", PROJECT_ID, "演示项目", "ACTIVE")
        );
    }

    @Test
    void 拥有项目查看权限的原主体读取配对设备项目运行详情时返回设备项目元数据() {
        var harness = createHarness(Set.of("agent:read", "project:read"));
        var binding = new ClientProjectBinding(
                TENANT_ID, "owner-1", PROJECT_ID, AGENT_ID, CONVERSATION_ID, RUN_ID,
                DEVICE_ID, UUID.randomUUID(), "b".repeat(64), 2L, NOW
        );
        var project = new ClientProject(
                PROJECT_ID, TENANT_ID, "owner-1", DEVICE_ID, UUID.randomUUID(), "b".repeat(64),
                "远端项目", ClientProject.State.ARCHIVED, 2L, NOW, NOW
        );
        when(harness.localBindings.run(TENANT_ID, "owner-1", RUN_ID)).thenReturn(Optional.empty());
        when(harness.clientBindings.run(TENANT_ID, "owner-1", RUN_ID)).thenReturn(Optional.of(binding));
        when(harness.clientProjects.find(TENANT_ID, "owner-1", PROJECT_ID)).thenReturn(Optional.of(project));

        RunController.RunDetailResponse response = harness.controller.get(AGENT_ID, RUN_ID, harness.auth);

        assertThat(response.projectContext()).isEqualTo(
                new RunController.ProjectRunContext("client", PROJECT_ID, "远端项目", "ARCHIVED")
        );
    }

    @Test
    void 缺少projectRead权限或非原主体时不返回项目元数据() {
        var noPerm = createHarness(Set.of("agent:read"));
        RunController.RunDetailResponse responseWithoutPerm = noPerm.controller.get(AGENT_ID, RUN_ID, noPerm.auth);
        assertThat(responseWithoutPerm.projectContext()).isNull();

        var otherOwner = createHarness(Set.of("agent:read", "project:read"), "owner-2");
        when(otherOwner.localBindings.run(TENANT_ID, "owner-2", RUN_ID)).thenReturn(Optional.empty());
        when(otherOwner.clientBindings.run(TENANT_ID, "owner-2", RUN_ID)).thenReturn(Optional.empty());
        RunController.RunDetailResponse responseOtherOwner = otherOwner.controller.get(AGENT_ID, RUN_ID, otherOwner.auth);
        assertThat(responseOtherOwner.projectContext()).isNull();
    }

    private Harness createHarness(Set<String> permissions) {
        return createHarness(permissions, "owner-1");
    }

    private Harness createHarness(Set<String> permissions, String principalId) {
        RunExecutionService execution = mock(RunExecutionService.class);
        RunPersistenceService persistence = mock(RunPersistenceService.class);
        PermissionEvaluator evaluator = (principal, perm) -> principal.permissions().contains(perm)
                ? AuthorizationDecision.allow()
                : AuthorizationDecision.deny("缺少权限：" + perm);
        AuditAppender audit = mock(AuditAppender.class);
        ErrorDiagnosticLogger diagnostic = mock(ErrorDiagnosticLogger.class);
        SkillLoadQueryService skillLoads = mock(SkillLoadQueryService.class);

        RunRecord run = new RunRecord(
                RUN_ID, TENANT_ID, AGENT_ID, principalId, RunStatus.SUCCEEDED,
                "输入", "输出", "", NOW, NOW
        );
        PrincipalRef principal = new PrincipalRef(TENANT_ID, principalId, "测试用户", permissions);
        when(persistence.findDetail(principal, AGENT_ID, RUN_ID))
                .thenReturn(new RunPersistenceService.RunDetail(run, List.of()));

        RunController controller = new RunController(
                execution, persistence, evaluator, audit, new SyncTaskExecutor(), diagnostic, skillLoads
        );
        LocalProjectBindingRepository localBindings = mock(LocalProjectBindingRepository.class);
        LocalProjectRepository localProjects = mock(LocalProjectRepository.class);
        ClientProjectBindingRepository clientBindings = mock(ClientProjectBindingRepository.class);
        ClientProjectRepository clientProjects = mock(ClientProjectRepository.class);
        controller.configureProjectBindings(
                providerOf(localBindings), providerOf(localProjects),
                providerOf(clientBindings), providerOf(clientProjects)
        );
        Authentication auth = new UsernamePasswordAuthenticationToken(
                new JwtService.JwtSession(TENANT_ID, principalId, "测试用户", List.copyOf(permissions)),
                null,
                List.of()
        );
        return new Harness(controller, auth, localBindings, localProjects, clientBindings, clientProjects);
    }

    private static <T> ObjectProvider<T> providerOf(T instance) {
        return new ObjectProvider<>() {
            @Override public T getObject() { return instance; }
            @Override public T getObject(Object... args) { return instance; }
            @Override public T getIfAvailable() { return instance; }
            @Override public T getIfUnique() { return instance; }
        };
    }

    private record Harness(
            RunController controller,
            Authentication auth,
            LocalProjectBindingRepository localBindings,
            LocalProjectRepository localProjects,
            ClientProjectBindingRepository clientBindings,
            ClientProjectRepository clientProjects
    ) { }
}
