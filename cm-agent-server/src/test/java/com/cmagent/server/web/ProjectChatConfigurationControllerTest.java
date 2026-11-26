package com.cmagent.server.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.runtime.ProjectChatConfigurationService;
import com.cmagent.server.security.JwtService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

class ProjectChatConfigurationControllerTest {
    @Test
    void 项目来源验证失败时不能读取模型选择() {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var configs = mock(ProjectChatConfigurationService.class);
        var permissions = mock(PermissionEvaluator.class);
        var controller = new ProjectChatConfigurationController(local, client, configs, permissions, mock(AuditAppender.class));
        var project = UUID.randomUUID();
        var request = new MockHttpServletRequest();
        var auth = authentication();
        when(client.project(auth, request, project)).thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> controller.get("client-projects", project, auth, request))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(configs, permissions, local);
    }

    @Test
    void 缺少项目管理权限时拒绝更换模型并写拒绝审计() {
        var local = mock(LocalProjectController.class);
        var configs = mock(ProjectChatConfigurationService.class);
        var permissions = mock(PermissionEvaluator.class);
        var audit = mock(AuditAppender.class);
        var controller = new ProjectChatConfigurationController(local, mock(ClientProjectController.class), configs, permissions, audit);
        var project = UUID.randomUUID();
        when(permissions.check(any(), eq("project:manage"))).thenReturn(AuthorizationDecision.deny("权限不足"));
        assertThatThrownBy(() -> controller.put("projects", project,
                new ProjectChatConfigurationController.Update(UUID.randomUUID(), 0), authentication(), new MockHttpServletRequest()))
                .isInstanceOf(ResponseStatusException.class);
        verify(audit).accessDenied(any(), eq("PROJECT"), eq(project.toString()), eq("project:manage"), eq("权限不足"));
        verifyNoInteractions(configs);
    }

    private static UsernamePasswordAuthenticationToken authentication() {
        var session = new JwtService.JwtSession(UUID.randomUUID(), "owner", "用户", java.util.List.of());
        return new UsernamePasswordAuthenticationToken(session, null, java.util.List.of());
    }
}
