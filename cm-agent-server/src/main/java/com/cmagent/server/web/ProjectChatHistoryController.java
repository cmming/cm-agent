package com.cmagent.server.web;

import com.cmagent.core.domain.Conversation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 使用固定项目来源访问本机及配对设备项目会话。
 *
 * <p>先由项目入口验证认证、请求来源、租户及项目所有者，再交由既有会话入口验证
 * 运行和审批权限。客户端提供的标识只用于定位，不能用来替代服务端保存的会话来源。</p>
 */
@RestController
@RequestMapping("/api/{kind:projects|client-projects}/{projectId}/chat/conversations/{conversationId}")
public final class ProjectChatHistoryController {
    private final LocalProjectController local;
    private final ClientProjectController client;
    private final ConversationController conversations;

    public ProjectChatHistoryController(LocalProjectController local, ClientProjectController client,
            ConversationController conversations) {
        this.local = local;
        this.client = client;
        this.conversations = conversations;
    }

    /** 根据可信项目绑定解析会话；历史项目仍使用已记录的 Agent 处理原运行上下文。 */
    private Conversation source(String kind, UUID projectId, UUID conversationId,
            Authentication authentication, HttpServletRequest request) {
        return "projects".equals(kind)
                ? local.chatConversation(authentication, request, projectId, conversationId)
                : client.chatConversation(authentication, request, projectId, conversationId);
    }

    @GetMapping("/messages")
    public ConversationController.MessagePage messages(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @PathVariable("conversationId") UUID conversationId, @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "afterSequence", defaultValue = "0") long afterSequence, Authentication authentication,
            HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.messages(source, limit, afterSequence, authentication)
                : conversations.messages(source.agentId(), conversationId, limit, afterSequence, authentication);
    }

    @PostMapping("/messages")
    public Object send(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @PathVariable("conversationId") UUID conversationId, @Valid @RequestBody ConversationController.SendMessageRequest body,
            Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.send(source, body, authentication, request)
                : body.referencedPaths().isEmpty()
                    ? conversations.send(source.agentId(), conversationId, bound(kind, body, projectId), authentication)
                    : conversations.send(source.agentId(), conversationId, bound(kind, body, projectId), authentication, request);
    }

    @PostMapping(value = "/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @PathVariable("conversationId") UUID conversationId, @Valid @RequestBody ConversationController.SendMessageRequest body,
            Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.stream(source, body, authentication, request)
                : conversations.stream(source.agentId(), conversationId, bound(kind, body, projectId), authentication, request);
    }

    private ConversationController.SendMessageRequest bound(String kind, ConversationController.SendMessageRequest body, UUID projectId) {
        // 旧会话服务仅将 projectId 解释为同机来源；设备来源已在入口按持久化绑定核验。
        UUID localProjectId = "projects".equals(kind) ? projectId : null;
        return new ConversationController.SendMessageRequest(body.input(), body.localClient(),
                body.projectAuthorizationMode(), localProjectId, false, body.referencedPaths());
    }

    @GetMapping("/active-run")
    public Object active(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @PathVariable("conversationId") UUID conversationId, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.activeRun(source, authentication, request)
                : conversations.activeRun(source.agentId(), conversationId, authentication, request);
    }

    @GetMapping("/runs/{runId}")
    public Object run(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.run(source, runId, authentication, request)
                : conversations.run(source.agentId(), conversationId, runId, authentication, request);
    }

    @PostMapping("/runs/{runId}/cancel")
    public Object cancel(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.cancel(source, runId, authentication, request)
                : conversations.cancel(source.agentId(), conversationId, runId, authentication, request);
    }

    @GetMapping("/runs/{runId}/authorization-mode")
    public Object authorization(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.projectAuthorizationMode(source, runId, authentication, request)
                : conversations.projectAuthorizationMode(source.agentId(), conversationId, runId, authentication, request);
    }

    @GetMapping("/approvals")
    public Object approvals(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "status", defaultValue = "PENDING") String status, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.approvals(source, status, authentication)
                : conversations.approvals(source.agentId(), conversationId, status, authentication);
    }

    @GetMapping("/approvals/history")
    public Object history(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "limit", defaultValue = "20") int limit, @RequestParam(name = "cursor", required = false) String cursor,
            Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.approvalHistory(source, limit, cursor, authentication, request)
                : conversations.approvalHistory(source.agentId(), conversationId, limit, cursor, authentication, request);
    }

    @GetMapping("/approvals/{approvalId}")
    public Object approval(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("approvalId") UUID approvalId, Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.approval(source, approvalId, authentication)
                : conversations.approval(source.agentId(), conversationId, approvalId, authentication);
    }

    @PostMapping(value = "/approvals/{approvalId}/decision/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter decide(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("approvalId") UUID approvalId, @Valid @RequestBody ConversationController.ApprovalDecisionRequest body,
            Authentication authentication, HttpServletRequest request) {
        var source = source(kind, projectId, conversationId, authentication, request);
        return source.agentId() == null
                ? conversations.decideApproval(source, approvalId, body, authentication, request)
                : conversations.decideApproval(source.agentId(), conversationId, approvalId, body, authentication, request);
    }

    /** 本机会话的同步审批复用原项目入口的来源、权限与审批事务。 */
    @PostMapping("/approvals/{approvalId}/decision")
    public Object decideSynchronously(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @PathVariable("conversationId") UUID conversationId, @PathVariable("approvalId") UUID approvalId,
            @Valid @RequestBody LocalProjectController.ApprovalDecision body,
            Authentication authentication, HttpServletRequest request) {
        if (!"projects".equals(kind)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.METHOD_NOT_ALLOWED, "设备项目使用流式审批入口");
        }
        return local.decide(authentication, request, projectId, conversationId, approvalId, body);
    }
}
