package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 已配对设备项目会话、Run 来源和固定工具快照。
 *
 * <p>工具定义每次从固定目录和当前 grant 重建；副作用工具仍必须经过原有
 * HIGH 审批。关闭功能或绑定损坏时不回退旧项目或普通会话。</p>
 */
public final class ClientProjectRunService {
    private final RunRepository runs;
    private final ClientProjectRepository projects;
    private final ClientProjectBindingRepository bindings;
    private final AgentDefinitionRepository agents;
    private final ConversationRepository conversations;
    private final ToolGrantRepository grants;
    private final ClientProjectToolCatalog catalog;
    private final PermissionEvaluator permissions;
    private final AuditAppender audit;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ClientProjectReadSnapshots snapshots;
    /** 生产装配时在 Run、来源和首代归属的同一事务内建立执行许可。 */
    private final ClientProjectRunOwnershipRepository ownership;
    private final ClientProjectRuntimeIdentity runtimeIdentity;
    private final Duration ownershipLease;
    /** 按运行配置决定是否在运行轨迹中透出受保护工具载荷，使用 supplier 支持 V3 热生效切换。 */
    private final java.util.function.BooleanSupplier exposeToolTracePayload;
    /** HTTP 派生入口同样要求精确来源和专用行动头；内部异步调用仍只使用持久来源与可信主体。 */
    private ClientProjectRequestBoundary boundary;

    @org.springframework.beans.factory.annotation.Autowired
    void configureBoundary(org.springframework.beans.factory.ObjectProvider<ClientProjectRequestBoundary> provider) {
        boundary = provider.getIfAvailable();
    }

    ClientProjectRunService(RunRepository runs, ClientProjectRepository projects,
            ClientProjectBindingRepository bindings, AgentDefinitionRepository agents,
            ConversationRepository conversations, ToolGrantRepository grants,
            ClientProjectToolCatalog catalog, PermissionEvaluator permissions,
            AuditAppender audit, TransactionTemplate transaction, Clock clock,
            ClientProjectReadSnapshots snapshots) {
        this(runs, projects, bindings, agents, conversations, grants, catalog, permissions,
                audit, transaction, clock, snapshots, null, null, null, () -> false);
    }

    /**
     * 生产构造器固定当前实例和租期，使协议 5 Run 来源与首代归属不可分离。
     *
     * @param ownership Run 执行归属仓储
     * @param runtimeIdentity 当前 Server 进程随机身份
     * @param ownershipLease 一秒至五分钟的首代租期
     */
    ClientProjectRunService(RunRepository runs, ClientProjectRepository projects,
            ClientProjectBindingRepository bindings, AgentDefinitionRepository agents,
            ConversationRepository conversations, ToolGrantRepository grants,
            ClientProjectToolCatalog catalog, PermissionEvaluator permissions,
            AuditAppender audit, TransactionTemplate transaction, Clock clock,
            ClientProjectReadSnapshots snapshots, ClientProjectRunOwnershipRepository ownership,
            ClientProjectRuntimeIdentity runtimeIdentity, Duration ownershipLease) {
        this(runs, projects, bindings, agents, conversations, grants, catalog, permissions,
                audit, transaction, clock, snapshots, ownership, runtimeIdentity, ownershipLease, () -> false);
    }

    /**
     * 生产构造器固定当前实例、租期及轨迹载荷透出策略，使协议 5 Run 来源与首代归属不可分离。
     */
    ClientProjectRunService(RunRepository runs, ClientProjectRepository projects,
            ClientProjectBindingRepository bindings, AgentDefinitionRepository agents,
            ConversationRepository conversations, ToolGrantRepository grants,
            ClientProjectToolCatalog catalog, PermissionEvaluator permissions,
            AuditAppender audit, TransactionTemplate transaction, Clock clock,
            ClientProjectReadSnapshots snapshots, ClientProjectRunOwnershipRepository ownership,
            ClientProjectRuntimeIdentity runtimeIdentity, Duration ownershipLease,
            java.util.function.BooleanSupplier exposeToolTracePayload) {
        this.runs = runs;
        this.projects = projects;
        this.bindings = bindings;
        this.agents = agents;
        this.conversations = conversations;
        this.grants = grants;
        this.catalog = catalog;
        this.permissions = permissions;
        this.audit = audit;
        this.transaction = transaction;
        this.clock = clock;
        this.snapshots = snapshots;
        this.ownership = ownership;
        this.runtimeIdentity = runtimeIdentity;
        this.ownershipLease = ownershipLease;
        this.exposeToolTracePayload = exposeToolTracePayload == null ? () -> false : exposeToolTracePayload;
    }

