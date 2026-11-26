package com.cmagent.server.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.Conversation;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

class ProjectChatHistoryControllerTest {
    @Test
    void 消息发送使用经项目绑定验证的会话而非客户端提交的项目() {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var chats = mock(ConversationController.class);
        var controller = new ProjectChatHistoryController(local, client, chats);
        var authentication = mock(Authentication.class);
        var request = new MockHttpServletRequest();
        var project = UUID.randomUUID();
        var conversation = UUID.randomUUID();
        var agent = UUID.randomUUID();
        var now = Instant.now();
        when(local.chatConversation(authentication, request, project, conversation)).thenReturn(
                new Conversation(conversation, UUID.randomUUID(), agent, "会话", "owner", now, now));
        var body = new ConversationController.SendMessageRequest("测试", null, null, UUID.randomUUID());
        controller.send("projects", project, conversation, body, authentication, request);
        var sent = org.mockito.ArgumentCaptor.forClass(ConversationController.SendMessageRequest.class);
        verify(chats).send(eq(agent), eq(conversation), sent.capture(), eq(authentication));
        assertThat(sent.getValue().projectId()).isEqualTo(project);
        verifyNoInteractions(client);
    }

    @Test
    void 跨项目会话被拒绝时不进入运行和审批() {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var chats = mock(ConversationController.class);
        var controller = new ProjectChatHistoryController(local, client, chats);
        var authentication = mock(Authentication.class);
        var request = new MockHttpServletRequest();
        var project = UUID.randomUUID();
        var conversation = UUID.randomUUID();
        when(client.chatConversation(authentication, request, project, conversation))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> controller.active("client-projects", project, conversation, authentication, request))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(chats, local);
    }

    @ParameterizedTest
    @EnumSource(value = ChatSourceKind.class, names = {"LOCAL_PROJECT", "CLIENT_PROJECT"})
    void 原生项目会话使用可信来源分发消息和恢复入口(ChatSourceKind sourceKind) {
        var local = mock(LocalProjectController.class);
        var client = mock(ClientProjectController.class);
        var chats = mock(ConversationController.class);
        var controller = new ProjectChatHistoryController(local, client, chats);
        var authentication = mock(Authentication.class);
        var request = new MockHttpServletRequest();
        var project = UUID.randomUUID();
        var conversation = UUID.randomUUID();
        var now = Instant.now();
        var source = new Conversation(conversation, UUID.randomUUID(), null, "会话", "owner", now, now,
                sourceKind, project);
        String kind;
        if (sourceKind == ChatSourceKind.LOCAL_PROJECT) {
            kind = "projects";
            when(local.chatConversation(authentication, request, project, conversation)).thenReturn(source);
        } else {
            kind = "client-projects";
            when(client.chatConversation(authentication, request, project, conversation)).thenReturn(source);
        }
        var body = new ConversationController.SendMessageRequest("测试消息");

        controller.send(kind, project, conversation, body, authentication, request);
        controller.stream(kind, project, conversation, body, authentication, request);
        controller.active(kind, project, conversation, authentication, request);

        verify(chats).send(eq(source), any(), eq(authentication), eq(request));
        verify(chats).stream(eq(source), any(), eq(authentication), eq(request));
        verify(chats).activeRun(source, authentication, request);
        verifyNoMoreInteractions(chats);
    }
}
