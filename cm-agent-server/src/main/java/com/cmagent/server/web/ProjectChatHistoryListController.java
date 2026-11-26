package com.cmagent.server.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** 项目会话历史列表，通过既有项目入口校验请求来源、租户和所有者。 */
@RestController
@RequestMapping("/api/{kind:projects|client-projects}/{projectId}/chat/conversations")
public final class ProjectChatHistoryListController {
    private final LocalProjectController local;
    private final ClientProjectController client;

    public ProjectChatHistoryListController(LocalProjectController local, ClientProjectController client) {
        this.local = local;
        this.client = client;
    }

    @GetMapping
    public List<View> list(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "beforeUpdatedAt", required = false) Instant beforeUpdatedAt,
            @RequestParam(name = "beforeId", required = false) UUID beforeId,
            Authentication authentication, HttpServletRequest request) {
        var response = "projects".equals(kind)
                ? local.conversations(authentication, request, projectId, limit, beforeUpdatedAt, beforeId)
                : client.conversations(authentication, request, projectId, limit, beforeUpdatedAt, beforeId);
        return java.util.Objects.requireNonNull(response.getBody()).stream()
                .map(item -> new View(item.id(), projectId, item.title(), item.createdAt(), item.updatedAt()))
                .toList();
    }

    /** 创建请求编号只用于本项目及认证主体范围内的幂等。 */
    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.CREATED)
    public View create(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @Valid @RequestBody Create body, Authentication authentication, HttpServletRequest request) {
        var conversation = "projects".equals(kind)
                ? local.createProjectChat(authentication, request, projectId, body.requestId())
                : client.createProjectChat(authentication, request, projectId, body.requestId());
        return new View(conversation.id(), projectId, conversation.title(), conversation.createdAt(), conversation.updatedAt());
    }

    /** @param requestId 本次创建操作的幂等标识 */
    public record Create(@NotNull UUID requestId) { }

    /**
     * 项目会话对外视图，不暴露旧会话的内部 Agent 归属。
     * @param id 会话标识
     * @param projectId 固定归属的项目标识
     * @param title 会话标题
     * @param createdAt 创建时间
     * @param updatedAt 最后活动时间
     */
    public record View(UUID id, UUID projectId, String title, Instant createdAt, Instant updatedAt) { }
}