    /** 在短事务外验证会话来源；返回带当前 Run 的固定绑定。 */
    ClientProjectBinding preflight(PrincipalRef principal, Conversation conversation, UUID runId) {
        return preflight(principal, conversation, conversation.agentId(), runId);
    }

    /** 原设备、目录和权限仍由经过复核的会话绑定决定，所选 Agent 仅写入本轮绑定。 */
    ClientProjectBinding preflight(PrincipalRef principal, Conversation conversation, UUID selectedAgentId, UUID runId) {
        var binding = bindings.conversation(principal.tenantId(), principal.principalId(),
                conversation.id()).orElse(null);
        if (binding == null) {
            if (conversations.workspaceProtocol(principal.tenantId(), conversation.agentId(),
                    conversation.id()) == ClientProjectBinding.PROTOCOL) {
                throw reject(principal, conversation.id(), "CLIENT_PROJECT_BINDING_MISSING", 409,
                        "设备项目会话来源绑定缺失");
            }
            return null;
        }
        ClientProject project = projects.find(principal.tenantId(), principal.principalId(),
                binding.projectId()).orElseThrow(() -> reject(principal, binding.projectId(),
                        "CLIENT_PROJECT_NOT_FOUND", 404, "设备项目不存在或不可访问"));
        if (project.state() != ClientProject.State.ACTIVE) {
            throw reject(principal, project.id(), "CLIENT_PROJECT_ARCHIVED", 409, "设备项目已归档");
        }
        authorize(principal, "project:read", project.id());
        authorize(principal, "agent:run", conversation.id());
        if (!principal.tenantId().equals(conversation.tenantId())
                || !principal.principalId().equals(conversation.createdBy())
                || !java.util.Objects.equals(binding.agentId(), conversation.agentId())
                || binding.agentId() == null && (conversation.sourceKind() != ChatSourceKind.CLIENT_PROJECT
                    || !binding.projectId().equals(conversation.projectId()))
                || !binding.deviceId().equals(project.deviceId())
                || !binding.clientRootId().equals(project.clientRootId())
                || !binding.rootIdentity().equals(project.rootIdentity())) {
            throw reject(principal, conversation.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目会话来源已变化，请新建会话");
        }
        return new ClientProjectBinding(binding.tenantId(), binding.ownerId(), binding.projectId(),
                selectedAgentId, binding.conversationId(), runId, binding.deviceId(),
                binding.clientRootId(), binding.rootIdentity(), binding.projectVersion(), clock.instant());
    }

    /** 历史读取核验长期来源；归档和执行快照清理不撤销原主体的历史读取权。 */
    void verifyConversation(PrincipalRef principal, Conversation conversation) {
        requireBrowserRequest(principal, conversation.id());
        if (!principal.tenantId().equals(conversation.tenantId())
                || !principal.principalId().equals(conversation.createdBy())) {
            throw reject(principal, conversation.id(), "CLIENT_PROJECT_CONVERSATION_NOT_FOUND", 404,
                    "设备项目会话不存在或不可访问");
        }
        if (conversations.workspaceProtocol(principal.tenantId(), conversation.agentId(),
                conversation.id()) != ClientProjectBinding.PROTOCOL) {
            throw reject(principal, conversation.id(), "CLIENT_PROJECT_BINDING_CORRUPT", 409,
                    "设备项目会话来源见证损坏");
        }
        var binding = bindings.conversation(principal.tenantId(), principal.principalId(), conversation.id())
                .orElseThrow(() -> reject(principal, conversation.id(), "CLIENT_PROJECT_BINDING_MISSING", 409,
                        "设备项目会话来源绑定缺失"));
        authorize(principal, "project:read", binding.projectId());
        var project = projects.find(principal.tenantId(), principal.principalId(), binding.projectId())
                .orElseThrow(() -> reject(principal, binding.projectId(), "CLIENT_PROJECT_NOT_FOUND", 404,
                        "设备项目不存在或不可访问"));
        if (!java.util.Objects.equals(binding.agentId(), conversation.agentId()) || binding.runId() != null
                || binding.agentId() == null && (conversation.sourceKind() != ChatSourceKind.CLIENT_PROJECT
                    || !binding.projectId().equals(conversation.projectId()))
                || !binding.conversationId().equals(conversation.id())
                || !project.deviceId().equals(binding.deviceId())
                || !project.clientRootId().equals(binding.clientRootId())
                || !project.rootIdentity().equals(binding.rootIdentity())) {
            throw reject(principal, conversation.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目会话来源已变化");
        }
    }

    /** 事务内锁定项目并复核会话绑定。 */
    void lock(ClientProjectBinding binding) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("设备项目首发必须使用JDBC短事务");
        }
        ClientProject project = projects.lock(binding.tenantId(), binding.ownerId(),
                binding.projectId()).orElseThrow();
        if (project.state() != ClientProject.State.ACTIVE
                || !project.deviceId().equals(binding.deviceId())
                || !project.clientRootId().equals(binding.clientRootId())
                || !project.rootIdentity().equals(binding.rootIdentity())) {
            throw new IllegalStateException("设备项目首发来源已变化");
        }
    }

