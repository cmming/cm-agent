package com.cmagent.server.web;

import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.domain.MessagePageRequest;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.server.runtime.ConversationService;
import com.cmagent.server.runtime.ToolApprovalService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 从固定会话查询历史和控制运行。权限取自认证主体，运行和审批实际所属的 Agent
 * 必须从已验证的原 Run 解析，不能由输入区的下一轮选项提供。
 */
@RestController
@RequestMapping("/api/conversations")
public class ConversationTurnController {
    private final ConversationController legacy;
    private final ConversationService conversations;
    private final ToolApprovalService approvals;

    /** 复用现有聊天控制器的鉴权、拒绝审计和审批流。 */
    public ConversationTurnController(ConversationController legacy, ConversationService conversations,
            ToolApprovalService approvals) {
        this.legacy = legacy;
        this.conversations = conversations;
        this.approvals = approvals;
    }

    /** 侧栏只返回当前租户可见的独立会话；携带 q 参数时在可见独立会话中按标题与消息正文执行服务端搜索。 */
    @GetMapping
    public ConversationController.ConversationPage list(
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "q", required = false) String q,
            Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:read", "CONVERSATION", "-");
        if (q != null && !q.isBlank()) {
            if (cursor != null && !cursor.isBlank()) {
                throw new org.springframework.web.server.ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "关键字搜索暂不支持复合游标翻页");
            }
            return new ConversationController.ConversationPage(
                    conversations.searchStandalone(principal, q, limit), null);
        }
        var position = legacy.decodeConversationCursor(cursor);
        var rows = conversations.listStandalone(principal, new ConversationPageRequest(limit,
                position == null ? null : position.updatedAt(), position == null ? null : position.id()));
        return new ConversationController.ConversationPage(rows,
                rows.size() == limit ? legacy.encodeConversationCursor(rows.getLast()) : null);
    }

    /** 重命名会话标题，仅允许当前租户下的会话创建者或管理员执行。 */
    @PatchMapping("/{conversationId}")
    public Conversation rename(
            @PathVariable("conversationId") UUID conversationId,
            @Valid @RequestBody RenameConversationRequest request,
            Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:run", "CONVERSATION", conversationId.toString());
        return conversations.rename(principal, conversationId, request.title());
    }

    /** 软删除会话；存在活动运行或待审批操作时拒绝删除，保留历史审计与运行关联完整性。 */
    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Void> delete(
            @PathVariable("conversationId") UUID conversationId,
            Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:run", "CONVERSATION", conversationId.toString());
        conversations.delete(principal, conversationId);
        return ResponseEntity.noContent().build();
    }

    /** 按原会话恢复输入区默认 Agent；用户实际发送时另行核验所选 Agent。 */
    @GetMapping("/{conversationId}")
    public Context context(@PathVariable("conversationId") UUID conversationId, Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        var source = conversations.getById(principal, conversationId);
        return new Context(source, conversations.lastAgent(principal, source));
    }

    /** 只返回当前主体可读的原会话及各轮消息，分页语义与普通聊天一致。 */
    @GetMapping("/{conversationId}/messages")
    public ConversationController.MessagePage messages(@PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "afterSequence", defaultValue = "0") long afterSequence,
            Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        var items = conversations.messagesById(principal, conversationId, new MessagePageRequest(limit, afterSequence));
        Long nextSequence = items.size() == limit ? items.getLast().sequence() : null;
        return new ConversationController.MessagePage(items, nextSequence, conversations.runStatuses(principal, null, items));
    }

    /** 刷新后查询权威活动运行，空结果返回 204，不重启任何旧工作。 */
    @GetMapping("/{conversationId}/active-run")
    public ResponseEntity<RunRecord> active(@PathVariable("conversationId") UUID conversationId,
            Authentication authentication, HttpServletRequest request) {
        var principal = legacy.principal(authentication);
        legacy.controlDiagnostic(request, principal, null, conversationId, null);
        legacy.authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        var run = conversations.activeRunById(principal, conversationId);
        return run == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(run);
    }

    /** 验证运行归属于 URL 指定的原会话，不能借其他会话编号读取。 */
    @GetMapping("/{conversationId}/runs/{runId}")
    public RunRecord run(@PathVariable("conversationId") UUID conversationId, @PathVariable("runId") UUID runId,
            Authentication authentication, HttpServletRequest request) {
        var principal = legacy.principal(authentication);
        legacy.controlDiagnostic(request, principal, null, conversationId, runId);
        legacy.authorize(principal, "agent:read", "RUN", runId.toString());
        return conversations.runById(principal, conversationId, runId);
    }

    /** 停止仍要求原发起主体和运行权限，接受停止时沿用既有 202 语义。 */
    @PostMapping("/{conversationId}/runs/{runId}/cancel")
    public ResponseEntity<RunRecord> cancel(@PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        var principal = legacy.principal(authentication);
        legacy.controlDiagnostic(request, principal, null, conversationId, runId);
        legacy.authorize(principal, "agent:run", "RUN", runId.toString());
        var run = conversations.cancelById(principal, conversationId, runId);
        return ResponseEntity.status(run.status().isActive() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(run);
    }

    /** 只查询原运行的待审批项，避免切换输入框后丢失对原 Agent 的操作入口。 */
    @GetMapping("/{conversationId}/runs/{runId}/approvals")
    public ConversationController.ApprovalPage pending(@PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        var run = run(conversationId, runId, authentication, request);
        return new ConversationController.ApprovalPage(
                approvals.listPendingForConversationRun(legacy.principal(authentication), conversationId, run));
    }

    /** 刷新后仅恢复活动 Run 的待办，不受输入区下一轮 Agent 的影响。 */
    @GetMapping("/{conversationId}/approvals")
    public ConversationController.ApprovalPage approvals(@PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "status", defaultValue = "PENDING") String status, Authentication authentication) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        if (!"PENDING".equals(status)) throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.BAD_REQUEST, "只支持查询待处理审批");
        var run = conversations.activeRunById(principal, conversationId);
        return new ConversationController.ApprovalPage(run == null ? java.util.List.of()
                : approvals.listPendingForConversationRun(principal, conversationId, run));
    }

    /** 同一会话的已处理审批按稳定游标合并，保留各项真实 Agent。 */
    @GetMapping("/{conversationId}/approvals/history")
    public ConversationController.ApprovalHistoryPage approvalHistory(@PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "limit", defaultValue = "20") int limit,
            @RequestParam(name = "cursor", required = false) String cursor,
            Authentication authentication, HttpServletRequest request) {
        return legacy.approvalHistoryById(conversationId, limit, cursor, authentication, request);
    }

    /** 查询单个审批的权威状态，必须同时位于原会话和原 Run。 */
    @GetMapping("/{conversationId}/runs/{runId}/approvals/{approvalId}")
    public ToolApprovalService.ToolApprovalView approval(@PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, @PathVariable("approvalId") UUID approvalId,
            Authentication authentication, HttpServletRequest request) {
        var run = run(conversationId, runId, authentication, request);
        return requireApproval(legacy.principal(authentication), conversationId, run, approvalId);
    }

    /** 复用版本检查和恢复，把原 Run 上的 Agent 传入既有审批流。 */
    @PostMapping(value = "/{conversationId}/runs/{runId}/approvals/{approvalId}/decision/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter decide(@PathVariable("conversationId") UUID conversationId, @PathVariable("runId") UUID runId,
            @PathVariable("approvalId") UUID approvalId, @Valid @RequestBody ConversationController.ApprovalDecisionRequest body,
            Authentication authentication, HttpServletRequest request) {
        var principal = legacy.principal(authentication);
        legacy.authorize(principal, "agent:approve", "TOOL_APPROVAL", approvalId.toString());
        legacy.authorize(principal, "agent:run", "TOOL_APPROVAL", approvalId.toString());
        var run = conversations.runById(principal, conversationId, runId);
        requireApproval(principal, conversationId, run, approvalId);
        return legacy.startApprovalStream(run.agentId(), conversationId, approvalId, body, authentication, request);
    }

    private ToolApprovalService.ToolApprovalView requireApproval(com.cmagent.api.PrincipalRef principal,
            UUID conversationId, RunRecord run, UUID approvalId) {
        var approval = approvals.get(principal, run.agentId(), conversationId, approvalId);
        if (!run.id().equals(approval.runId())) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "审批请求不属于当前运行");
        }
        return approval;
    }

    /**
     * @param conversation 已核验归属的会话，不携带文件正文或凭据
     * @param lastAgentId 最近一轮的真实 Agent，可为空
     */
    public record Context(Conversation conversation, UUID lastAgentId) {}

    /**
     * 会话重命名请求。
     *
     * @param title 目标会话新标题，长度 1 到 120
     */
    public record RenameConversationRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 120) String title) {}
}
