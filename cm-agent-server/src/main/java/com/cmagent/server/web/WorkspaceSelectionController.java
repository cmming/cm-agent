package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.WorkspaceSelection;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.runtime.ConversationService;
import com.cmagent.server.runtime.WorkspacePreviewService;
import com.cmagent.server.runtime.WorkspaceSelectionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.UUID;

/** 目录只来自受信部署登记；HTTP 层不接受 tenant、绝对路径或文件清单。 */
@RestController
@RequestMapping("/api/agents/{agentId}")
public final class WorkspaceSelectionController {
    /** 权限校验后才允许读取目录名称及根内位置。 */
    private final PermissionEvaluator permissions;
    /** 拒绝必须进入严格审计，不能用普通日志替代。 */
    private final AuditAppender audit;
    /** 目录和绑定元数据编排。 */
    private final WorkspaceSelectionService selections;
    /** 复用现有会话读取权限边界及首发控制锁。 */
    private final ConversationService conversations;
    /** 只读参考资料文件列表、检索与脱敏文本片段预览编排。 */
    private final WorkspacePreviewService previews;

    public WorkspaceSelectionController(PermissionEvaluator permissions, AuditAppender audit,
            WorkspaceSelectionService selections, ConversationService conversations,
            WorkspacePreviewService previews) {
        this.permissions = permissions; this.audit = audit; this.selections = selections;
        this.conversations = conversations; this.previews = previews;
    }

    /** 仅显示当前认证租户、Agent 且同时有读/运行权限的有界登记清单。 */
    @GetMapping("/workspaces")
    public WorkspaceSelectionService.Catalog catalog(@PathVariable("agentId") UUID agentId, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        authorize(principal, "agent:run", agentId);
        return selections.catalog(principal, agentId);
    }

    /** 无绑定的历史会话按 DEFAULT 视图返回，不补写或推断历史。 */
    @GetMapping("/conversations/{conversationId}/workspace")
    public WorkspaceSelectionService.View get(@PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        return selections.describe(principal, conversations.get(principal, agentId, conversationId));
    }

    /** 版本条件和创建者/空会话限制在锁内验证；写入失败不能自动重试。 */
    @PutMapping("/conversations/{conversationId}/workspace")
    public WorkspaceSelectionService.View update(@PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            @Valid @RequestBody UpdateRequest request, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:run", agentId);
        return conversations.updateWorkspace(principal, agentId, conversationId, request.workspaceSelection(), request.expectedVersion());
    }

    /** 会话 Run 视图先检查资源关联，不能仅凭同租户 Run 标识读取。 */
    @GetMapping("/conversations/{conversationId}/runs/{runId}/workspace")
    public WorkspaceSelectionService.View run(@PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        conversations.run(principal, agentId, conversationId, runId);
        return selections.describeRun(principal.tenantId(), agentId, runId);
    }