    /** 与Run及用户消息同一短事务保存协议5见证。 */
    void save(ClientProjectBinding binding) {
        save(binding, false);
    }

    /** 事务内同时写入实际 Agent、设备项目见证和首代设备执行归属。 */
    void saveSelectedAgent(ClientProjectBinding binding) {
        save(binding, true);
    }

    private void save(ClientProjectBinding binding, boolean selectedAgent) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !(selectedAgent ? bindings.insertSelectedAgentRun(binding) : bindings.insertRun(binding))) {
            throw new IllegalStateException("设备项目Run来源无法原子保存");
        }
        snapshots.initialize(new PrincipalRef(binding.tenantId(), binding.ownerId(),
                binding.ownerId(), Set.of()), binding);
        if (ownership != null && runtimeIdentity != null && ownershipLease != null
                && ownership.insertInitial(binding, runtimeIdentity.instanceId(), ownershipLease).isEmpty()) {
            throw new IllegalStateException("设备项目Run首代执行归属无法原子保存");
        }
    }

    /** @return 当前Run匹配的设备项目和只读工具集合；普通Run为空 */
    ProjectRuntimeContext prepare(PrincipalRef principal, RunRecord run, UUID conversationId,
            List<ToolDefinition> authorized, boolean resume) {
        return prepare(principal, run, conversationId, authorized, null, resume);
    }

    /** 首发和审批恢复都只允许副作用前确认模式。 */
    ProjectRuntimeContext prepare(PrincipalRef principal, RunRecord run, UUID conversationId,
            List<ToolDefinition> authorized, OperationAuthorizationMode requestedMode,
            boolean resume) {
        var binding = bindings.run(principal.tenantId(), principal.principalId(), run.id())
                .orElse(null);
        if (binding == null) {
            if (runs.workspaceProtocol(run.tenantId(), run.agentId(), run.id())
                    == ClientProjectBinding.PROTOCOL) {
                throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_MISSING", 409,
                        "设备项目Run来源绑定缺失");
            }
            return null;
        }
        if (runs.workspaceProtocol(run.tenantId(), run.agentId(), run.id())
                != ClientProjectBinding.PROTOCOL) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CORRUPT", 409,
                    "设备项目Run来源见证损坏");
        }
        authorize(principal, "project:read", binding.projectId());
        var project = projects.find(principal.tenantId(), principal.principalId(), binding.projectId())
                .orElseThrow(() -> reject(principal, binding.projectId(),
                        "CLIENT_PROJECT_NOT_FOUND", 404, "设备项目不存在或不可访问"));
        if (project.state() != ClientProject.State.ACTIVE
                || !project.deviceId().equals(binding.deviceId())
                || !project.clientRootId().equals(binding.clientRootId())
                || !project.rootIdentity().equals(binding.rootIdentity())) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目Run来源已变化");
        }
        if (!principal.tenantId().equals(run.tenantId())
                || !java.util.Objects.equals(binding.agentId(), run.agentId())
                || binding.agentId() == null && (run.sourceKind() != ChatSourceKind.CLIENT_PROJECT
                    || !binding.projectId().equals(run.projectId()))
                || !binding.conversationId().equals(conversationId)
                || !binding.ownerId().equals(run.principalId())) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目Run来源不一致");
        }
        var source = bindings.conversation(principal.tenantId(), principal.principalId(),
                conversationId).orElseThrow(() -> reject(principal, conversationId,
                        "CLIENT_PROJECT_BINDING_MISSING", 409, "设备项目会话来源绑定缺失"));
        if (!sameOrigin(source, binding) || !java.util.Objects.equals(source.agentId(), binding.agentId())
                && selectedOrigin(principal, run, conversationId).isEmpty()) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目Run与会话来源不一致");
        }
        if (requestedMode != null && requestedMode != OperationAuthorizationMode.ASK_ON_EFFECT) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_AUTHORIZATION_MODE", 403,
                    "已配对设备项目只允许副作用前确认模式");
        }
        var allowed = catalog.select(principal.tenantId(), authorized);
        if (run.agentId() == null && allowed.isEmpty()) {
            throw reject(principal, run.id(), "PROJECT_CHAT_TOOLS_UNAVAILABLE", 409,
                    "设备项目工具不可用，请联系项目管理员检查固定工具目录");
        }
        snapshots.initialize(principal, binding);
        return new ProjectRuntimeContext(binding,
                allowed.stream().map(ToolDefinition::id).collect(java.util.stream.Collectors.toSet()),
                OperationAuthorizationMode.ASK_ON_EFFECT,
                exposeToolTracePayload.getAsBoolean());
    }

    /** @return 当前Run是否仍持有精确设备项目只读工具 */
    boolean allows(PrincipalRef principal, RunRecord run, UUID toolId) {
        var binding = bindings.run(principal.tenantId(), principal.principalId(), run.id())
                .orElse(null);
        if (binding == null || !principal.tenantId().equals(run.tenantId())
                || !principal.principalId().equals(run.principalId())
                || !java.util.Objects.equals(binding.agentId(), run.agentId())
                || binding.agentId() == null && (run.sourceKind() != ChatSourceKind.CLIENT_PROJECT
                    || !binding.projectId().equals(run.projectId()))
                || !ClientProjectToolCatalog.managed(principal.tenantId(), toolId)) return false;
        return projects.find(principal.tenantId(), principal.principalId(), binding.projectId())
                .filter(project -> project.state() == ClientProject.State.ACTIVE
                    && project.deviceId().equals(binding.deviceId())
                    && project.clientRootId().equals(binding.clientRootId())
                    && project.rootIdentity().equals(binding.rootIdentity()))
                .isPresent();
    }

    void cleanup(PrincipalRef principal, RunRecord run) {
        snapshots.cleanup(principal, run);
    }

    void retain(PrincipalRef principal, RunRecord run, ProjectRuntimeContext context) {
        snapshots.verify(principal, (ClientProjectBinding) context.sourceBinding());
    }

    OperationAuthorizationMode authorizationMode(PrincipalRef principal, RunRecord run) {
        return bindings.run(principal.tenantId(), principal.principalId(), run.id())
                .map(ignored -> OperationAuthorizationMode.ASK_ON_EFFECT).orElse(null);
    }

    void verifyResource(PrincipalRef principal, RunRecord run) {
        requireBrowserRequest(principal, run.id());
        if (!principal.tenantId().equals(run.tenantId())
                || !principal.principalId().equals(run.principalId())
                || runs.workspaceProtocol(run.tenantId(), run.agentId(), run.id()) != ClientProjectBinding.PROTOCOL) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CORRUPT", 409,
                    "设备项目Run来源见证损坏");
        }
        var binding = bindings.run(principal.tenantId(), principal.principalId(), run.id())
                .orElseThrow(() -> reject(principal, run.id(), "CLIENT_PROJECT_BINDING_MISSING",
                        409, "设备项目Run来源绑定缺失"));
        if (!java.util.Objects.equals(binding.agentId(), run.agentId()) || !run.id().equals(binding.runId())
                || binding.agentId() == null && (run.sourceKind() != ChatSourceKind.CLIENT_PROJECT
                    || !binding.projectId().equals(run.projectId()))) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目Run来源不一致");
        }
        // 按轮选择 Agent 时以 Run 的持久消息关联找到原会话，继续核对原设备、目录和 owner。
        var conversation = (binding.agentId() == null
                ? conversations.findProjectConversation(principal.tenantId(), principal.principalId(),
                    ChatSourceKind.CLIENT_PROJECT, binding.projectId(), binding.conversationId())
                : conversations.findByTenantAndAgentAndId(principal.tenantId(), run.agentId(), binding.conversationId())
                        .or(() -> selectedOrigin(principal, run, binding.conversationId())))
                .orElseThrow(() -> reject(principal, run.id(),
                        "CLIENT_PROJECT_BINDING_MISSING", 409, "设备项目Run原会话缺失"));
        verifyConversation(principal, conversation);
        var source = bindings.conversation(principal.tenantId(), principal.principalId(), conversation.id())
                .orElseThrow();
        if (!sameOrigin(source, binding)) {
            throw reject(principal, run.id(), "CLIENT_PROJECT_BINDING_CONFLICT", 409,
                    "设备项目Run来源已变化");
        }
        // 派生资源读取依赖长期见证；执行快照由 prepare/retain 单独核验，终态清理后仍可查历史。
    }

    /**
     * 只读核验设备项目会话归属的项目当前是否仍处于 {@code ACTIVE} 状态且绑定身份未漂移。
     *
     * <p>仅查询持久化元数据而不加项目行锁，避免在会话锁内与 {@link #lock(ClientProjectBinding)}
     * 形成反向锁序；用于阻止已归档或设备根身份已变化的设备项目会话在中途延迟补绑额外参考资料。</p>
     *
     * @param principal 已认证可信主体
     * @param conversation 已完成归属核验的设备项目会话
     * @return 设备项目存在、处于活动状态且设备与根身份一致时返回 {@code true}
     */
    boolean isProjectActive(PrincipalRef principal, Conversation conversation) {
        var binding = bindings.conversation(principal.tenantId(), principal.principalId(), conversation.id()).orElse(null);
        if (binding == null) {
            return false;
        }
        var project = projects.find(principal.tenantId(), principal.principalId(), binding.projectId()).orElse(null);
        return project != null
                && project.state() == ClientProject.State.ACTIVE
                && project.deviceId().equals(binding.deviceId())
                && project.clientRootId().equals(binding.clientRootId())
                && project.rootIdentity().equals(binding.rootIdentity());
    }

    public List<Conversation> listConversations(PrincipalRef principal, UUID projectId,
            ConversationPageRequest page) {
        requireProject(principal, projectId, "project:read");
        authorize(principal, "agent:read", projectId);
        return bindings.listConversations(principal.tenantId(), principal.principalId(),
                projectId, page);
    }

    /**
     * 读取已登记设备项目中的历史会话。
     *
     * <p>项目和会话均按认证主体的租户及所有者过滤，不能使用路由项目标识替换来源见证。</p>
     *
     * @param principal 已认证主体
     * @param projectId 路由中的项目标识
     * @param conversationId 路由中的会话标识
     * @return 与固定项目来源一致的会话
     */
    public Conversation conversation(PrincipalRef principal, UUID projectId, UUID conversationId) {
        requireProject(principal, projectId, "project:read");
        var binding = bindings.conversation(principal.tenantId(), principal.principalId(),
                conversationId).orElse(null);
        if (binding == null || !binding.projectId().equals(projectId)) {
            throw reject(principal, conversationId, "CLIENT_PROJECT_CONVERSATION_NOT_FOUND",
                    404, "设备项目会话不存在或不可访问");
        }
        var found = binding.agentId() == null
                ? conversations.findProjectConversation(principal.tenantId(), principal.principalId(),
                        ChatSourceKind.CLIENT_PROJECT, projectId, conversationId)
                : conversations.findByTenantAndAgentAndId(principal.tenantId(), binding.agentId(), conversationId);
        return found.orElseThrow(() -> reject(principal, conversationId,
                        "CLIENT_PROJECT_CONVERSATION_NOT_FOUND", 404,
                        "设备项目会话不存在或不可访问"));
    }

    /**
     * 创建固定设备项目会话，并只授予固定目录中的读写工具；应用工具仍受 HIGH 审批。
     */
    public Conversation createConversation(PrincipalRef principal, UUID projectId, UUID agentId,
            UUID requestId) {
        ClientProject project = requireProject(principal, projectId, "project:read");
        authorize(principal, "agent:read", projectId);
        authorize(principal, "agent:run", projectId);
        authorize(principal, "project:manage", projectId);
        authorize(principal, "tool:grant", projectId);
        if (agents.findByTenantAndId(principal.tenantId(), agentId).isEmpty()) {
            throw reject(principal, projectId, "CLIENT_PROJECT_AGENT_NOT_FOUND", 404,
                    "Agent不存在或不可访问");
        }
        return transaction.execute(status -> {
            var existing = bindings.conversation(principal.tenantId(),
                    principal.principalId(), requestId).orElse(null);
            if (existing != null) {
                if (!existing.projectId().equals(projectId)
                        || !java.util.Objects.equals(existing.agentId(), agentId)) {
                    throw reject(principal, requestId, "CLIENT_PROJECT_REQUEST_CONFLICT",
                            409, "同一请求编号已用于其他设备项目会话");
                }
                return conversations.findByTenantAndAgentAndId(principal.tenantId(), agentId,
                        requestId).orElseThrow(() -> reject(principal, requestId,
                                "CLIENT_PROJECT_CONVERSATION_NOT_FOUND", 404,
                                "设备项目会话不存在或不可访问"));
            }
            Instant now = clock.instant();
            ensureTools(principal, projectId, agentId);
            var conversation = new Conversation(requestId, principal.tenantId(), agentId,
                    Conversation.DEFAULT_TITLE, principal.principalId(), now, now);
            conversations.save(principal.tenantId(), conversation);
            ClientProjectBinding binding = new ClientProjectBinding(principal.tenantId(),
                    principal.principalId(), project.id(), agentId, conversation.id(), null,
                    project.deviceId(), project.clientRootId(), project.rootIdentity(),
                    project.version(), now);
            if (!bindings.insertConversation(binding)) {
                throw new IllegalStateException("设备项目会话绑定冲突");
            }
            audit(principal, projectId, "CLIENT_PROJECT_CONVERSATION_CREATE", "SUCCEEDED");
            return conversation;
        });
    }

    /**
     * 创建原生设备项目会话，幂等标识不用于授予工具或替换已登记设备根。
     * @param principal 已认证主体
     * @param projectId 归属于当前主体的设备项目
     * @param requestId 同一次创建操作的幂等标识
     * @return 固定设备项目来源的会话
     */
    public Conversation createProjectChat(PrincipalRef principal, UUID projectId, UUID requestId) {
        Objects.requireNonNull(requestId, "请求编号不能为空");
        ClientProject source = requireProject(principal, projectId, "project:read");
        authorize(principal, "agent:run", projectId);
        UUID conversationId = UUID.nameUUIDFromBytes(("cm-agent/client-project-chat/v1/" + principal.tenantId()
                + "/" + principal.principalId() + "/" + projectId + "/" + requestId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // 复用受控目录的安装权限和审计，无需登记任何 Agent 或 grant。
        if (source.state() == ClientProject.State.ACTIVE && !catalog.hasProjectReadTool(principal.tenantId())) {
            catalog.install(principal);
        }
        return transaction.execute(status -> {
            var project = projects.lock(principal.tenantId(), principal.principalId(), projectId)
                    .orElseThrow(() -> reject(principal, projectId, "CLIENT_PROJECT_NOT_FOUND", 404, "设备项目不存在或不可访问"));
            if (project.state() != ClientProject.State.ACTIVE || !project.deviceId().equals(source.deviceId())
                    || !project.clientRootId().equals(source.clientRootId()) || !project.rootIdentity().equals(source.rootIdentity()))
                throw reject(principal, projectId, "CLIENT_PROJECT_BINDING_CONFLICT", 409, "设备项目来源已变化，请刷新后重试");
            var existing = conversations.findProjectConversation(principal.tenantId(), principal.principalId(),
                    ChatSourceKind.CLIENT_PROJECT, projectId, conversationId);
            if (existing.isPresent()) return existing.get();
            Instant now = clock.instant();
            var conversation = new Conversation(conversationId, principal.tenantId(), null, Conversation.DEFAULT_TITLE,
                    principal.principalId(), now, now, ChatSourceKind.CLIENT_PROJECT, projectId);
            // 首次记录与设备根身份必须共享事务，不能先发布无来源见证的会话。
            conversations.saveWithWorkspaceProtocol(principal.tenantId(), conversation, ClientProjectBinding.PROTOCOL);
            var binding = new ClientProjectBinding(principal.tenantId(), principal.principalId(), projectId, null,
                    conversationId, null, project.deviceId(), project.clientRootId(), project.rootIdentity(), project.version(), now);
            if (!bindings.insertConversation(binding)) throw new IllegalStateException("设备项目会话绑定冲突");
            audit(principal, projectId, "CLIENT_PROJECT_CONVERSATION_CREATE", "SUCCEEDED");
            return conversation;
        });
    }

    private void ensureTools(PrincipalRef principal, UUID projectId, UUID agentId) {
        List<ToolDefinition> available = catalog.install(principal);
        Set<UUID> granted = grants.listByTenantAndAgent(principal.tenantId(), agentId).stream()
                .filter(ToolGrant::granted).map(ToolGrant::toolId)
                .collect(java.util.stream.Collectors.toSet());
        for (ToolDefinition tool : available) {
            if (granted.contains(tool.id())) continue;
            var existing = grants.listByTenantAgentAndTool(principal.tenantId(), agentId,
                    tool.id()).stream().findFirst().orElse(null);
            if (existing != null) grants.delete(principal.tenantId(), agentId, tool.id());
            grants.save(new ToolGrant(principal.tenantId(), tool.id(), agentId, null, true));
            agents.addToolToAgent(principal.tenantId(), agentId, tool.id());
            audit.appendControlled(principal.tenantId(), principal.principalId(),
                    "CLIENT_PROJECT_AGENT_TOOL_GRANT", "TOOL", tool.id().toString(),
                    "SUCCEEDED", "project=" + projectId + " agent=" + agentId
                            + " tool=" + tool.name());
        }
    }

    private void requireBrowserRequest(PrincipalRef principal, UUID resourceId) {
        if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()
                instanceof org.springframework.web.context.request.ServletRequestAttributes attributes
                && (boundary == null || !boundary.permits(attributes.getRequest()))) {
            throw reject(principal, resourceId, "CLIENT_PROJECT_REQUEST_REQUIRED", 403,
                    "请从已配置的设备项目控制台读取项目资源");
        }
    }

    private ClientProject requireProject(PrincipalRef principal, UUID projectId, String permission) {
        authorize(principal, permission, projectId);
        return projects.find(principal.tenantId(), principal.principalId(), projectId)
                .orElseThrow(() -> reject(principal, projectId, "CLIENT_PROJECT_NOT_FOUND", 404,
                        "设备项目不存在或不可访问"));
    }

    private void authorize(PrincipalRef principal, String permission, UUID resourceId) {
        if (!permissions.check(principal, permission).allowed()) {
            throw reject(principal, resourceId, "CLIENT_PROJECT_FORBIDDEN", 403,
                    "当前账号缺少设备项目操作权限");
        }
    }

    private LocalProjectAccessException reject(PrincipalRef principal, UUID resourceId,
            String code, int status, String message) {
        String errorId = UUID.randomUUID().toString();
        audit.appendControlled(principal.tenantId(), principal.principalId(),
                "CLIENT_PROJECT_RUN_ACCESS", "CLIENT_PROJECT", resourceId.toString(), "DENIED",
                "errorCode=" + code + " errorId=" + errorId);
        return new LocalProjectAccessException(code, errorId, status, message);
    }

    private void audit(PrincipalRef principal, UUID resourceId, String action, String status) {
        audit.appendControlled(principal.tenantId(), principal.principalId(), action,
                "CLIENT_PROJECT", resourceId.toString(), status, "设备项目显式操作");
    }

    private static boolean sameOrigin(ClientProjectBinding first, ClientProjectBinding second) {
        return first.tenantId().equals(second.tenantId())
                && first.ownerId().equals(second.ownerId())
                && first.conversationId().equals(second.conversationId())
                && first.projectId().equals(second.projectId())
                && first.deviceId().equals(second.deviceId())
                && first.clientRootId().equals(second.clientRootId())
                && first.rootIdentity().equals(second.rootIdentity())
                && first.projectVersion() == second.projectVersion();
    }

    /** 只有服务端在首发固定过选择的 Run 才允许与原会话的 Agent 不同。 */
    private java.util.Optional<Conversation> selectedOrigin(PrincipalRef principal, RunRecord run, UUID conversationId) {
        return runs.conversationExecutionScope(principal.tenantId(), run.id())
                .filter(scope -> scope == com.cmagent.core.domain.ConversationExecutionScope.AGENT)
                .flatMap(scope -> conversations.findByRun(principal.tenantId(), run.id()))
                .filter(candidate -> conversationId.equals(candidate.id()));
    }
}
