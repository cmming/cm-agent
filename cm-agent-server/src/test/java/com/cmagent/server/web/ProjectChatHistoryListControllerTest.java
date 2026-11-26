package com.cmagent.server.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.Conversation;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

class ProjectChatHistoryListControllerTest {
    @Test
    void 原生项目会话创建仅使用已认证项目入口和请求编号() {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var controller = new ProjectChatHistoryListController(local, client);
        var project = UUID.randomUUID();
        var requestId = UUID.randomUUID();
        var conversationId = UUID.randomUUID();
        var auth = mock(Authentication.class);
        var request = new MockHttpServletRequest();
        var now = Instant.now();
        when(local.createProjectChat(auth, request, project, requestId)).thenReturn(new Conversation(conversationId,
                UUID.randomUUID(), null, "新会话", "owner", now, now, ChatSourceKind.LOCAL_PROJECT, project));
        var result = controller.create("projects", project, new ProjectChatHistoryListController.Create(requestId), auth, request);
        assertThat(result.id()).isEqualTo(conversationId);
        assertThat(result.projectId()).isEqualTo(project);
        verifyNoInteractions(client);
    }

    @Test
    void 设备项目来源拒绝时不回退本机创建() {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var controller = new ProjectChatHistoryListController(local, client);
        var project = UUID.randomUUID();
        var requestId = UUID.randomUUID();
        var auth = mock(Authentication.class);
        var request = new MockHttpServletRequest();
        when(client.createProjectChat(auth, request, project, requestId))
                .thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> controller.create("client-projects", project,
                new ProjectChatHistoryListController.Create(requestId), auth, request)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(local);
    }
}
