package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.ApiPageRequest;
import com.cmagent.api.ApiPageResponse;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RunToolCall;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.audit.AuditPersistenceException;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.runtime.RunExecutionService;
import com.cmagent.server.runtime.RunPersistenceService;
import com.cmagent.server.service.SkillLoadQueryService;
import com.cmagent.server.security.JwtService;
import com.cmagent.core.runtime.SkillAccessException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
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

@RestController
@RequestMapping("/api/agents/{agentId}/runs")
/** Agent 运行接口，负责校验主体权限并委托运行服务执行单轮任务。 */
public class RunController {
    /** 历史详情使用固定的选择名称，不能拿当前 catalog 覆盖。 */
    private com.cmagent.server.runtime.WorkspaceSelectionService workspaceSelections;
    @org.springframework.beans.factory.annotation.Autowired
    void configureWorkspaceSelections(com.cmagent.server.runtime.WorkspaceSelectionService service) { this.workspaceSelections = service; }

    /** 可选项目来源仓储：仅用于为拥有 project:read 且为原主体的 Run 补充安全元数据，不放宽租户或 owner 隔离。 */
    private org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.LocalProjectBindingRepository> localProjectBindings;
    private org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.LocalProjectRepository> localProjects;
    private org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.ClientProjectBindingRepository> clientProjectBindings;
    private org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.ClientProjectRepository> clientProjects;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void configureProjectBindings(
            org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.LocalProjectBindingRepository> localProjectBindings,
            org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.LocalProjectRepository> localProjects,
            org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.ClientProjectBindingRepository> clientProjectBindings,
            org.springframework.beans.factory.ObjectProvider<com.cmagent.core.repository.ClientProjectRepository> clientProjects
    ) {
        this.localProjectBindings = localProjectBindings;
        this.localProjects = localProjects;
        this.clientProjectBindings = clientProjectBindings;
        this.clientProjects = clientProjects;
    }

    private final RunExecutionService executionService;
    private final RunPersistenceService persistenceService;
    private final PermissionEvaluator permissionEvaluator;
    private final AuditAppender auditAppender;
    private final TaskExecutor streamExecutor;
    private final ErrorDiagnosticLogger diagnosticLogger;
    private final SkillLoadQueryService skillLoadQueries;
    /**
     * 创建 {@code RunController} 实例并保存其运行所需依赖。
     *
     * @param executionService 负责当前业务流程的服务。
     * @param persistenceService 负责当前业务流程的服务。
     * @param permissionEvaluator 执行主体权限判断的组件。
     * @param auditAppender 负责追加安全审计事件的组件。
     * @param streamExecutor 在 HTTP 请求线程之外执行长时间运行，避免占用 Servlet 工作线程。
     * @param diagnosticLogger 记录流式响应无法交给统一异常处理器的失败诊断。
     * @param skillLoadQueries 组装不含正文的技能读取历史记录。
     */
    public RunController(
            RunExecutionService executionService,
            RunPersistenceService persistenceService,
            PermissionEvaluator permissionEvaluator,
            AuditAppender auditAppender,
            @Qualifier("applicationTaskExecutor") TaskExecutor streamExecutor,
            ErrorDiagnosticLogger diagnosticLogger,
            SkillLoadQueryService skillLoadQueries
    ) {
        this.executionService = executionService;
        this.persistenceService = persistenceService;
        this.permissionEvaluator = permissionEvaluator;
        this.auditAppender = auditAppender;
        this.streamExecutor = streamExecutor;
        this.diagnosticLogger = diagnosticLogger;
        this.skillLoadQueries = skillLoadQueries;
    }

    /**
     * 启动指定 Agent 的单轮运行。
     *
     * @param agentId        Agent 标识
     * @param request        运行输入
     * @param authentication 当前请求认证信息
     * @return Agent 运行结果
     * @throws ResponseStatusException 未认证、无权限或 Agent 不可运行时抛出
     */
    @PostMapping
    public AgentRunResult run(
            @PathVariable("agentId") UUID agentId,
            @Valid @RequestBody RunRequest request,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:run", "AGENT", agentId.toString());
        return executionService.run(principal, agentId, request.input(), request.workspaceSelection(), ignored -> {});
    }