    /**
     * 列出已建普通会话当前绑定参考资料下的虚拟目录条目；来源仅取服务端持久化绑定。
     *
     * @param agentId 当前租户的 Agent 标识
     * @param conversationId 已建普通会话标识
     * @param path 参考集合内相对子目录，根目录为空串
     * @param limit 返回上限，默认 100
     * @param authentication 认证上下文
     * @return 禁止缓存的只读目录列表
     */
    @GetMapping("/conversations/{conversationId}/workspace/files")
    public ResponseEntity<WorkspacePreviewService.Tree> conversationFiles(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "path", defaultValue = "") String path,
            @RequestParam(name = "limit", defaultValue = "100") int limit,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        var conversation = conversations.get(principal, agentId, conversationId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.listConversationFiles(principal, conversation, path, limit));
    }

    /**
     * 在已建普通会话绑定的参考资料声明路径中搜索文件名。
     *
     * @param agentId 当前租户的 Agent 标识
     * @param conversationId 已建普通会话标识
     * @param query 搜索关键词
     * @param authentication 认证上下文
     * @return 禁止缓存的只读搜索结果
     */
    @GetMapping("/conversations/{conversationId}/workspace/search")
    public ResponseEntity<WorkspacePreviewService.Search> conversationSearch(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam("query") String query,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        var conversation = conversations.get(principal, agentId, conversationId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.searchConversationFiles(principal, conversation, query));
    }

    /**
     * 分片预览已建普通会话绑定参考资料中指定文件的脱敏文本内容。
     *
     * @param agentId 当前租户的 Agent 标识
     * @param conversationId 已建普通会话标识
     * @param path 声明集合内的相对文件路径
     * @param offset 脱敏视图起始字节偏移
     * @param maxBytes 单次读取字节上限，默认 64KiB
     * @param authentication 认证上下文
     * @return 禁止缓存的脱敏分片文本
     */
    @GetMapping("/conversations/{conversationId}/workspace/text")
    public ResponseEntity<WorkspacePreviewService.Text> conversationText(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam("path") String path,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "maxBytes", defaultValue = "65536") int maxBytes,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        var conversation = conversations.get(principal, agentId, conversationId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.readConversationFile(principal, conversation, path, offset, maxBytes));
    }

    /**
     * 列出未建会话草稿态下所选参考目录的声明文件，供用户在首条消息锁定前核对资料内容。
     *
     * <p>与 {@link #catalog(UUID, Authentication)} 保持同一权限边界（同时校验 {@code agent:read} 与 {@code agent:run}）。</p>
     *
     * @param agentId 当前租户的 Agent 标识
     * @param mode 选择模式（仅接受 {@code DEFAULT}、{@code SELECTED} 或 {@code NONE}）
     * @param workspaceId 当模式为 {@code SELECTED} 时传入的逻辑目录标识
     * @param path 参考集合内相对子目录
     * @param limit 返回上限，默认 100
     * @param authentication 认证上下文
     * @return 禁止缓存的只读目录列表
     */
    @GetMapping("/workspaces/files")
    public ResponseEntity<WorkspacePreviewService.Tree> draftFiles(
            @PathVariable("agentId") UUID agentId,
            @RequestParam(name = "mode", defaultValue = "DEFAULT") String mode,
            @RequestParam(name = "workspaceId", required = false) String workspaceId,
            @RequestParam(name = "path", defaultValue = "") String path,
            @RequestParam(name = "limit", defaultValue = "100") int limit,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        authorize(principal, "agent:run", agentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.listDraftFiles(principal, agentId, mode, workspaceId, path, limit));
    }

    /**
     * 在未建会话草稿态下所选参考目录的声明路径中搜索文件名。
     *
     * @param agentId 当前租户的 Agent 标识
     * @param mode 选择模式
     * @param workspaceId 逻辑目录标识
     * @param query 搜索关键词
     * @param authentication 认证上下文
     * @return 禁止缓存的只读搜索结果
     */
    @GetMapping("/workspaces/search")
    public ResponseEntity<WorkspacePreviewService.Search> draftSearch(
            @PathVariable("agentId") UUID agentId,
            @RequestParam(name = "mode", defaultValue = "DEFAULT") String mode,
            @RequestParam(name = "workspaceId", required = false) String workspaceId,
            @RequestParam("query") String query,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        authorize(principal, "agent:run", agentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.searchDraftFiles(principal, agentId, mode, workspaceId, query));
    }

    /**
     * 分片预览未建会话草稿态下所选参考目录的脱敏文本内容。
     *
     * @param agentId 当前租户的 Agent 标识
     * @param mode 选择模式
     * @param workspaceId 逻辑目录标识
     * @param path 声明集合内的相对文件路径
     * @param offset 脱敏视图起始字节偏移
     * @param maxBytes 单次读取字节上限，默认 64KiB
     * @param authentication 认证上下文
     * @return 禁止缓存的脱敏分片文本
     */
    @GetMapping("/workspaces/text")
    public ResponseEntity<WorkspacePreviewService.Text> draftText(
            @PathVariable("agentId") UUID agentId,
            @RequestParam(name = "mode", defaultValue = "DEFAULT") String mode,
            @RequestParam(name = "workspaceId", required = false) String workspaceId,
            @RequestParam("path") String path,
            @RequestParam(name = "offset", defaultValue = "0") int offset,
            @RequestParam(name = "maxBytes", defaultValue = "65536") int maxBytes,
            Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", agentId);
        authorize(principal, "agent:run", agentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(previews.readDraftFile(principal, agentId, mode, workspaceId, path, offset, maxBytes));
    }

    private PrincipalRef principal(Authentication authentication) {
        // JWT 过滤器放入的是已验证 JwtSession，不能把 HTTP 传入的 tenant 当作认证主体。
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof com.cmagent.server.security.JwtService.JwtSession session))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        return new PrincipalRef(session.tenantId(),session.principalId(),session.displayName(),java.util.Set.copyOf(session.permissions()));
    }
    private void authorize(PrincipalRef principal, String permission, UUID agent) {
        var decision = permissions.check(principal, permission);
        if (!decision.allowed()) {
            audit.accessDenied(principal, "AGENT", agent.toString(), permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    /**
     * @param workspaceSelection 显式三态选择
     * @param expectedVersion 页面最后读取的绑定版本 */
    public record UpdateRequest(@NotNull WorkspaceSelection workspaceSelection, @Min(0) long expectedVersion) {}
}
