package com.cmagent.server.web;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.LocalProjectProperties;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.runtime.*;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.security.SensitiveDataRedactor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.TaskExecutor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = ProjectChatHistoryHttpBoundaryTest.Application.class,
        properties = {"spring.flyway.enabled=false", "spring.main.banner-mode=off"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ProjectChatHistoryHttpBoundaryTest {
    @Autowired MockMvc mvc;
    @Autowired LocalProjectProperties policy;
    @Autowired LocalProjectRequestBoundary boundary;
    @Autowired LocalProjectAccessService access;
    @Autowired LocalProjectService local;
    @Autowired ClientProjectController client;
    @MockitoBean ConversationService conversations;
    @Autowired PermissionEvaluator permissions;
    @Autowired AuditAppender audit;
    @MockitoBean ToolApprovalService approvals;
    @Autowired TaskExecutor executor;

    private final UUID tenant = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private final UUID conversation = UUID.randomUUID();
    private final UUID agent = UUID.randomUUID();

    @BeforeEach
    void setup() {
        reset(boundary, access, local, client, conversations, permissions, audit, approvals, executor);
        policy.setEnabled(true);
        when(boundary.permits(any())).thenReturn(true);
        when(access.reject(any(), any(), anyString(), anyInt(), anyString())).thenAnswer(call ->
                new LocalProjectAccessException(call.getArgument(2), "boundary-error", call.getArgument(3), call.getArgument(4)));
        when(permissions.check(any(), anyString())).thenAnswer(call -> {
            PrincipalRef principal = call.getArgument(0);
            return principal.permissions().contains(call.getArgument(1))
                    ? AuthorizationDecision.allow() : AuthorizationDecision.deny("权限不足");
        });
    }

    @Test
    void 未认证和不可信本机来源均在会话服务前拒绝() throws Exception {
        String path = path("projects", project, conversation);
        mvc.perform(get(path)).andExpect(status().isForbidden());
        verifyNoInteractions(local, conversations);

        when(boundary.permits(any())).thenReturn(false);
        mvc.perform(get(path).with(auth(tenant, "owner", "agent:read")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("PROJECT_LOCAL_REQUEST_REQUIRED"))
                .andExpect(jsonPath("$.errorId").value("boundary-error"));
        verify(access).reject(any(), eq(project), eq("PROJECT_LOCAL_REQUEST_REQUIRED"), eq(403), anyString());
        verifyNoInteractions(local, conversations);
    }

    @Test
    void 会话读取先校验项目绑定再校验运行权限并审计拒绝() throws Exception {
        when(local.conversation(any(), eq(project), eq(conversation))).thenReturn(source());
        mvc.perform(get(path("projects", project, conversation)).with(auth(tenant, "owner", "project:read")))
                .andExpect(status().isForbidden());
        verify(audit).accessDenied(argThat(principal -> principal.tenantId().equals(tenant)
                        && principal.principalId().equals("owner")), eq("CONVERSATION"), eq(conversation.toString()),
                eq("agent:read"), eq("权限不足"));
        verifyNoInteractions(conversations);
    }

    @Test
    void 路由项目和认证主体被传给来源校验失败不进入消息服务() throws Exception {
        UUID otherTenant = UUID.randomUUID();
        UUID otherProject = UUID.randomUUID();
        when(local.conversation(any(), any(), any())).thenThrow(
                new LocalProjectAccessException("PROJECT_RESOURCE_NOT_FOUND", "same-error", 404, "项目会话不存在或不可访问"));
        mvc.perform(get(path("projects", otherProject, conversation)).with(auth(otherTenant, "other", "agent:read")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("PROJECT_RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.errorId").value("same-error"));
        verify(local).conversation(argThat(principal -> principal.tenantId().equals(otherTenant)
                && principal.principalId().equals("other")), eq(otherProject), eq(conversation));
        verifyNoInteractions(conversations);
    }

    @Test
    void 设备来源校验拒绝时不能读取消息() throws Exception {
        when(client.chatConversation(any(), any(), eq(project), eq(conversation)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "设备来源无效"));
        mvc.perform(get(path("client-projects", project, conversation)).with(auth(tenant, "owner", "agent:read"))
                        .header("X-CM-Agent-Device-Action", "invalid"))
                .andExpect(status().isForbidden());
        verify(client).chatConversation(any(), argThat(request -> "invalid".equals(request.getHeader("X-CM-Agent-Device-Action"))),
                eq(project), eq(conversation));
        verifyNoInteractions(local, conversations);
    }

    @Test
    void 来源及权限均通过才按可信绑定读取消息() throws Exception {
        when(local.conversation(any(), eq(project), eq(conversation))).thenReturn(source());
        when(conversations.messages(any(), eq(agent), eq(conversation), any())).thenReturn(List.of());
        when(conversations.runStatuses(any(), eq(agent), any())).thenReturn(Map.of());
        mvc.perform(get(path("projects", project, conversation)).with(auth(tenant, "owner", "project:read", "agent:read")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isArray());
        verify(conversations).messages(argThat(principal -> principal.tenantId().equals(tenant)
                && principal.principalId().equals("owner")), eq(agent), eq(conversation), any());
    }

    @Test
    void 设备项目来源不匹配时所有历史操作都不能进入会话或审批服务() throws Exception {
        UUID run = UUID.randomUUID();
        UUID approval = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        String base = "/api/client-projects/" + project + "/chat/conversations/" + conversation;
        String decision = "{\"expectedVersion\":0,\"decisions\":[{\"itemId\":\"" + item
                + "\",\"decision\":\"APPROVE\"}]}";
        when(client.chatConversation(any(), any(), eq(project), eq(conversation)))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "项目会话不存在或不可访问"));

        List<MockHttpServletRequestBuilder> requests = List.of(
                get(base + "/messages"), get(base + "/active-run"), get(base + "/runs/" + run),
                get(base + "/runs/" + run + "/authorization-mode"), get(base + "/approvals"),
                get(base + "/approvals/history"), get(base + "/approvals/" + approval),
                post(base + "/messages").contentType(MediaType.APPLICATION_JSON).content("{\"input\":\"测试\"}"),
                post(base + "/messages/stream").contentType(MediaType.APPLICATION_JSON).content("{\"input\":\"测试\"}"),
                post(base + "/runs/" + run + "/cancel"),
                post(base + "/approvals/" + approval + "/decision/stream")
                        .contentType(MediaType.APPLICATION_JSON).content(decision));
        for (MockHttpServletRequestBuilder request : requests) {
            mvc.perform(request.with(auth(tenant, "owner", "agent:read", "agent:run", "agent:approve")))
                    .andExpect(status().isNotFound());
        }
        verifyNoInteractions(local, conversations, approvals);
    }

    @Test
    void 历史会话发送和审批分别要求运行及审批权限并记录拒绝() throws Exception {
        UUID approval = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        String base = "/api/projects/" + project + "/chat/conversations/" + conversation;
        when(local.conversation(any(), eq(project), eq(conversation))).thenReturn(source());

        mvc.perform(post(base + "/messages").with(auth(tenant, "owner", "agent:read"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"input\":\"测试\"}"))
                .andExpect(status().isForbidden());
        verify(audit).accessDenied(any(), eq("CONVERSATION"), eq(conversation.toString()),
                eq("agent:run"), eq("权限不足"));

        String decision = "{\"expectedVersion\":0,\"decisions\":[{\"itemId\":\"" + item
                + "\",\"decision\":\"APPROVE\"}]}";
        mvc.perform(post(base + "/approvals/" + approval + "/decision/stream")
                        .with(auth(tenant, "owner", "agent:read", "agent:run"))
                        .contentType(MediaType.APPLICATION_JSON).content(decision))
                .andExpect(status().isForbidden());
        verify(audit).accessDenied(any(), eq("TOOL_APPROVAL"), eq(approval.toString()),
                eq("agent:approve"), eq("权限不足"));
        verifyNoInteractions(conversations, approvals);
    }

    @ParameterizedTest
    @ValueSource(strings = {"projects", "client-projects"})
    void 原生项目可读取消息并按同一会话恢复活动运行与审批(String kind) throws Exception {
        var source = nativeSource(kind);
        String base = "/api/" + kind + "/" + project + "/chat/conversations/" + conversation;
        var authorized = auth(tenant, "owner", "project:read", "agent:read", "agent:run", "agent:approve");
        UUID approval = UUID.randomUUID();
        UUID item = UUID.randomUUID();
        String decision = "{\"expectedVersion\":0,\"decisions\":[{\"itemId\":\"" + item
                + "\",\"decision\":\"APPROVE\"}]}";
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(executor).execute(any());
        when(conversations.runStatusesProject(any(), eq(source), anyList())).thenReturn(Map.of());
        when(approvals.decideAndResume(any(), isNull(), eq(conversation), eq(approval), eq(0L), anyList(),
                any(), any(), any())).thenReturn(new ToolApprovalService.ApprovalResumeOutcome(null, null, null, null));

        mvc.perform(get(base + "/messages").with(authorized)).andExpect(status().isOk());
        mvc.perform(get(base + "/active-run").with(authorized)).andExpect(status().isNoContent());
        mvc.perform(get(base + "/approvals").with(authorized)).andExpect(status().isOk());
        var result = mvc.perform(post(base + "/approvals/" + approval + "/decision/stream").with(authorized)
                        .contentType(MediaType.APPLICATION_JSON).content(decision))
                .andExpect(request().asyncStarted()).andReturn();
        mvc.perform(asyncDispatch(result)).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("event:completed")));

        verify(conversations).messagesProject(any(), eq(source), any());
        verify(conversations).activeProjectRun(any(), eq(source));
        verify(approvals).listPending(any(), isNull(), eq(conversation));
        verify(approvals).validateForSubmission(any(), isNull(), eq(conversation), eq(approval), eq(0L),
                argThat(items -> items.size() == 1 && items.getFirst().itemId().equals(item)));
        verify(approvals).decideAndResume(any(), isNull(), eq(conversation), eq(approval), eq(0L), anyList(),
                any(), any(), any());
    }

    @Test
    void 项目模型冲突的HTTP与SSE共享稳定错误码及日志编号(CapturedOutput logs) throws Exception {
        var source = nativeSource("projects");
        var authorized = auth(tenant, "owner", "agent:run");
        String base = path("projects", project, conversation);
        String reason = "请先为当前项目选择可用模型";
        when(conversations.sendProject(any(), eq(source), anyString(), isNull(), any(), any(), any()))
                .thenThrow(new RunControlException(ApiErrorCode.PROJECT_CHAT_MODEL_CONFLICT, reason));
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(executor).execute(any());

        String syncErrorId = UUID.randomUUID().toString(), streamErrorId = UUID.randomUUID().toString();
        var sync = mvc.perform(post(base).with(authorized).header("X-Request-Id", syncErrorId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"测试\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROJECT_CHAT_MODEL_CONFLICT"))
                .andExpect(jsonPath("$.message").value(reason)).andExpect(jsonPath("$.errorId").value(syncErrorId)).andReturn();
        var result = mvc.perform(post(base + "/stream").with(authorized).header("X-Request-Id", streamErrorId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"测试\"}"))
                .andExpect(request().asyncStarted()).andReturn();
        String sse = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(sse).contains("event:error", "PROJECT_CHAT_MODEL_CONFLICT", reason, streamErrorId)
                .doesNotContain("RunControlException", "stackTrace");
        assertThat(sync.getResponse().getContentAsString()).doesNotContain("RunControlException", "stackTrace");
        for (String errorId : List.of(syncErrorId, streamErrorId)) {
            assertThat(logs.getAll().lines().filter(line -> line.contains("errorId=" + errorId)))
                    .anySatisfy(line -> assertThat(line).contains("PROJECT_CHAT_MODEL_CONFLICT", tenant.toString(), conversation.toString()));
        }
    }

    @Test
    void 设备项目失去执行归属时审批流返回可行动提示及关联编号(CapturedOutput logs) throws Exception {
        nativeSource("client-projects");
        var authorized = auth(tenant, "owner", "project:read", "agent:read", "agent:run", "agent:approve");
        UUID approval = UUID.randomUUID(), item = UUID.randomUUID();
        String errorId = UUID.randomUUID().toString();
        String reason = "当前实例无法继续此设备项目运行，请刷新核对状态";
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(executor).execute(any());
        when(approvals.decideAndResume(any(), isNull(), eq(conversation), eq(approval), eq(1L),
                anyList(), any(), any(), any()))
                .thenThrow(new RunControlException(ApiErrorCode.RUN_CONTROL_UNAVAILABLE, reason));

        String path = path("client-projects", project, conversation);
        var result = mvc.perform(post(path.substring(0, path.length() - "/messages".length())
                        + "/approvals/" + approval + "/decision/stream")
                        .with(authorized).header("X-Request-Id", errorId).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":1,\"decisions\":[{\"itemId\":\"" + item
                                + "\",\"decision\":\"APPROVE\"}]}"))
                .andExpect(request().asyncStarted()).andReturn();
        String sse = mvc.perform(asyncDispatch(result)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(sse).contains("event:error", "RUN_CONTROL_UNAVAILABLE", reason, errorId)
                .doesNotContain("RunControlException", "stackTrace", "event:decision");
        assertThat(logs.getAll().lines().filter(line -> line.contains("errorId=" + errorId)))
                .anySatisfy(line -> assertThat(line).contains("RUN_CONTROL_UNAVAILABLE", tenant.toString(),
                        conversation.toString()).doesNotContain("RunControlException", "stackTrace"));
    }

    private Conversation nativeSource(String kind) {
        boolean onHost = "projects".equals(kind);
        Instant now = Instant.now();
        var source = new Conversation(conversation, tenant, null, "项目会话", "owner", now, now,
                onHost ? ChatSourceKind.LOCAL_PROJECT : ChatSourceKind.CLIENT_PROJECT, project);
        if (onHost) when(local.conversation(any(), eq(project), eq(conversation))).thenReturn(source);
        else when(client.chatConversation(any(), any(), eq(project), eq(conversation))).thenReturn(source);
        return source;
    }

    private Conversation source() {
        Instant now = Instant.now();
        return new Conversation(conversation, tenant, agent, "历史会话", "owner", now, now);
    }

    private static String path(String kind, UUID project, UUID conversation) {
        return "/api/" + kind + "/" + project + "/chat/conversations/" + conversation + "/messages";
    }

    private static RequestPostProcessor auth(UUID tenant, String owner, String... permissions) {
        return authentication(new UsernamePasswordAuthenticationToken(
                new JwtService.JwtSession(tenant, owner, "测试主体", List.of(permissions)), null, List.of()));
    }

    /** 最小 Web 集成上下文保留真实路由和权限入口，服务替身用于观察调用次序与可信主体。 */
    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class,
            org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class})
    @Import({LocalProjectController.class, ConversationController.class, ProjectChatHistoryController.class,
            ApiExceptionHandler.class, RequestCorrelationFilter.class})
    static class Application {
        @Bean LocalProjectService local() { return mock(LocalProjectService.class); }
        @Bean LocalProjectRequestBoundary boundary() { return mock(LocalProjectRequestBoundary.class); }
        @Bean LocalProjectAccessService access() { return mock(LocalProjectAccessService.class); }
        @Bean LocalProjectProperties policy() { return new LocalProjectProperties(); }
        @Bean ClientProjectController client() { return mock(ClientProjectController.class); }
        @Bean PermissionEvaluator permissions() { return mock(PermissionEvaluator.class); }
        @Bean AuditAppender audit() { return mock(AuditAppender.class); }
        @Bean ErrorDiagnosticLogger diagnostic() { return mock(ErrorDiagnosticLogger.class); }
        @Bean SensitiveDataRedactor redactor() { return new SensitiveDataRedactor(); }
        @Bean(name = "applicationTaskExecutor") TaskExecutor executor() { return mock(TaskExecutor.class); }
        @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable()).authorizeHttpRequests(auth -> auth.anyRequest().authenticated()).build();
        }
    }
}