    /**
     * 启动指定 Agent 的流式单轮运行。
     *
     * <p>先在请求线程完成身份和权限校验，再交由应用任务执行器运行。响应使用 SSE 事件，
     * {@code delta} 只携带已脱敏的最终回答文本片段，{@code completed} 携带持久化后的终态；
     * 连接中途断开不会取消后端运行或影响审计、持久化收口。</p>
     *
     * @param agentId Agent 标识
     * @param request 运行输入
     * @param authentication 当前请求认证信息
     * @param servletRequest 当前 HTTP 请求，用于读取全链路关联编号
     * @return 正在写入事件的 SSE 发射器
     * @throws ResponseStatusException 未认证或无权限时抛出
     */
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(
            @PathVariable("agentId") UUID agentId,
            @Valid @RequestBody RunRequest request,
            Authentication authentication,
            jakarta.servlet.http.HttpServletRequest servletRequest
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:run", "AGENT", agentId.toString());
        String errorId = RequestCorrelationFilter.errorIdOf(servletRequest);
        // 使用无限超时：模型执行本身受 AgentScope 超时配置限制，不能由较短的 MVC 默认超时提前截断输出。
        SseEmitter emitter = new SseEmitter(0L);
        streamExecutor.execute(() -> executeStream(emitter, principal, agentId, request.input(), request.workspaceSelection(), errorId));
        return emitter;
    }

    /**
     * 在异步任务中执行运行并按 SSE 协议发送生命周期事件。
     *
     * @param emitter 当前 SSE 连接
     * @param principal 已完成认证和授权的可信主体
     * @param agentId 目标 Agent 标识
     * @param input 已通过请求校验的用户输入
     * @param selection 可信目录选择参数，不允许提供宿主路径
     * @param errorId 前端可见且可用于检索日志的关联编号
     */
    private void executeStream(
            SseEmitter emitter,
            PrincipalRef principal,
            UUID agentId,
            String input,
            com.cmagent.core.domain.WorkspaceSelection selection,
            String errorId
    ) {
        try {
            send(emitter, "started", new RunStreamStarted("运行已启动"));
            AgentRunResult result = executionService.run(
                    principal, agentId, input, selection, delta -> send(emitter, "delta", new RunStreamDelta(delta)));
            send(emitter, "completed", result);
        } catch (RuntimeException failure) {
            send(emitter, "error", streamError(principal, agentId, errorId, failure));
        } finally {
            emitter.complete();
        }
    }

