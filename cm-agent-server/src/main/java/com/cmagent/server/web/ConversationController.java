package com.cmagent.server.web;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentTextDelta;
import com.cmagent.core.domain.AgentProgressEvent;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationMessage;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.domain.ConversationRunResult;
import com.cmagent.core.domain.MessagePageRequest;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.audit.AuditPersistenceException;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.runtime.ConversationService;
import com.cmagent.server.runtime.RunExecutionService;
import com.cmagent.server.runtime.ToolApprovalService;
import com.cmagent.core.runtime.SkillAccessException;
import com.cmagent.core.domain.ToolApprovalDecision;
import com.cmagent.core.domain.ToolApprovalHistoryPageRequest;
import com.cmagent.server.security.JwtService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 会话和消息 API，仅负责可信主体解析、授权、HTTP/SSE 合同与错误边界。
 *
 * <p>tenant、主体、角色、序号和 Run 关联均不接受客户端覆盖；它们由认证会话和服务端编排生成。
 * SSE 已提交响应后无法改写 HTTP 状态，因此异步失败必须转换为带稳定 {@code errorCode} 和
 * {@code errorId} 的事件。</p>
 */
@RestController
@RequestMapping("/api/agents/{agentId}/conversations")
public class ConversationController {
    /** 受控业务拒绝使用 WARN；未预期故障仍由统一诊断器保留脱敏堆栈。 */
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ConversationController.class);
    private final ConversationService conversationService;
    private final PermissionEvaluator permissionEvaluator;
    private final AuditAppender auditAppender;
    private final TaskExecutor streamExecutor;
    private final ErrorDiagnosticLogger diagnosticLogger;
    private final ToolApprovalService approvalService;
    /** 项目创建复用原生目录入口的可信请求验证，旧调用没有项目上下文。 */
    private org.springframework.beans.factory.ObjectProvider<LocalProjectController> localProjectController;

    @org.springframework.beans.factory.annotation.Autowired
    void configureLocalProjectController(org.springframework.beans.factory.ObjectProvider<LocalProjectController> provider) {
        localProjectController = provider;
    }
    /** SSE 已提交后同样必须脱敏业务层原因，不能直接复制异常消息。 */
    private final com.cmagent.server.security.SensitiveDataRedactor redactor;

    public ConversationController(
            ConversationService conversationService,
            PermissionEvaluator permissionEvaluator,
            AuditAppender auditAppender,
            @Qualifier("applicationTaskExecutor") TaskExecutor streamExecutor,
            ErrorDiagnosticLogger diagnosticLogger,
            ToolApprovalService approvalService,
            com.cmagent.server.security.SensitiveDataRedactor redactor
    ) {
        this.conversationService = conversationService;
        this.permissionEvaluator = permissionEvaluator;
        this.auditAppender = auditAppender;
        this.streamExecutor = streamExecutor;
        this.diagnosticLogger = diagnosticLogger;
        this.approvalService = approvalService;
        this.redactor = redactor;
    }

    @PostMapping
    /**
     * 创建指定 Agent 的空会话，需要 {@code agent:run} 权限。
     */
    public Conversation create(@PathVariable("agentId") UUID agentId,
            @RequestBody(required = false) CreateConversationRequest request, Authentication authentication,
            HttpServletRequest servletRequest) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:run", "AGENT", agentId.toString());
        if (request != null && request.projectId() != null) {
            if (request.requestId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "创建项目会话需要请求编号");
            }
            if (request.workspaceSelection() != null
                    && request.workspaceSelection().mode() == com.cmagent.core.domain.WorkspaceSelection.Mode.DEFAULT) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "项目会话额外参考资料不支持沿用 Agent 默认配置，请选择指定目录、本机导入或不使用");
            }
            return localProjectController.getObject().createSelectedAgentChat(authentication, servletRequest,
                    request.projectId(), agentId, request.requestId(), request.workspaceSelection());
        }
        return conversationService.create(principal, agentId, request == null ? null : request.workspaceSelection());
    }

    /**
     * @param workspaceSelection 可选参考资料选择；普通会话省略时沿用 Agent 映射，项目会话仅接受 {@code NONE}/{@code SELECTED}/{@code IMPORTED}
     * @param projectId 可选已登记本机项目，目录由服务端读取
     * @param requestId 创建项目会话的幂等编号
     */
    public record CreateConversationRequest(com.cmagent.core.domain.WorkspaceSelection workspaceSelection,
                                            UUID projectId, UUID requestId) {}

    @GetMapping
    /**
     * 使用服务端编码的 {@code updatedAt + id} 游标分页读取会话，需要 {@code agent:read} 权限。
     */
    public ConversationPage list(
            @PathVariable("agentId") UUID agentId,
            @RequestParam(name = "limit", defaultValue = "20") int limit,
            @RequestParam(name = "cursor", required = false) String cursor,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "AGENT", agentId.toString());
        ConversationCursor position = decodeConversationCursor(cursor);
        List<Conversation> items = conversationService.list(principal, agentId, new ConversationPageRequest(
                limit,
                position == null ? null : position.updatedAt(),
                position == null ? null : position.id()));
        String nextCursor = items.size() == limit && !items.isEmpty()
                ? encodeConversationCursor(items.getLast())
                : null;
        return new ConversationPage(items, nextCursor);
    }

    @GetMapping("/{conversationId}")
    /**
     * 读取单个会话元数据，需要 {@code agent:read} 权限。
     */
    public Conversation get(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        return conversationService.get(principal, agentId, conversationId);
    }

    @GetMapping("/{conversationId}/messages")
    /**
     * 从排他序号游标之后正序读取消息，需要 {@code agent:read} 权限。
     */
    public MessagePage messages(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "limit", defaultValue = "50") int limit,
            @RequestParam(name = "afterSequence", defaultValue = "0") long afterSequence,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        List<ConversationMessage> items = conversationService.messages(
                principal, agentId, conversationId, new MessagePageRequest(limit, afterSequence));
        Long nextSequence = items.size() == limit && !items.isEmpty() ? items.getLast().sequence() : null;
        return new MessagePage(items, nextSequence, conversationService.runStatuses(principal, agentId, items));
    }

    @PostMapping("/{conversationId}/messages")
    /**
     * 同步追加 USER 消息并执行本轮 Runtime，需要 {@code agent:run} 权限。
     */
    public ConversationRunResult send(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @Valid @RequestBody SendMessageRequest request,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:run", "CONVERSATION", conversationId.toString());
        String errorId = servletRequest == null ? UUID.randomUUID().toString() : RequestCorrelationFilter.errorIdOf(servletRequest);
        if (request.useSelectedAgent()) {
            verifySelectedAgentRequest(principal, agentId, conversationId, request);
            if (request.referencedPaths().isEmpty()) {
                return conversationService.sendWithSelectedAgent(principal, agentId, conversationId, request.input(),
                        request.localClient(), request.projectAuthorizationMode(), ignored -> {}, ignored -> {}, ignored -> {});
            }
            List<String> references = conversationService.verifyReferencedPaths(
                    principal, agentId, conversationId, true, request.localClient(), request.referencedPaths(), errorId);
            return conversationService.sendWithSelectedAgent(principal, agentId, conversationId, request.input(),
                    request.localClient(), request.projectAuthorizationMode(), references, ignored -> {}, ignored -> {}, ignored -> {});
        }
        if (request.projectId() != null) {
            conversationService.verifyProjectRequest(principal, agentId, conversationId, request.projectId());
        }
        if (request.referencedPaths().isEmpty()) {
            return conversationService.send(principal, agentId, conversationId, request.input(),
                    request.localClient(), request.projectAuthorizationMode());
        }
        List<String> references = conversationService.verifyReferencedPaths(
                principal, agentId, conversationId, false, request.localClient(), request.referencedPaths(), errorId);
        return conversationService.send(principal, agentId, conversationId, request.input(),
                request.localClient(), request.projectAuthorizationMode(), references);
    }

    /** 保留给同包项目入口与既有单测的四参同步发送方法。 */
    public ConversationRunResult send(
            UUID agentId,
            UUID conversationId,
            SendMessageRequest request,
            Authentication authentication
    ) {
        return send(agentId, conversationId, request, authentication, null);
    }

    /**
     * 幂等停止本轮，仅原发起人且具有运行权限可操作；202 代表停止已接受而非执行已退出。
     * tenant 来自认证主体，完整资源关联由会话服务再次校验。
     */
    @PostMapping("/{conversationId}/runs/{runId}/cancel")
    public org.springframework.http.ResponseEntity<com.cmagent.core.domain.RunRecord> cancel(
            @PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        controlDiagnostic(request, principal, agentId, conversationId, runId);
        authorize(principal, "agent:run", "RUN", runId.toString());
        var run = conversationService.cancel(principal, agentId, conversationId, runId);
        return org.springframework.http.ResponseEntity.status(run.status().isActive() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(run);
    }

    /** 查询权威状态不重放模型或工具，刷新与网络结果不确定时均使用该只读入口。 */
    @GetMapping("/{conversationId}/runs/{runId}")
    public com.cmagent.core.domain.RunRecord run(
            @PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        controlDiagnostic(request, principal, agentId, conversationId, runId);
        authorize(principal, "agent:read", "RUN", runId.toString());
        return conversationService.run(principal, agentId, conversationId, runId);
    }

    /**
     * 返回项目 Run 固定的授权方式，只用于刷新后的显示恢复。
     *
     * <p>授权方式来自服务端加密 Run 快照，客户端不能通过该只读接口修改；普通 Run 或已清理快照
     * 没有项目模式，统一返回 404。</p>
     */
    @GetMapping("/{conversationId}/runs/{runId}/authorization-mode")
    public org.springframework.http.ResponseEntity<ProjectRunAuthorization> projectAuthorizationMode(
            @PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            @PathVariable("runId") UUID runId, Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        controlDiagnostic(request, principal, agentId, conversationId, runId);
        authorize(principal, "agent:read", "RUN", runId.toString());
        return authorizationResponse(conversationService.projectAuthorizationMode(principal, agentId, conversationId, runId));
    }

    private ResponseEntity<ProjectRunAuthorization> authorizationResponse(OperationAuthorizationMode mode) {
        if (mode == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "项目运行授权方式不存在");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ProjectRunAuthorization(mode));
    }

    /** 恢复刷新或 started 丢失后的活动运行，空结果表示当前会话没有活动运行。 */
    @GetMapping("/{conversationId}/active-run")
    public org.springframework.http.ResponseEntity<com.cmagent.core.domain.RunRecord> activeRun(
            @PathVariable("agentId") UUID agentId, @PathVariable("conversationId") UUID conversationId,
            Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        controlDiagnostic(request, principal, agentId, conversationId, null);
        authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        var run = conversationService.activeRun(principal, agentId, conversationId);
        return run == null ? org.springframework.http.ResponseEntity.noContent().build()
                : org.springframework.http.ResponseEntity.ok(run);
    }

    /**
     * 项目入口已核验路由类型、项目归属和认证主体。以下重载仅供同包项目 Controller 调用，
     * 会话运行仍要求现有读取、运行或审批权限，并以服务端解析的会话作为来源。
     */
    MessagePage messages(Conversation source, int limit, long afterSequence, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", "CONVERSATION", source.id().toString());
        var items = conversationService.messagesProject(principal, source, new MessagePageRequest(limit, afterSequence));
        Long nextSequence = items.size() == limit ? items.getLast().sequence() : null;
        return new MessagePage(items, nextSequence, conversationService.runStatusesProject(principal, source, items));
    }

    ConversationRunResult send(Conversation source, SendMessageRequest request, Authentication authentication,
            HttpServletRequest servletRequest) {
        var principal = principal(authentication);
        controlDiagnostic(servletRequest, principal, null, source.id(), null);
        authorizeProjectSend(principal, source, request);
        if (request.referencedPaths().isEmpty()) {
            return conversationService.sendProject(principal, source, request.input(), request.projectAuthorizationMode(),
                    ignored -> {}, ignored -> {}, ignored -> {});
        }
        String errorId = RequestCorrelationFilter.errorIdOf(servletRequest);
        List<String> references = com.cmagent.server.runtime.ProjectFileReferenceValidator.validate(
                request.referencedPaths(), true, false, principal, source.id(), errorId);
        return conversationService.sendProject(principal, source, request.input(), request.projectAuthorizationMode(),
                references, ignored -> {}, ignored -> {}, ignored -> {});
    }

    SseEmitter stream(Conversation source, SendMessageRequest request, Authentication authentication,
            HttpServletRequest servletRequest) {
        var principal = principal(authentication);
        authorizeProjectSend(principal, source, request);
        controlDiagnostic(servletRequest, principal, null, source.id(), null);
        String errorId = RequestCorrelationFilter.errorIdOf(servletRequest);
        List<String> references = com.cmagent.server.runtime.ProjectFileReferenceValidator.validate(
                request.referencedPaths(), true, false, principal, source.id(), errorId);
        var emitter = new SseEmitter(0L);
        streamExecutor.execute(() -> executeStream(emitter, principal, null, source.id(), request.input(),
                null, request.projectAuthorizationMode(), references, errorId, source, false));
        return emitter;
    }

    /** 项目绑定由服务端决定，项目会话不能临时替换工作目录或叠加独立客户端授权。 */
    private void authorizeProjectSend(PrincipalRef principal, Conversation source, SendMessageRequest request) {
        authorize(principal, "agent:run", "CONVERSATION", source.id().toString());
        if (request.localClient() != null || (request.projectId() != null && !source.projectId().equals(request.projectId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "项目会话不能指定其他项目或本机客户端授权");
        }
    }

    ResponseEntity<RunRecord> activeRun(Conversation source, Authentication authentication, HttpServletRequest request) {
        var principal = principal(authentication);
        controlDiagnostic(request, principal, null, source.id(), null);
        authorize(principal, "agent:read", "CONVERSATION", source.id().toString());
        var run = conversationService.activeProjectRun(principal, source);
        return run == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(run);
    }

    RunRecord run(Conversation source, UUID runId, Authentication authentication, HttpServletRequest request) {
        var principal = principal(authentication);
        controlDiagnostic(request, principal, null, source.id(), runId);
        authorize(principal, "agent:read", "RUN", runId.toString());
        return conversationService.runProject(principal, source, runId);
    }

    ResponseEntity<RunRecord> cancel(Conversation source, UUID runId, Authentication authentication,
            HttpServletRequest request) {
        var principal = principal(authentication);
        controlDiagnostic(request, principal, null, source.id(), runId);
        authorize(principal, "agent:run", "RUN", runId.toString());
        var run = conversationService.cancelProject(principal, source, runId);
        return ResponseEntity.status(run.status().isActive() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(run);
    }

    ResponseEntity<ProjectRunAuthorization> projectAuthorizationMode(Conversation source, UUID runId,
            Authentication authentication, HttpServletRequest request) {
        var principal = principal(authentication);
        controlDiagnostic(request, principal, null, source.id(), runId);
        authorize(principal, "agent:read", "RUN", runId.toString());
        return authorizationResponse(conversationService.projectAuthorizationMode(principal, source, runId));
    }

    ApprovalPage approvals(Conversation source, String status, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", "CONVERSATION", source.id().toString());
        return pendingApprovals(principal, null, source.id(), status);
    }

    ApprovalHistoryPage approvalHistory(Conversation source, int limit, String cursor,
            Authentication authentication, HttpServletRequest request) {
        var principal = principal(authentication);
        prepareApprovalHistory(request, principal, null, source.id());
        return readApprovalHistory(principal, null, source.id(), limit, cursor);
    }

    ToolApprovalService.ToolApprovalView approval(Conversation source, UUID approvalId, Authentication authentication) {
        var principal = principal(authentication);
        authorize(principal, "agent:read", "TOOL_APPROVAL", approvalId.toString());
        return approvalService.get(principal, null, source.id(), approvalId);
    }

    SseEmitter decideApproval(Conversation source, UUID approvalId, ApprovalDecisionRequest request,
            Authentication authentication, HttpServletRequest servletRequest) {
        return startApprovalStream(null, source.id(), approvalId, request, authentication, servletRequest);
    }

    /** 路由标识仅供定位，tenant/主体取认证上下文；诊断器会脱敏并统一关联 errorId。 */
    void controlDiagnostic(HttpServletRequest request, PrincipalRef principal, UUID agentId,
                                   UUID conversationId, UUID runId) {
        request.setAttribute(ErrorDiagnosticLogger.DiagnosticContext.class.getName(),
                new ErrorDiagnosticLogger.DiagnosticContext(RequestCorrelationFilter.errorIdOf(request),
                        "CONVERSATION_RUN_CONTROL", ApiErrorCode.INTERNAL_ERROR.name(), principal.tenantId().toString(),
                        principal.principalId(), java.util.Objects.toString(agentId, "-"), runId == null ? "-" : runId.toString(),
                        "-", "-", "CONVERSATION:" + conversationId));
    }

    @PostMapping(value = "/{conversationId}/messages/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    /**
     * 异步执行会话续聊并以 SSE 返回生命周期事件，需要 {@code agent:run} 权限。
     *
     * <p>事件顺序为 {@code started}、可选 {@code message-started}/{@code delta}、最终
     * {@code completed} 或 {@code error}；创建 emitter 后由任务执行器完成实际运行，避免阻塞 MVC 请求线程。</p>
     */
    public SseEmitter stream(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @Valid @RequestBody SendMessageRequest request,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:run", "CONVERSATION", conversationId.toString());
        String errorId = RequestCorrelationFilter.errorIdOf(servletRequest);
        if (request.projectId() != null) controlDiagnostic(servletRequest, principal, agentId, conversationId, null);
        // SSE工作线程不会继承原始Servlet连接上下文，本机项目与文件引用均必须在提交响应前完成检查。
        List<String> references = List.of();
        if (request.useSelectedAgent()) {
            controlDiagnostic(servletRequest, principal, agentId, conversationId, null);
            verifySelectedAgentRequest(principal, agentId, conversationId, request);
            if (!request.referencedPaths().isEmpty()) {
                references = conversationService.verifyReferencedPaths(
                        principal, agentId, conversationId, true, request.localClient(), request.referencedPaths(), errorId);
            }
        } else {
            conversationService.verifyProjectRequest(principal, agentId, conversationId, request.projectId());
            if (!request.referencedPaths().isEmpty()) {
                references = conversationService.verifyReferencedPaths(
                        principal, agentId, conversationId, false, request.localClient(), request.referencedPaths(), errorId);
            }
        }
        List<String> finalReferences = references;
        SseEmitter emitter = new SseEmitter(0L);
        streamExecutor.execute(() -> executeStream(
                emitter, principal, agentId, conversationId, request.input(), request.localClient(),
                request.projectAuthorizationMode(), finalReferences, errorId, null, request.useSelectedAgent()));
        return emitter;
    }

    /** 显式选择只改变本轮 Agent；项目归属必须由服务端解析，不能从请求体切换来源。 */
    private void verifySelectedAgentRequest(PrincipalRef principal, UUID agentId, UUID conversationId,
            SendMessageRequest request) {
        if (request.projectId() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "本轮项目从原会话读取，请移除请求中的项目编号");
        }
        conversationService.verifySelectedAgent(principal, agentId, conversationId);
    }

    /**
     * 执行已授权的异步会话，并在异常边界转换为安全的 SSE 错误事件。
     */
    private void executeStream(
            SseEmitter emitter,
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String input,
            com.cmagent.server.runtime.LocalClientRunSelection localClient,
            com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode,
            List<String> referencedPaths,
            String errorId,
            Conversation project,
            boolean selectedAgent
    ) {
        AtomicReference<String> replyId = new AtomicReference<>();
        java.util.function.Consumer<ConversationService.ConversationRunStarted> started =
                event -> send(emitter, "started", event);
        java.util.function.Consumer<AgentTextDelta> delta = event -> sendDelta(emitter, replyId, event);
        java.util.function.Consumer<AgentProgressEvent> progress = event -> send(emitter, "progress", event);
        try {
            boolean hasReferences = referencedPaths != null && !referencedPaths.isEmpty();
            ConversationRunResult result = selectedAgent
                    ? (hasReferences
                        ? conversationService.sendWithSelectedAgent(principal, agentId, conversationId, input, localClient,
                                projectAuthorizationMode, referencedPaths, started, delta, progress)
                        : conversationService.sendWithSelectedAgent(principal, agentId, conversationId, input, localClient,
                                projectAuthorizationMode, started, delta, progress))
                    : project == null
                    ? (hasReferences
                        ? conversationService.send(principal, agentId, conversationId, input, localClient,
                                projectAuthorizationMode, referencedPaths, started, delta, progress)
                        : conversationService.send(principal, agentId, conversationId, input, localClient,
                                projectAuthorizationMode, started, delta, progress))
                    : (hasReferences
                        ? conversationService.sendProject(principal, project, input, projectAuthorizationMode,
                                referencedPaths, started, delta, progress)
                        : conversationService.sendProject(principal, project, input, projectAuthorizationMode,
                                started, delta, progress));
            if (result.run().status() == RunStatus.WAITING_APPROVAL) {
                var pending = selectedAgent
                        ? approvalService.listPendingForConversationRun(principal, conversationId,
                            conversationService.runById(principal, conversationId, result.run().runId()))
                        : approvalService.listPending(principal, agentId, conversationId);
                ToolApprovalService.ToolApprovalView approval = pending.stream()
                        .filter(item -> item.runId().equals(result.run().runId()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalStateException("等待审批 Run 缺少审批请求"));
                send(emitter, "approval-required", approval);
            } else {
                send(emitter, "completed", result);
            }
        } catch (RuntimeException failure) {
            send(emitter, "error", streamError(principal, agentId, conversationId, errorId, failure, false));
        } finally {
            emitter.complete();
        }
    }

    @GetMapping("/{conversationId}/approvals")
    /** 查询当前会话待审批请求，需要读取权限；canDecide 由服务端另行计算。 */
    public ApprovalPage approvals(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "status", defaultValue = "PENDING") String status,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
        conversationService.get(principal, agentId, conversationId);
        return pendingApprovals(principal, agentId, conversationId, status);
    }

    private ApprovalPage pendingApprovals(PrincipalRef principal, UUID agentId, UUID conversationId, String status) {
        if (!"PENDING".equals(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "第一版仅支持查询 PENDING 审批");
        }
        return new ApprovalPage(approvalService.listPending(principal, agentId, conversationId));
    }

    /**
     * 分页读取当前会话的已处理审批，终态视图只读，不要求审批权限。
     *
     * <p>先从认证主体校验 tenant 与会话归属；游标仅用于定位，不能赋予资源访问权限。
     * 新决定可能出现在首屏，加载旧页不会自动重放或接受任何工具调用。</p>
     *
     * @param agentId Agent 路由标识
     * @param conversationId 会话路由标识
     * @param limit 每页数量，范围 1 到 100，默认 20
     * @param cursor 上一页返回的不透明游标，首页省略
     * @param authentication 当前认证上下文
     * @param servletRequest 用于把可信诊断上下文传递到统一错误边界
     * @return 已处理审批与可空的下一页游标
     */
    @GetMapping("/{conversationId}/approvals/history")
    public ApprovalHistoryPage approvalHistory(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @RequestParam(name = "limit", defaultValue = "20") int limit,
            @RequestParam(name = "cursor", required = false) String cursor,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        PrincipalRef principal = principal(authentication);
        prepareApprovalHistory(servletRequest, principal, agentId, conversationId);
        conversationService.get(principal, agentId, conversationId);
        return readApprovalHistory(principal, agentId, conversationId, limit, cursor);
    }

    /** 审批读取沿用统一诊断编号，项目会话以全局会话标识关联审批。 */
    private void prepareApprovalHistory(HttpServletRequest request, PrincipalRef principal, UUID agentId,
            UUID conversationId) {
        request.setAttribute(ErrorDiagnosticLogger.DiagnosticContext.class.getName(),
                new ErrorDiagnosticLogger.DiagnosticContext(RequestCorrelationFilter.errorIdOf(request),
                        "APPROVAL_HISTORY", ApiErrorCode.INTERNAL_ERROR.name(), principal.tenantId().toString(),
                        principal.principalId(), java.util.Objects.toString(agentId, "-"), "-", "-", "-", "CONVERSATION:" + conversationId));
        authorize(principal, "agent:read", "CONVERSATION", conversationId.toString());
    }

    private ApprovalHistoryPage readApprovalHistory(PrincipalRef principal, UUID agentId, UUID conversationId,
            int limit, String cursor) {
        ToolApprovalHistoryPageRequest page = decodeApprovalHistoryCursor(agentId, conversationId, limit, cursor);
        var items = approvalService.listHistory(principal, agentId, conversationId, page);
        return finishApprovalPage(agentId, conversationId, limit, items,
                tail -> approvalService.listHistory(principal, agentId, conversationId, tail));
    }

    /** 在可信会话范围内使用同一终态游标，实际 Agent 从每个 Run 定位。 */
    ApprovalHistoryPage approvalHistoryById(UUID conversationId, int limit, String cursor,
            Authentication authentication, HttpServletRequest request) {
        var principal = principal(authentication);
        prepareApprovalHistory(request, principal, null, conversationId);
        conversationService.getById(principal, conversationId);
        ToolApprovalHistoryPageRequest page = decodeApprovalHistoryCursor(null, conversationId, limit, cursor);
        var items = approvalService.listHistoryByConversation(principal, conversationId, page);
        return finishApprovalPage(null, conversationId, limit, items,
                tail -> approvalService.listHistoryByConversation(principal, conversationId, tail));
    }

    private ApprovalHistoryPage finishApprovalPage(UUID agentId, UUID conversationId, int limit,
            List<ToolApprovalService.ToolApprovalView> items,
            java.util.function.Function<ToolApprovalHistoryPageRequest, List<ToolApprovalService.ToolApprovalView>> load) {
        String nextCursor = null;
        if (items.size() == limit) {
            var last = items.getLast();
            // 探测一条更旧记录，不返回看似可翻页但实际为空的游标。
            if (!load.apply(new ToolApprovalHistoryPageRequest(1, last.decidedAt(), last.approvalId())).isEmpty()) {
                String value = "1|" + java.util.Objects.toString(agentId, "project") + "|" + conversationId + "|" + last.decidedAt() + "|" + last.approvalId();
                nextCursor = Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
            }
        }
        return new ApprovalHistoryPage(items, nextCursor);
    }

    /** 拒绝超长、跨会话或损坏的游标，统一返回安全参数错误而不暴露解码异常。 */
    private ToolApprovalHistoryPageRequest decodeApprovalHistoryCursor(UUID agentId, UUID conversationId, int limit, String cursor) {
        try {
            if (cursor == null) return new ToolApprovalHistoryPageRequest(limit, null, null);
            if (cursor.isBlank() || cursor.length() > 256) throw new IllegalArgumentException();
            String[] fields = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (fields.length != 5 || !"1".equals(fields[0]) || !java.util.Objects.toString(agentId, "project").equals(fields[1])
                    || !conversationId.toString().equals(fields[2])) throw new IllegalArgumentException();
            Instant decidedAt = Instant.parse(fields[3]);
            if (decidedAt.isBefore(Instant.EPOCH) || decidedAt.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
                throw new IllegalArgumentException();
            }
            UUID id = UUID.fromString(fields[4]);
            if (!id.toString().equals(fields[4])) throw new IllegalArgumentException();
            return new ToolApprovalHistoryPageRequest(limit, decidedAt, id);
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "审批历史分页参数不合法，请重新加载会话");
        }
    }

    @GetMapping("/{conversationId}/approvals/{approvalId}")
    /** 查询单个审批权威状态，跨租户、Agent、会话及不存在统一返回 404。 */
    public ToolApprovalService.ToolApprovalView approval(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @PathVariable("approvalId") UUID approvalId,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "TOOL_APPROVAL", approvalId.toString());
        conversationService.get(principal, agentId, conversationId);
        return approvalService.get(principal, agentId, conversationId, approvalId);
    }

    @PostMapping(value = "/{conversationId}/approvals/{approvalId}/decision/stream",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    /** 原子提交全部明细决定，并流式恢复原 Run。 */
    public SseEmitter decideApproval(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("conversationId") UUID conversationId,
            @PathVariable("approvalId") UUID approvalId,
            @Valid @RequestBody ApprovalDecisionRequest request,
            Authentication authentication,
            HttpServletRequest servletRequest
    ) {
        return startApprovalStream(agentId, conversationId, approvalId, request, authentication, servletRequest);
    }

    /** 在生成 SSE 响应前检查可信主体的双权限与审批版本，拒绝请求仍返回正常 HTTP 状态。 */
    SseEmitter startApprovalStream(UUID agentId, UUID conversationId, UUID approvalId,
            ApprovalDecisionRequest request, Authentication authentication, HttpServletRequest servletRequest) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:approve", "TOOL_APPROVAL", approvalId.toString());
        // 审批权限不能恢复已失去运行权限的主体；两项权限必须取自本次认证结果。
        authorize(principal, "agent:run", "TOOL_APPROVAL", approvalId.toString());
        List<ToolApprovalService.ItemDecision> decisions = request.decisions().stream()
                .map(item -> new ToolApprovalService.ItemDecision(item.itemId(), item.decision())).toList();
        // 状态、版本、资源边界和决定完整性在响应提交前校验，正常业务错误保持 HTTP 4xx。
        approvalService.validateForSubmission(
                principal, agentId, conversationId, approvalId, request.expectedVersion(), decisions);
        String errorId = RequestCorrelationFilter.errorIdOf(servletRequest);
        SseEmitter emitter = new SseEmitter(0L);
        streamExecutor.execute(() -> executeApprovalStream(
                emitter, principal, agentId, conversationId, approvalId,
                request.expectedVersion(), decisions, errorId));
        return emitter;
    }

    private void executeApprovalStream(
            SseEmitter emitter,
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            UUID approvalId,
            long expectedVersion,
            List<ToolApprovalService.ItemDecision> decisions,
            String errorId
    ) {
        AtomicReference<String> replyId = new AtomicReference<>();
        try {
            ToolApprovalService.ApprovalResumeOutcome outcome = approvalService.decideAndResume(
                    principal, agentId, conversationId, approvalId, expectedVersion, decisions,
                    decision -> send(emitter, "approval-decision", new ApprovalDecisionAccepted(
                            decision.approvalId(), decision.status(), decision.version(), decision.decidedAt())),
                    delta -> sendDelta(emitter, replyId, delta),
                    progress -> send(emitter, "progress", progress));
            if (outcome.nextApproval() != null) {
                send(emitter, "approval-required", outcome.nextApproval());
            } else {
                send(emitter, "completed", outcome);
            }
        } catch (RuntimeException failure) {
            send(emitter, "error", streamError(principal, agentId, conversationId, errorId, failure, true));
        } finally {
            emitter.complete();
        }
    }

    /**
     * SSE 响应提交后不能再由统一异常处理器修改状态码，因此在异步边界复用稳定错误码与脱敏文案。
     *
     * @param principal 当前可信认证主体
     * @param agentId 当前 Agent 标识
     * @param conversationId 当前会话标识
     * @param errorId 与后台诊断日志一致的错误编号
     * @param failure 待分类且不得直接暴露给前端的异常
     * @param approvalFlow 是否处于审批恢复流，用于选择审批专用稳定错误码
     * @return 可安全发送给前端的 SSE 错误载荷
     */
    private ConversationStreamError streamError(
            PrincipalRef principal,
            UUID agentId,
            UUID conversationId,
            String errorId,
            RuntimeException failure,
            boolean approvalFlow
    ) {
        ApiErrorCode code;
        String message;
        if(failure instanceof com.cmagent.server.runtime.DeferredWorkspaceFailure deferred)failure=deferred.finish();
        if(failure instanceof com.cmagent.server.runtime.LocalProjectAccessException projectFailure)
            return new ConversationStreamError(ApiErrorCode.valueOf(projectFailure.errorCode()),projectFailure.getMessage(),projectFailure.errorId(),conversationId);
        if (failure instanceof com.cmagent.core.runtime.WorkspaceContextException workspaceFailure) {
            if(workspaceFailure.code()==ApiErrorCode.WORKSPACE_RESOURCE_NOT_FOUND)
                return new ConversationStreamError(ApiErrorCode.CONVERSATION_NOT_FOUND,"会话或 Agent 不存在",workspaceFailure.errorId(),conversationId);
            // 资料治理已经记录同一Run诊断；已提交的SSE只转发安全原因，避免重复记录堆栈。
            if (workspaceFailure.claimDiagnostic()) diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                    workspaceFailure.errorId(), "CONVERSATION_STREAM", workspaceFailure.code().name(), principal.tenantId().toString(),
                    principal.principalId(), java.util.Objects.toString(agentId, "-"), workspaceFailure.errorId(), "-", "-", "CONVERSATION:" + conversationId), failure);
            return new ConversationStreamError(workspaceFailure.code(), workspaceFailure.getMessage(), workspaceFailure.errorId(), conversationId);
        } else if (failure instanceof SkillAccessException skillFailure) {
            // 执行治理层已用可信 Run 上下文记录诊断时，SSE 使用同一错误编号交付安全提示。
            if (!skillFailure.claimDiagnostic()) {
                return new ConversationStreamError(skillFailure.code(), skillFailure.safeMessage(), skillFailure.errorId(), conversationId);
            }
            code = skillFailure.code();
            message = skillFailure.safeMessage();
            errorId = skillFailure.errorId();
        } else if (failure instanceof com.cmagent.server.runtime.RunControlException controlFailure) {
            code = controlFailure.errorCode();
            message = controlFailure.getReason();
        } else if (failure instanceof ResponseStatusException statusFailure) {
            int status = statusFailure.getStatusCode().value();
            if (approvalFlow) {
                code = switch (HttpStatus.valueOf(status)) {
                    case NOT_FOUND -> ApiErrorCode.TOOL_APPROVAL_NOT_FOUND;
                    case CONFLICT -> ApiErrorCode.TOOL_APPROVAL_CONFLICT;
                    case GONE -> ApiErrorCode.TOOL_APPROVAL_EXPIRED;
                    case BAD_REQUEST -> ApiErrorCode.TOOL_APPROVAL_INVALID_DECISION;
                    case FORBIDDEN -> ApiErrorCode.FORBIDDEN;
                    default -> ApiErrorCode.VALIDATION_FAILED;
                };
                message = statusFailure.getReason() == null || statusFailure.getReason().isBlank()
                        ? "审批恢复失败"
                        : statusFailure.getReason();
            } else {
                code = status == HttpStatus.NOT_FOUND.value()
                        ? ApiErrorCode.CONVERSATION_NOT_FOUND
                        : status == HttpStatus.CONFLICT.value()
                            ? ApiErrorCode.TOOL_APPROVAL_CONFLICT
                            : ApiErrorCode.VALIDATION_FAILED;
                message = status == HttpStatus.NOT_FOUND.value()
                        ? (agentId == null ? "项目会话不存在或不可访问" : "会话或 Agent 不存在")
                        : statusFailure.getReason() == null || statusFailure.getReason().isBlank()
                            ? "请求参数不合法"
                            : statusFailure.getReason();
            }
        } else if (failure instanceof AuditPersistenceException) {
            code = ApiErrorCode.AUDIT_UNAVAILABLE;
            message = "审计服务暂不可用";
        } else if (failure instanceof DataAccessException) {
            code = ApiErrorCode.PERSISTENCE_UNAVAILABLE;
            message = "数据服务暂不可用";
        } else if (failure instanceof RunExecutionService.RuntimeExecutionException) {
            code = ApiErrorCode.RUNTIME_ERROR;
            message = "会话运行失败";
        } else {
            code = ApiErrorCode.INTERNAL_ERROR;
            message = "服务内部错误";
        }
        String safeMessage = redactor.redact(message);
        if (failure instanceof ResponseStatusException statusFailure && statusFailure.getStatusCode().is4xxClientError()) {
            log.warn("会话请求被拒绝。errorId={}, errorCode={}, tenantId={}, principalId={}, agentId={}, conversationId={}, reason={}",
                    errorId, code.name(), principal.tenantId(), principal.principalId(), agentId, conversationId, safeMessage);
        } else {
            diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                    errorId, "CONVERSATION_STREAM", code.name(), principal.tenantId().toString(),
                    principal.principalId(), java.util.Objects.toString(agentId, "-"), "-", "-", "-", "CONVERSATION:" + conversationId), failure);
        }
        return new ConversationStreamError(code, safeMessage, errorId, conversationId);
    }

    /**
     * 首次观察到 Runtime 的 {@code replyId} 时补发一次消息开始事件，不能在未收到 Runtime 标识前伪造它。
     */
    private void sendDelta(SseEmitter emitter, AtomicReference<String> currentReplyId, AgentTextDelta delta) {
        if (delta.replyId() != null && currentReplyId.compareAndSet(null, delta.replyId())) {
            send(emitter, "message-started", new MessageStarted(delta.replyId()));
        }
        send(emitter, "delta", delta);
    }

    private void send(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ignored) {
            // 浏览器断开不能取消已经持久化 USER 消息并启动的模型运行。
        }
    }

    PrincipalRef principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new PrincipalRef(
                session.tenantId(), session.principalId(), session.displayName(), Set.copyOf(session.permissions()));
    }

    void authorize(
            PrincipalRef principal, String permission, String resourceType, String resourceId) {
        AuthorizationDecision decision = permissionEvaluator.check(principal, permission);
        if (!decision.allowed()) {
            auditAppender.accessDenied(principal, resourceType, resourceId, permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    /**
     * 解码不透明游标；格式错误统一按请求参数错误处理，不泄露解析细节。
     */
    ConversationCursor decodeConversationCursor(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] fields = decoded.split("\\|", -1);
            if (fields.length != 2) {
                throw new IllegalArgumentException("游标格式不合法");
            }
            return new ConversationCursor(Instant.parse(fields[0]), UUID.fromString(fields[1]));
        } catch (RuntimeException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求参数不合法");
        }
    }

    String encodeConversationCursor(Conversation conversation) {
        String value = conversation.updatedAt() + "|" + conversation.id();
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 客户端允许提交的唯一消息写入字段。
     *
     * <p>tenant、角色、序号、消息标识和 Run 关联均由服务端生成，不能通过请求体覆盖可信会话边界。</p>
     * @param input 本轮用户输入
     * @param localClient 普通会话可选的单轮设备授权
     * @param projectAuthorizationMode 本轮项目操作模式，缺省时同机项目采用高风险询问
     * @param projectId 可选的同机项目一致性检查，不能改变会话绑定
     * @param useSelectedAgent 显式使用路径 Agent 开始下一轮，原会话归属由服务端独立校验
     * @param referencedPaths 可选的项目内相对文件路径提示，最多 8 项；仅项目会话（未启用配对设备）允许，服务端不预读内容也不授予额外权限
     */
    public record SendMessageRequest(@NotBlank String input,
                                     com.cmagent.server.runtime.LocalClientRunSelection localClient,
                                     com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode,
                                     UUID projectId,
                                     boolean useSelectedAgent,
                                     @Size(max = com.cmagent.server.runtime.ProjectFileReferenceValidator.MAX_REFERENCED_PATHS)
                                     List<String> referencedPaths) {
        public SendMessageRequest {
            referencedPaths = referencedPaths == null ? List.of() : List.copyOf(referencedPaths);
        }

        /** 保留旧 input-only 请求，未携带设备选择即没有本机客户端能力。 */
        public SendMessageRequest(String input) { this(input, null, null); }

        /** 兼容设备授权引入后的请求构造；项目模式缺省由服务端按高风险询问处理。 */
        public SendMessageRequest(String input, com.cmagent.server.runtime.LocalClientRunSelection localClient) {
            this(input, localClient, null);
        }

        /** 保留仅指定单轮授权模式的已有调用方式。 */
        public SendMessageRequest(String input, com.cmagent.server.runtime.LocalClientRunSelection localClient,
                                  com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode) {
            this(input, localClient, projectAuthorizationMode, null);
        }

        /** 现有会话入口仍按固定 Agent 路由；新调用须显式声明本轮 Agent。 */
        public SendMessageRequest(String input, com.cmagent.server.runtime.LocalClientRunSelection localClient,
                com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode, UUID projectId) {
            this(input, localClient, projectAuthorizationMode, projectId, false);
        }

        /** 保留未携带项目文件相对路径引用的五参调用方式。 */
        public SendMessageRequest(String input, com.cmagent.server.runtime.LocalClientRunSelection localClient,
                com.cmagent.core.security.OperationAuthorizationMode projectAuthorizationMode, UUID projectId,
                boolean useSelectedAgent) {
            this(input, localClient, projectAuthorizationMode, projectId, useSelectedAgent, List.of());
        }
    }

    /** @param mode 当前项目 Run 不可变授权方式，只读返回给控制台 */
    public record ProjectRunAuthorization(OperationAuthorizationMode mode) {}

    /** 使用不透明复合游标返回的会话列表页。 */
    public record ConversationPage(List<Conversation> items, String nextCursor) {
        public ConversationPage {
            items = List.copyOf(items);
        }
    }

    /**
     * 按会话内稳定序号正序返回消息及关联状态，旧客户端可忽略新增字段。
     * @param items 当前页消息，包含已脱敏的内容
     * @param nextSequence 下一页稳定序号游标，无下一页时为空
     * @param runStatuses 当前页关联 Run 的权威状态，用于标记停止后不完整的回答
     */
    public record MessagePage(List<ConversationMessage> items, Long nextSequence,
                              java.util.Map<UUID, com.cmagent.core.domain.RunStatus> runStatuses) {
        /** 保留既有响应构造入口，新字段是附加信息，旧客户端可忽略。 */
        public MessagePage(List<ConversationMessage> items, Long nextSequence) {
            this(items, nextSequence, java.util.Map.of());
        }
        public MessagePage {
            items = List.copyOf(items);
            runStatuses = java.util.Map.copyOf(runStatuses);
        }
    }

    /** Runtime 首次实际提供 {@code replyId} 后发送的 SSE 消息开始事件。 */
    public record MessageStarted(String replyId) {
    }

    /** SSE 已提交后用于报告安全错误信息的终态事件载荷。 */
    public record ConversationStreamError(
            ApiErrorCode code,
            String message,
            String errorId,
            UUID conversationId
    ) {
    }

    /**
     * 固定 items 字段的待审批列表响应。
     *
     * @param items 当前会话未过期的待审批请求
     */
    public record ApprovalPage(List<ToolApprovalService.ToolApprovalView> items) {
        public ApprovalPage {
            items = List.copyOf(items);
        }
    }

    /**
     * 已处理审批的只读历史页，不携带原始工具参数或运行检查点。
     *
     * @param items 按决定时间及审批 ID 降序排列的安全视图
     * @param nextCursor 下一页不透明游标；没有更旧记录时为 {@code null}
     */
    public record ApprovalHistoryPage(List<ToolApprovalService.ToolApprovalView> items, String nextCursor) {
        public ApprovalHistoryPage { items = List.copyOf(items); }
    }

    /**
     * 审批流提交体，不允许携带 tenant、工具名称或参数。
     *
     * @param expectedVersion 审批请求的预期乐观锁版本
     * @param decisions 必须完整覆盖本轮全部审批明细的决定
     */
    public record ApprovalDecisionRequest(
            @PositiveOrZero long expectedVersion,
            @NotEmpty List<@Valid ApprovalItemDecisionRequest> decisions
    ) {
        public ApprovalDecisionRequest {
            decisions = decisions == null ? List.of() : List.copyOf(decisions);
        }
    }

    /**
     * 单项决定只由服务端公开的 itemId 关联。
     *
     * @param itemId 审批明细公开标识
     * @param decision 对该工具调用的允许或拒绝决定
     */
    public record ApprovalItemDecisionRequest(
            @NotNull UUID itemId,
            @NotNull ToolApprovalDecision decision
    ) {
    }

    /**
     * 决定原子写入后发送的首个 SSE 事件。
     *
     * @param approvalId 审批请求标识
     * @param status 原子决定后的审批状态
     * @param version 原子递增后的版本
     * @param decidedAt 决定生效时间
     */
    public record ApprovalDecisionAccepted(
            UUID approvalId,
            com.cmagent.core.domain.ToolApprovalStatus status,
            long version,
            Instant decidedAt
    ) {
    }

    /** @param updatedAt 最后一条会话的活动时间 @param id 同活动时间内的稳定会话编号 */
    record ConversationCursor(Instant updatedAt, UUID id) {
    }
}
