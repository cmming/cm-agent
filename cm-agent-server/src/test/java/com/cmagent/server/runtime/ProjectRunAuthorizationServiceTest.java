package com.cmagent.server.runtime;

import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.server.store.InMemoryRuntimeCheckpointRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.crypto.KeyGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectRunAuthorizationServiceTest {
    private final UUID tenant = UUID.randomUUID(), projectId = UUID.randomUUID(), runId = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final String owner = "Owner";
    private final Instant now = Instant.parse("2026-11-21T00:00:00Z");
    private final RunRepository runs = mock(RunRepository.class);
    private final LocalProjectBindingRepository localBindings = mock(LocalProjectBindingRepository.class);
    private final LocalProjectRepository localProjects = mock(LocalProjectRepository.class);
    private final ClientProjectBindingRepository clientBindings = mock(ClientProjectBindingRepository.class);
    private final ClientProjectRepository clientProjects = mock(ClientProjectRepository.class);
    private final LocalClientDeviceRepository devices = mock(LocalClientDeviceRepository.class);
    private final InMemoryRuntimeCheckpointRepository checkpoints = new InMemoryRuntimeCheckpointRepository();
    private ProjectRunAuthorizationService service;

    @BeforeEach void setup() throws Exception {
        var key = KeyGenerator.getInstance("AES");
        key.init(256);
        service = new ProjectRunAuthorizationService(checkpoints, runs, provider(localBindings), provider(localProjects),
                provider(clientBindings), provider(clientProjects), provider(devices), new ModelCredentialCipher(key.generateKey()),
                new ObjectMapper().findAndRegisterModules(), Clock.fixed(now, ZoneOffset.UTC));
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @Test void 本机授权必须匹配冻结工具项目主体和活动运行() {
        UUID root = UUID.randomUUID();
        var binding = new LocalProjectBinding(tenant, owner, projectId, null, conversation, runId,
                root, "0".repeat(64), "node", 1, now);
        var project = new LocalProject(projectId, tenant, owner, "项目", "node", root,
                binding.rootIdentity(), LocalProject.State.ACTIVE, 1, now, now);
        var run = new RunRecord(runId, tenant, null, owner, RunKind.NORMAL, RunStatus.RUNNING,
                "", "", "", now, null, ChatSourceKind.LOCAL_PROJECT, projectId);
        var tool = LocalProjectToolCatalog.id(tenant, LocalProjectToolCatalog.Kind.READ);
        when(localBindings.run(tenant, owner, runId)).thenReturn(Optional.of(binding));
        when(localBindings.conversation(tenant, owner, conversation)).thenReturn(Optional.of(
                new LocalProjectBinding(tenant, owner, projectId, null, conversation, null,
                        root, binding.rootIdentity(), "node", 1, now)));
        when(localProjects.find(tenant, owner, projectId)).thenReturn(Optional.of(project));
        when(runs.findProjectRun(tenant, owner, ChatSourceKind.LOCAL_PROJECT, projectId, runId)).thenReturn(Optional.of(run));
        var context = new ProjectRuntimeContext(binding, Set.of(tool), OperationAuthorizationMode.ASK_ON_RISK);

        service.freeze(context, now.plusSeconds(300), false);
        assertTrue(service.isToolAllowed(tenant, owner, runId, tool));
        assertFalse(service.isToolAllowed(tenant, "Other", runId, tool));
        assertFalse(service.isToolAllowed(tenant, owner, runId, UUID.randomUUID()));
        when(localProjects.find(tenant, owner, projectId)).thenReturn(Optional.empty());
        assertFalse(service.isToolAllowed(tenant, owner, runId, tool));
    }

    @Test void 设备授权恢复不能重建或扩大冻结集合() {
        UUID device = UUID.randomUUID(), root = UUID.randomUUID();
        var binding = new ClientProjectBinding(tenant, owner, projectId, null, conversation, runId,
                device, root, "1".repeat(64), 1, now);
        var project = new ClientProject(projectId, tenant, owner, device, root, binding.rootIdentity(),
                "项目", ClientProject.State.ACTIVE, 1, now, now);
        var run = new RunRecord(runId, tenant, null, owner, RunKind.NORMAL, RunStatus.RUNNING,
                "", "", "", now, null, ChatSourceKind.CLIENT_PROJECT, projectId);
        var tool = ClientProjectToolCatalog.id(tenant, ClientProjectToolCatalog.Kind.READ);
        var extra = ClientProjectToolCatalog.id(tenant, ClientProjectToolCatalog.Kind.RUN_COMMAND);
        when(clientBindings.run(tenant, owner, runId)).thenReturn(Optional.of(binding));
        when(clientBindings.conversation(tenant, owner, conversation)).thenReturn(Optional.of(
                new ClientProjectBinding(tenant, owner, projectId, null, conversation, null,
                        device, root, binding.rootIdentity(), 1, now)));
        when(clientProjects.find(tenant, owner, projectId)).thenReturn(Optional.of(project));
        var activeDevice = mock(LocalClientDevice.class);
        when(activeDevice.tenantId()).thenReturn(tenant);
        when(activeDevice.ownerId()).thenReturn(owner);
        when(activeDevice.id()).thenReturn(device);
        when(activeDevice.state()).thenReturn(LocalClientDevice.State.ACTIVE);
        when(devices.find(tenant, owner, device)).thenReturn(Optional.of(activeDevice));
        when(runs.findProjectRun(tenant, owner, ChatSourceKind.CLIENT_PROJECT, projectId, runId)).thenReturn(Optional.of(run));
        var context = new ProjectRuntimeContext(binding, Set.of(tool), OperationAuthorizationMode.ASK_ON_EFFECT);

        assertThrows(IllegalStateException.class, () -> service.freeze(context, now.plusSeconds(300), true));
        service.freeze(context, now.plusSeconds(300), false);
        assertTrue(service.isToolAllowed(tenant, owner, runId, tool));
        assertFalse(service.isToolAllowed(tenant, owner, runId, extra));
        when(activeDevice.state()).thenReturn(LocalClientDevice.State.REVOKED);
        assertFalse(service.isToolAllowed(tenant, owner, runId, tool));
        when(activeDevice.state()).thenReturn(LocalClientDevice.State.ACTIVE);
        var expanded = new ProjectRuntimeContext(binding, Set.of(tool, extra), OperationAuthorizationMode.ASK_ON_EFFECT);
        assertThrows(IllegalStateException.class, () -> service.freeze(expanded, now.plusSeconds(300), true));
        when(clientBindings.run(tenant, owner, runId)).thenReturn(Optional.empty());
        assertFalse(service.isToolAllowed(tenant, owner, runId, tool));
    }
}