    /**
     * 将异步运行失败映射为可安全展示的流式错误事件。
     *
     * <p>SSE 响应提交后不能再由 {@link ApiExceptionHandler} 改写 HTTP 状态，因此这里复用相同的
     * 稳定错误码和脱敏文案，并用请求 {@code errorId} 记录最终边界日志。</p>
     *
     * @param principal 当前可信主体
     * @param agentId 目标 Agent 标识
     * @param errorId 当前请求关联编号
     * @param failure 异步执行失败
     * @return 供浏览器展示的受控错误事件
     */
    private RunStreamError streamError(
            PrincipalRef principal,
            UUID agentId,
            String errorId,
            RuntimeException failure
    ) {
        if(failure instanceof com.cmagent.server.runtime.DeferredWorkspaceFailure deferred)failure=deferred.finish();
        ApiErrorCode code;
        String message;
        if (failure instanceof com.cmagent.core.runtime.WorkspaceContextException workspaceFailure) {
            // 工作区治理已经记录同一Run的安全诊断，SSE只转发编号与原因，避免重复堆栈。
            if (workspaceFailure.claimDiagnostic()) diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                    workspaceFailure.errorId(), "RUN_STREAM", workspaceFailure.code().name(), principal.tenantId().toString(),
                    principal.principalId(), agentId.toString(), workspaceFailure.errorId(), "-", "-", "AGENT"), failure);
            return new RunStreamError(workspaceFailure.code(), workspaceFailure.getMessage(), workspaceFailure.errorId());
        } else if (failure instanceof SkillAccessException skillFailure) {
            code = skillFailure.code();
            message = skillFailure.safeMessage();
            errorId = skillFailure.errorId();
        } else if (failure instanceof ResponseStatusException statusFailure) {
            int status = statusFailure.getStatusCode().value();
            code = status == HttpStatus.NOT_FOUND.value()
                    ? ApiErrorCode.AGENT_NOT_FOUND
                    : ApiErrorCode.VALIDATION_FAILED;
            message = status == HttpStatus.BAD_REQUEST.value()
                    && statusFailure.getReason() != null && !statusFailure.getReason().isBlank()
                    ? statusFailure.getReason()
                    : status == HttpStatus.NOT_FOUND.value() ? "Agent 不存在" : "请求参数不合法";
        } else if (failure instanceof AuditPersistenceException) {
            code = ApiErrorCode.AUDIT_UNAVAILABLE;
            message = "审计服务暂不可用";
        } else if (failure instanceof DataAccessException) {
            code = ApiErrorCode.PERSISTENCE_UNAVAILABLE;
            message = "数据服务暂不可用";
        } else if (failure instanceof RunExecutionService.RuntimeExecutionException) {
            code = ApiErrorCode.RUNTIME_ERROR;
            message = "Agent 运行失败";
        } else {
            code = ApiErrorCode.INTERNAL_ERROR;
            message = "服务内部错误";
        }
        diagnosticLogger.error(new ErrorDiagnosticLogger.DiagnosticContext(
                errorId, "RUN_STREAM", code.name(), principal.tenantId().toString(), principal.principalId(),
                agentId.toString(), "-", "-", "-", "AGENT"), failure);
        return new RunStreamError(code, message, errorId);
    }

    /**
     * 发送一个 SSE 事件；浏览器断开连接不会中断已经开始的 Agent 运行。
     *
     * @param emitter 当前 SSE 连接
     * @param eventName 事件名称
     * @param data 已脱敏、可序列化的事件数据
     */
    private void send(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ignored) {
            // 客户端离开页面或网络断开是预期情况，运行仍必须完成持久化和审计收口。
        }
    }

    /**
     * 按游标与可选状态/关键词/时间范围分页查询指定 Agent 的运行记录。
     *
     * @param agentId        Agent 标识
     * @param limit          单页最大记录数
     * @param cursor         上一页返回的游标，可为空
     * @param status         可选运行状态筛选
     * @param query          可选关键字或运行编号筛选
     * @param from           可选开始时间下界（ISO-8601 UTC 时间戳）
     * @param to             可选开始时间上界（ISO-8601 UTC 时间戳）
     * @param authentication 当前请求认证信息
     * @return 当前页记录及下一页游标
     * @throws ResponseStatusException 未认证、无权限或查询参数格式错误时抛出
     */
    @GetMapping
    public RunPageResponse list(
            @PathVariable("agentId") UUID agentId,
            @RequestParam(name = "limit", defaultValue = "20") int limit,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "query", required = false) String query,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "AGENT", agentId.toString());
        CursorPosition position = decodeCursor(cursor);
        RunQueryFilter filter = parseRunFilter(status, query, from, to);
        RunPageRequest pageRequest = new RunPageRequest(
                limit,
                position == null ? null : position.startedAt(),
                position == null ? null : position.id()
        );
        List<RunRecord> items = filter.isEmpty()
                ? persistenceService.list(principal, agentId, pageRequest)
                : persistenceService.list(principal, agentId, pageRequest, filter);
        String nextCursor = null;
        if (items.size() == limit && !items.isEmpty()) {
            RunRecord last = items.getLast();
            RunPageRequest probe = new RunPageRequest(1, last.startedAt(), last.id());
            boolean hasNext = !(filter.isEmpty()
                    ? persistenceService.list(principal, agentId, probe)
                    : persistenceService.list(principal, agentId, probe, filter)).isEmpty();
            if (hasNext) {
                nextCursor = encodeCursor(last);
            }
        }
        return new RunPageResponse(items, nextCursor);
    }

    /** 兼容无筛选条件的既有测试调用签名。 */
    public RunPageResponse list(UUID agentId, int limit, String cursor, Authentication authentication) {
        return list(agentId, limit, cursor, null, null, null, null, authentication);
    }

    private RunQueryFilter parseRunFilter(String status, String query, String from, String to) {
        try {
            RunStatus parsedStatus = status == null || status.isBlank()
                    ? null
                    : RunStatus.valueOf(status.trim().toUpperCase(java.util.Locale.ROOT));
            Instant fromInstant = from == null || from.isBlank() ? null : Instant.parse(from.trim());
            Instant toInstant = to == null || to.isBlank() ? null : Instant.parse(to.trim());
            return new RunQueryFilter(parsedStatus, query, fromInstant, toInstant);
        } catch (RuntimeException ignored) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求参数不合法");
        }
    }

    /**
     * 查询指定 Agent 的单次运行详情。
     *
     * @param agentId        Agent 标识
     * @param runId          运行标识
     * @param authentication 当前请求认证信息
     * @return 运行记录及工具调用详情
     * @throws ResponseStatusException 未认证、无权限或运行不存在时抛出
     */
    @GetMapping("/{runId}")
    public RunDetailResponse get(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("runId") UUID runId,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "AGENT", agentId.toString());
        RunPersistenceService.RunDetail detail = persistenceService.findDetail(
                principal, agentId, runId
        );
        return new RunDetailResponse(
                detail.run(),
                detail.toolCalls(),
                workspaceSelections == null ? null : workspaceSelections.describeRun(principal.tenantId(), agentId, runId),
                resolveProjectContext(principal, runId)
        );
    }

    /**
     * 解析当前运行归属的项目安全元数据，供运行记录页直接加载对应项目的受控操作与 UNKNOWN 对账。
     *
     * <p>必须同时满足当前主体具备 {@code project:read} 权限，且持久绑定与项目记录均严格匹配
     * 可信 {@code tenantId} 与精确 {@code principalId}；不具备权限或非原主体时返回 {@code null}，
     * 不泄露项目存在性、宿主路径或设备信息。</p>
     *
     * @param principal 已完成认证的当前主体
     * @param runId 已通过 {@code agent:read} 与租户校验的运行标识
     * @return 安全项目元数据；普通运行、无权限或未装配项目能力时返回 {@code null}
     */
    private ProjectRunContext resolveProjectContext(PrincipalRef principal, UUID runId) {
        if (!permissionEvaluator.check(principal, "project:read").allowed()) {
            return null;
        }
        var localBindingRepo = localProjectBindings == null ? null : localProjectBindings.getIfAvailable();
        var localProjectRepo = localProjects == null ? null : localProjects.getIfAvailable();
        if (localBindingRepo != null && localProjectRepo != null) {
            var binding = localBindingRepo.run(principal.tenantId(), principal.principalId(), runId).orElse(null);
            if (binding != null) {
                var project = localProjectRepo.find(principal.tenantId(), principal.principalId(), binding.projectId()).orElse(null);
                if (project != null) {
                    return new ProjectRunContext("local", project.id(), project.name(), project.state().name());
                }
            }
        }
        var clientBindingRepo = clientProjectBindings == null ? null : clientProjectBindings.getIfAvailable();
        var clientProjectRepo = clientProjects == null ? null : clientProjects.getIfAvailable();
        if (clientBindingRepo != null && clientProjectRepo != null) {
            var binding = clientBindingRepo.run(principal.tenantId(), principal.principalId(), runId).orElse(null);
            if (binding != null) {
                var project = clientProjectRepo.find(principal.tenantId(), principal.principalId(), binding.projectId()).orElse(null);
                if (project != null) {
                    return new ProjectRunContext("client", project.id(), project.name(), project.state().name());
                }
            }
        }
        return null;
    }

    /**
     * 分页查询指定运行的技能读取历史；正文始终只保留在受控读取边界内。
     *
     * @param agentId Agent 标识
     * @param runId 运行标识
     * @param page 从零开始的页码
     * @param size 单页记录数
     * @param authentication 当前请求认证信息
     * @return 历史读取记录及其固定版本信息
     */
    @GetMapping("/{runId}/skill-loads")
    public ApiPageResponse<SkillResponses.Load> listSkillLoads(
            @PathVariable("agentId") UUID agentId,
            @PathVariable("runId") UUID runId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "agent:read", "AGENT", agentId.toString());
        // 先通过运行详情的租户与 Agent 边界校验，再查询读取记录，避免 runId 枚举泄露。
        persistenceService.findDetail(principal, agentId, runId);
        return skillLoadQueries.list(principal.tenantId(), runId, new ApiPageRequest(page, size));
    }

    /**
     * 解码并校验复合分页游标。
     *
     * @param cursor 分页游标，用于定位下一页数据。
     */
    private CursorPosition decodeCursor(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            if (cursor.isBlank()) {
                throw new IllegalArgumentException("空游标");
            }
            String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            String[] fields = decoded.split("\\|", -1);
            if (fields.length != 2 || fields[0].isBlank() || fields[1].isBlank()) {
                throw new IllegalArgumentException("游标格式不合法");
            }
            return new CursorPosition(Instant.parse(fields[0]), UUID.fromString(fields[1]));
        } catch (RuntimeException ignored) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求参数不合法");
        }
    }

    /**
     * 将最后一条记录的位置编码为下一页游标。
     *
     * @param run 当前处理的运行记录。
     */
    private String encodeCursor(RunRecord run) {
        String value = run.startedAt() + "|" + run.id();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 从 Spring Security 认证对象提取可信主体上下文。
     *
     * @param authentication Spring Security 认证信息，用于解析当前登录主体。
     */
    private PrincipalRef principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new PrincipalRef(session.tenantId(), session.principalId(), session.displayName(), Set.copyOf(session.permissions()));
    }

    /**
     * 校验主体是否拥有目标权限，并在拒绝时记录审计事件。
     *
     * @param principal 当前认证主体，提供租户、身份和权限上下文。
     * @param permission 待校验的权限编码。
     * @param resourceType 审计资源类型。
     * @param resourceId 目标 resource 标识，用于定位本次处理对象。
     */
    private void authorize(PrincipalRef principal, String permission, String resourceType, String resourceId) {
        AuthorizationDecision decision = permissionEvaluator.check(principal, permission);
        if (!decision.allowed()) {
            auditAppender.accessDenied(principal, resourceType, resourceId, permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    /**
     * 单轮运行输入，旧 input-only 调用保持兼容。
     * @param input 用户输入
     * @param workspaceSelection 可省略的逻辑目录选择
     */
    public record RunRequest(@NotBlank String input, com.cmagent.core.domain.WorkspaceSelection workspaceSelection) {
        public RunRequest(String input) { this(input, null); }
    }

    /**
     * 表示流式运行启动事件。
     *
     * @param message 可展示的受控状态文本
     */
    public record RunStreamStarted(String message) {
    }

    /**
     * 表示模型最终回答的单个文本增量。
     *
     * @param delta 已脱敏的模型文本片段
     */
    public record RunStreamDelta(String delta) {
    }

    /**
     * 表示 SSE 提交后发生的受控运行失败。
     *
     * @param code 稳定错误码
     * @param message 可展示且不包含内部细节的失败原因
     * @param errorId 与后台诊断日志一致的关联编号
     */
    public record RunStreamError(ApiErrorCode code, String message, String errorId) {
    }

    /**
     * 封装 {@code RunPageResponse} 在当前流程中使用的不可变数据。
     */
    public record RunPageResponse(List<RunRecord> items, String nextCursor) {
        /**
         * 校验并构造 {@code RunPageResponse} 实例。
         *
         * @param items 当前页数据。
         * @param nextCursor 下一页复合游标，可为空。
         */
        public RunPageResponse {
            items = List.copyOf(items);
        }
    }

    /**
     * 运行关联的项目安全元数据，不包含宿主目录路径或凭据。
     *
     * @param source 项目来源，取值为 {@code local}（服务端本机项目）或 {@code client}（已配对设备项目）
     * @param projectId 项目唯一标识
     * @param projectName 项目展示名称
     * @param state 项目当前生命周期状态，如 {@code ACTIVE} 或 {@code ARCHIVED}
     */
    public record ProjectRunContext(String source, UUID projectId, String projectName, String state) {
    }

    /**
     * 运行详情，不包含资料正文或宿主绝对路径。
     *
     * @param run 运行记录
     * @param toolCalls 关联工具调用
     * @param workspaceSelection 本轮固定的目录选择安全视图
     * @param projectContext 本轮关联的项目安全元数据，普通运行或无项目查看权限时为空
     */
    public record RunDetailResponse(RunRecord run, List<RunToolCall> toolCalls,
            com.cmagent.server.runtime.WorkspaceSelectionService.View workspaceSelection,
            ProjectRunContext projectContext) {
        public RunDetailResponse(RunRecord run, List<RunToolCall> toolCalls) { this(run, toolCalls, null, null); }

        public RunDetailResponse(RunRecord run, List<RunToolCall> toolCalls,
                com.cmagent.server.runtime.WorkspaceSelectionService.View workspaceSelection) {
            this(run, toolCalls, workspaceSelection, null);
        }

        /**
         * 校验并构造 {@code RunDetailResponse} 实例。
         *
         * @param run 当前运行记录
         * @param toolCalls 当前运行关联的工具调用记录
         * @param workspaceSelection 本轮选择安全视图
         * @param projectContext 本轮关联的项目安全元数据
         */
        public RunDetailResponse {
            toolCalls = List.copyOf(toolCalls);
        }
    }

    /**
     * 封装 {@code CursorPosition} 在当前流程中使用的不可变数据。
     */
    private record CursorPosition(Instant startedAt, UUID id) {
    }
}
