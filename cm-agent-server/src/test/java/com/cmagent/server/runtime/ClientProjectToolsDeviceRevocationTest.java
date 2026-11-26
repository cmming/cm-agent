package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.core.runtime.ToolInvocationRequest;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.ClientProjectProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ClientProjectToolsDeviceRevocationTest {
    @Test void 已撤销或归属不符的设备不能读取本轮已冻结正文() {
        var tenant = UUID.randomUUID();
        var projectId = UUID.randomUUID();
        var deviceId = UUID.randomUUID();
        var rootId = UUID.randomUUID();
        var conversationId = UUID.randomUUID();
        var runId = UUID.randomUUID();
        var now = Instant.parse("2026-11-21T00:00:00Z");
        var principal = new PrincipalRef(tenant, "Owner", "测试", Set.of("project:read"));
        var binding = new ClientProjectBinding(tenant, "Owner", projectId, null, conversationId,
                runId, deviceId, rootId, "1".repeat(64), 1, now);
        var project = new ClientProject(projectId, tenant, "Owner", deviceId, rootId,
                binding.rootIdentity(), "项目", ClientProject.State.ACTIVE, 1, now, now);
        var run = new RunRecord(runId, tenant, null, "Owner", RunKind.NORMAL, RunStatus.RUNNING,
                "", "", "", now, null, ChatSourceKind.CLIENT_PROJECT, projectId);
        var toolId = ClientProjectToolCatalog.id(tenant, ClientProjectToolCatalog.Kind.READ);
        var tool = new ToolDefinition(toolId, tenant, "client_project_read_file", "读取", ToolType.LOCAL,
                "{}", ToolRiskLevel.LOW, true, "", "system", "system");
        var request = new ToolInvocationRequest(tenant, null, principal, runId, "call", toolId,
                tool.name(), "{\"path\":\"a.txt\"}");
        var runs = mock(RunRepository.class);
        var bindings = mock(ClientProjectBindingRepository.class);
        var projects = mock(ClientProjectRepository.class);
        var devices = mock(LocalClientDeviceRepository.class);
        var permissions = mock(PermissionEvaluator.class);
        var catalog = mock(ClientProjectToolCatalog.class);
        var snapshots = mock(ClientProjectReadSnapshots.class);
        var device = mock(LocalClientDevice.class);
        when(permissions.check(principal, "project:read")).thenReturn(AuthorizationDecision.allow());
        when(bindings.run(tenant, "Owner", runId)).thenReturn(Optional.of(binding));
        when(runs.findProjectRun(tenant, "Owner", ChatSourceKind.CLIENT_PROJECT, projectId, runId)).thenReturn(Optional.of(run));
        when(projects.find(tenant, "Owner", projectId)).thenReturn(Optional.of(project));
        when(catalog.valid(tool)).thenReturn(true);
        when(devices.find(tenant, "Owner", deviceId)).thenReturn(Optional.of(device));
        when(device.tenantId()).thenReturn(tenant);
        when(device.ownerId()).thenReturn("Owner");
        when(device.id()).thenReturn(deviceId);
        when(device.state()).thenReturn(LocalClientDevice.State.ACTIVE);
        when(snapshots.read(eq(principal), eq(binding), eq("a.txt"), eq(0), eq(65536), isNull()))
                .thenReturn(new ClientProjectReadSnapshots.ReadPage("a.txt", "0".repeat(64), 4, 0, 4, false, false, "正文"));
        var tools = new ClientProjectTools(runs, projects, bindings, mock(ClientProjectOperationRepository.class),
                mock(ClientProjectCommandService.class), mock(ToolApprovalRepository.class),
                mock(ClientProjectTaskRepository.class), catalog, mock(ClientProjectService.class), permissions,
                mock(AuditAppender.class), new ObjectMapper(), new ClientProjectProperties(),
                Clock.fixed(now, ZoneOffset.UTC), snapshots, devices);

        assertTrue(tools.invoke(request, tool).success());
        clearInvocations(snapshots);
        when(device.state()).thenReturn(LocalClientDevice.State.REVOKED);
        assertFalse(tools.invoke(request, tool).authorized());
        verifyNoInteractions(snapshots);
        when(device.state()).thenReturn(LocalClientDevice.State.ACTIVE);
        when(device.ownerId()).thenReturn("Other");
        assertFalse(tools.invoke(request, tool).authorized());
        verifyNoInteractions(snapshots);
        when(device.ownerId()).thenReturn("Owner");
        when(device.state()).thenReturn(LocalClientDevice.State.ACTIVE, LocalClientDevice.State.REVOKED);
        assertFalse(tools.invoke(request, tool).authorized());
    }
}
