package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.SensitiveDataRedactor;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.*;

/** 本机项目登记和显式文件读取；原生窗口/文件I/O不占用数据库事务。 */
public final class LocalProjectService {
    /** owner过滤先于分页的长期项目仓储。 */ private final LocalProjectRepository projects;
    /** 仅保存认证加密信封的根仓储。 */ private final LocalProjectRootRepository roots;
    /** 固定会话/Run来源，与旧工作区选择分开。 */ private final LocalProjectBindingRepository bindings;
    /** 现有会话元数据，与项目绑定在同一短事务创建。 */ private final ConversationRepository conversations;
    /** Agent必须属于可信租户，不能从请求另指定tenant。 */ private final AgentDefinitionRepository agents;
    /** 固定项目工具目录；新项目会话据此为所选 Agent 准备当前发布兼容的工具。 */ private final LocalProjectToolCatalog toolCatalog;
    /** Agent 级工具授权关系；项目 Run 仍会再次冻结精确工具 ID。 */ private final ToolGrantRepository toolGrants;
    /** 共享严格权限/归属/错误边界。 */ private final LocalProjectAccessService access;
    /** 仅从真实原生选择结果消费授权。 */ private final LocalProjectSelections selections;
    /** 认证根密文，不允许客户端路径登记。 */ private final LocalProjectRootCipher cipher;
    /** 有界普通文本访问原语。 */ private final LocalProjectFiles files;
    /** 整份文本脱敏后才切片，避免密钥跨页边界泄露。 */ private final SensitiveDataRedactor redactor;
    /** 和元数据更新共享的严格审计。 */ private final AuditAppender audit;
    /** 只包元数据和审计，禁止把I/O或原生窗口放入事务。 */ private final TransactionTemplate transactions;
    /** 可信时钟，不读取客户端创建时间。 */ private final Clock clock;
    /** 本实例固定执行节点。 */ private final String nodeId;
    /** 可选项目外只读参考资料选择编排，由 Spring 生产环境按需装配，不影响旧单测构造器。 */
    private WorkspaceSelectionService workspaceSelections;

    @org.springframework.beans.factory.annotation.Autowired
    void configureWorkspaceSelections(org.springframework.beans.factory.ObjectProvider<WorkspaceSelectionService> provider) {
        this.workspaceSelections = provider.getIfAvailable();
    }

    LocalProjectService(LocalProjectRepository projects, LocalProjectRootRepository roots,
            LocalProjectBindingRepository bindings, ConversationRepository conversations, AgentDefinitionRepository agents,
            LocalProjectToolCatalog toolCatalog, ToolGrantRepository toolGrants,
            LocalProjectAccessService access, LocalProjectSelections selections, LocalProjectRootCipher cipher,
            LocalProjectFiles files, SensitiveDataRedactor redactor, AuditAppender audit,
            TransactionTemplate transactions, Clock clock, String nodeId) {
        this.projects = projects; this.roots = roots; this.bindings = bindings; this.conversations = conversations;
        this.agents = agents; this.toolCatalog = toolCatalog; this.toolGrants = toolGrants;
        this.access = access; this.selections = selections; this.cipher = cipher;
        this.files = files; this.redactor = redactor; this.audit = audit; this.transactions = transactions;
        this.clock = clock; this.nodeId = nodeId;
    }

    /** @param principal 认证主体 @param page 已验证的复合游标 @param archived 是否包含已归档项目 @return 当前owner的项目页 */
    public List<View> list(PrincipalRef principal, LocalProjectPageRequest page, boolean archived) {
        access.authorize(principal, "project:read", null);
        try { return projects.list(principal.tenantId(), principal.principalId(), page, archived).stream().map(LocalProjectService::view).toList(); }
        catch (RuntimeException failure) { throw access.infrastructure(principal, null, "PROJECT_LIST", failure); }
    }

    /** @param principal 认证主体 @param projectId 项目标识 @return 不含绝对路径的项目元数据 */
    public View get(PrincipalRef principal, UUID projectId) { return view(access.project(principal, projectId, "project:read")); }

    /** @param principal 认证主体 @param projectId 已登记项目 @param page 稳定会话游标 @return 当前owner的项目会话，归档历史可读取且不打开本机根 */
    public List<Conversation> listConversations(PrincipalRef principal, UUID projectId, ConversationPageRequest page) {
        access.project(principal, projectId, "project:read");
        access.authorize(principal, "agent:read", projectId);
        try { return bindings.listConversations(principal.tenantId(), principal.principalId(), projectId, page); }
        catch (RuntimeException failure) { throw access.infrastructure(principal, projectId, "PROJECT_CONVERSATION_LIST", failure); }
    }

    /** @param principal 认证主体 @param projectId 路由项目 @param conversationId 路由会话 @return 固定Agent的会话元数据，消息/审批服务仍须核验来源见证 */
    public Conversation conversation(PrincipalRef principal,UUID projectId,UUID conversationId) {
        access.project(principal,projectId,"project:read");
        try {
            var binding=bindings.conversation(principal.tenantId(),principal.principalId(),conversationId).orElse(null);
            if(binding==null||!binding.projectId().equals(projectId))throw access.reject(principal,conversationId,"PROJECT_RESOURCE_NOT_FOUND",404,"项目会话不存在或不可访问");
            var found = binding.agentId() == null
                    ? conversations.findProjectConversation(principal.tenantId(), principal.principalId(),
                            ChatSourceKind.LOCAL_PROJECT, projectId, conversationId)
                    : conversations.findByTenantAndAgentAndId(principal.tenantId(),binding.agentId(),conversationId);
            return found
                    .orElseThrow(()->access.reject(principal,conversationId,"PROJECT_RESOURCE_NOT_FOUND",404,"项目会话不存在或不可访问"));
        }catch(LocalProjectAccessException failure){throw failure;}
        catch(RuntimeException failure){throw access.infrastructure(principal,conversationId,"PROJECT_CONVERSATION_GET",failure);}
    }

    /**
     * 消费一次原生选择并登记固定根。重复选择同一活动根时复用项目，持久化失败需重新选择。
     * @param principal 认证主体
     * @param requestId 原明确选择动作编号
     * @param ticketId 同主体原生选择票据
     * @param name 展示名，不用作路径
     * @return 已登记私有项目
     */
    public View create(PrincipalRef principal, UUID requestId, UUID ticketId, String name) {
        access.authorize(principal, "project:manage", requestId);
        requireName(principal, requestId, name);
        var root = selections.consume(principal, requestId, ticketId);
        UUID id = UUID.randomUUID();
        try {
            files.list(root, "", null, 1);
            return transactions.execute(status -> {
                var existing = reusableProject(principal, root);
                if (existing.isPresent()) {
                    audit(principal, existing.get().id(), "PROJECT_RESELECT");
                    return view(existing.get());
                }
                Instant now = clock.instant();
                var protectedRoot = cipher.seal(principal, UUID.randomUUID(), root, now);
                var project = new LocalProject(id, principal.tenantId(), principal.principalId(), name, nodeId,
                        protectedRoot.id(), protectedRoot.identity(), LocalProject.State.ACTIVE, 1, now, now);
                if (!roots.insertRoot(protectedRoot) || !projects.insert(project)) throw new IllegalStateException("项目登记冲突");
                audit(principal, id, "PROJECT_CREATE");
                return view(project);
            });
        } catch (LocalProjectFileException failure) { throw access.fileFailure(principal, id, failure); }
        catch (LocalProjectAccessException failure) { throw failure; }
        catch (Exception failure) { throw access.infrastructure(principal, id, "PROJECT_CREATE", failure); }
    }

    private Optional<LocalProject> reusableProject(PrincipalRef principal, LocalProjectDirectoryTickets.Root root) {
        String identity = LocalProjectRootCipher.digest(root.identity());
        // 文件对象移动后身份可能不变。只比较解密后的固定路径，不重新开目录或改写旧会话的根。
        return projects.lockRegistrationCandidates(principal.tenantId(), principal.principalId(), nodeId, identity).stream()
                .filter(project -> {
                    var record = roots.root(principal.tenantId(), principal.principalId(), project.rootBindingId()).orElseThrow();
                    if (!identity.equals(record.identity())) throw new IllegalStateException("项目根身份见证不一致");
                    return cipher.open(principal, record).directory().equals(root.directory());
                }).findFirst();
    }

    /** @param principal 认证主体 @param projectId 项目标识 @param expectedVersion 页面已读取版本 @param name 新展示名 @return 新元数据，不移动目录 */
    public View rename(PrincipalRef principal, UUID projectId, long expectedVersion, String name) {
        requireName(principal, projectId, name);
        access.project(principal, projectId, "project:manage");
        try {
            return transactions.execute(status -> {
                if (!projects.rename(principal.tenantId(), principal.principalId(), projectId, expectedVersion, name, clock.instant()))
                    throw new VersionConflict();
                audit(principal, projectId, "PROJECT_RENAME");
                return view(projects.find(principal.tenantId(), principal.principalId(), projectId).orElseThrow());
            });
        } catch (VersionConflict failure) {
            // 拒绝审计必须在业务短事务退出后写入，否则随CAS失败回滚会丢失安全拒绝记录。
            throw access.reject(principal, projectId, "PROJECT_VERSION_CONFLICT", 409, "项目已变化或已归档，请刷新后重试");
        } catch (LocalProjectAccessException failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, projectId, "PROJECT_RENAME", failure); }
    }

    /**
     * 兼容项目管理页创建会话时显式准备固定项目工具。
     * @param principal 认证主体
     * @param projectId 已登记项目
     * @param agentId 当前租户内固定Agent
     * @return 新会话元数据；正文不在此处自动读取
     */
    public Conversation createConversation(PrincipalRef principal, UUID projectId, UUID agentId) {
        return createConversation(principal, projectId, agentId, null);
    }

    /**
     * 创建原生项目会话；请求编号只用于幂等，不授予项目工具或改变旧 Agent 会话。
     * @param principal 已认证主体
     * @param projectId 已登记项目
     * @param requestId 同一次创建请求的幂等标识
     * @return 项目来源和绑定均已原子保存的会话
     */
    public Conversation createProjectChat(PrincipalRef principal, UUID projectId, UUID requestId) {
        Objects.requireNonNull(requestId, "请求编号不能为空");
        var scope = access.scope(principal, projectId, "project:read");
        access.authorize(principal, "agent:run", projectId);
        UUID conversationId = UUID.nameUUIDFromBytes(("cm-agent/project-chat/v1/" + principal.tenantId()
                + "/" + principal.principalId() + "/" + projectId + "/" + requestId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            // 固定目录仍由已有管理及授权权限安装，目录已准备的租户无需重复登记。
            // 安装事务先结束再锁项目，避免多个实例持有不同项目行时竞争同一租户目录。
            if (scope.project().state() == LocalProject.State.ACTIVE
                    && !toolCatalog.hasProjectReadTool(principal.tenantId())) {
                toolCatalog.install(principal);
            }
            return transactions.execute(status -> {
                var project = projects.lock(principal.tenantId(), principal.principalId(), projectId)
                        .orElseThrow(VersionConflict::new);
                if (project.state() != LocalProject.State.ACTIVE || !project.rootBindingId().equals(scope.project().rootBindingId())
                        || !project.rootIdentity().equals(scope.project().rootIdentity()) || !nodeId.equals(project.nodeId()))
                    throw new VersionConflict();
                var existing = conversations.findProjectConversation(principal.tenantId(), principal.principalId(),
                        com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT, projectId, conversationId);
                if (existing.isPresent()) return existing.get();
                Instant now = clock.instant();
                var conversation = new Conversation(conversationId, principal.tenantId(), null, Conversation.DEFAULT_TITLE,
                        principal.principalId(), now, now, com.cmagent.core.domain.ChatSourceKind.LOCAL_PROJECT, projectId);
                // 来源头与根绑定必须在同一事务落库，避免项目会话被旧读取路径当作普通会话。
                conversations.saveWithWorkspaceProtocol(principal.tenantId(), conversation, LocalProjectBinding.PROTOCOL);
                if (!bindings.insertConversation(new LocalProjectBinding(principal.tenantId(), principal.principalId(),
                        projectId, null, conversationId, null, project.rootBindingId(), project.rootIdentity(),
                        project.nodeId(), project.version(), now))) throw new IllegalStateException("项目会话绑定冲突");
                audit(principal, projectId, "PROJECT_CONVERSATION_CREATE");
                return conversation;
            });
        } catch (VersionConflict failure) {
            throw access.reject(principal, projectId, "PROJECT_BINDING_CONFLICT", 409, "项目来源已变化，请刷新后重试");
        } catch (LocalProjectAccessException failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, projectId, "PROJECT_CONVERSATION_CREATE", failure); }
    }

    /**
     * 创建固定项目会话。携带请求编号的聊天入口只验证已有工具授权；同一请求重试返回原会话。
     * @param principal 认证主体
     * @param projectId 已登记并通过归属校验的项目
     * @param agentId 当前租户内已选 Agent
     * @param requestId 同一次新建操作的幂等编号，缺省时保留旧管理入口行为
     * @return 原会话或新会话元数据
     */
    public Conversation createConversation(PrincipalRef principal, UUID projectId, UUID agentId, UUID requestId) {
        return createAgentConversation(principal, projectId, agentId, requestId, false, null);
    }

    /**
     * 创建普通 Chat 的项目会话，保留原项目和目录；初始 Agent 不会因此获授项目工具。
     *
     * @param principal 当前认证主体
     * @param projectId 已登记的服务端项目
     * @param agentId 初始 Agent
     * @param requestId 幂等编号
     * @return 与原项目原子绑定的新会话
     */
    public Conversation createSelectedAgentConversation(PrincipalRef principal, UUID projectId, UUID agentId, UUID requestId) {
        return createSelectedAgentConversation(principal, projectId, agentId, requestId, null);
    }

    /**
     * 创建普通 Chat 的项目会话并可选绑定项目外只读额外参考资料（仅接受 {@code NONE}/{@code SELECTED}/{@code IMPORTED}）。
     *
     * <p>必须先完成项目绑定（写入 {@code workspace_protocol=4}），再在同一短事务中保存额外参考资料元数据，
     * 既保证原项目绑定护栏生效，又确保项目会话与额外参考资料原子落库。</p>
     *
     * @param principal 当前认证主体
     * @param projectId 已登记的服务端项目
     * @param agentId 初始 Agent
     * @param requestId 幂等编号
     * @param workspaceSelection 可选项目外额外参考资料选择，为空或 {@code NONE} 时不附加额外参考资料
     * @return 与原项目原子绑定的新会话
     */
    public Conversation createSelectedAgentConversation(PrincipalRef principal, UUID projectId, UUID agentId,
            UUID requestId, WorkspaceSelection workspaceSelection) {
        return createAgentConversation(principal, projectId, agentId, java.util.Objects.requireNonNull(requestId),
                true, workspaceSelection);
    }

    private Conversation createAgentConversation(PrincipalRef principal, UUID projectId, UUID agentId, UUID requestId,
            boolean selectedAgent, WorkspaceSelection workspaceSelection) {
        var scope = access.scope(principal, projectId, "project:read");
        access.authorize(principal, "agent:read", projectId);
        access.authorize(principal, "agent:run", projectId);
        if (workspaceSelection != null && workspaceSelection.mode() != WorkspaceSelection.Mode.NONE) {
            if (workspaceSelection.mode() == WorkspaceSelection.Mode.DEFAULT) {
                throw access.reject(principal, projectId, "PROJECT_WORKSPACE_INVALID", 400,
                        "项目会话额外参考资料不支持沿用 Agent 默认配置，请选择指定目录、本机导入或不使用");
            }
            if (workspaceSelections == null) {
                throw new IllegalStateException("当前服务未装配工作区选择能力");
            }
        }
        if (requestId == null) {
            // 旧管理客户端依赖自动准备工具，必须保留原权限门禁；聊天入口不修改授权。
            access.authorize(principal, "project:manage", projectId);
            access.authorize(principal, "tool:grant", projectId);
        }
        try {
            var agent = requireAgent(principal, projectId, agentId);
            // 编号只有幂等用途。会话 ID 由服务端按可信主体及固定项目上下文派生，不能由请求覆盖已有会话。
            UUID conversationId = requestId == null ? UUID.randomUUID() : conversationId(principal, projectId, agentId, requestId);
            return transactions.execute(status -> {
                var project = projects.lock(principal.tenantId(), principal.principalId(), projectId).orElseThrow(VersionConflict::new);
                if (project.state() != LocalProject.State.ACTIVE || !project.rootBindingId().equals(scope.project().rootBindingId())
                        || !project.rootIdentity().equals(scope.project().rootIdentity()) || !nodeId.equals(project.nodeId()))
                    throw new VersionConflict();
                if (requestId != null) {
                    var existing = conversations.findByTenantAndAgentAndId(principal.tenantId(), agentId, conversationId);
                    if (existing.isPresent()) return requireOriginalConversation(principal, project, existing.get());
                    if (!agent.enabled() || !selectedAgent && !toolCatalog.hasReadGrant(principal.tenantId(), agentId,
                            toolGrants.listByTenantAndAgent(principal.tenantId(), agentId))) throw new AgentNotReady();
                } else {
                    ensureProjectTools(principal, projectId, agentId, true);
                }
                Instant now = clock.instant();
                var conversation = new Conversation(conversationId, principal.tenantId(), agentId, Conversation.DEFAULT_TITLE,
                        principal.principalId(), now, now);
                conversations.save(principal.tenantId(), conversation);
                if (!bindings.insertConversation(new LocalProjectBinding(principal.tenantId(), principal.principalId(),
                        project.id(), agentId, conversation.id(), null, project.rootBindingId(), project.rootIdentity(),
                        project.nodeId(), project.version(), now))) throw new IllegalStateException("项目会话绑定冲突");
                // 项目绑定落库后再保存项目外参考资料元数据，不改写 conversations.workspace_protocol（保持为 4）。
                if (workspaceSelection != null && workspaceSelection.mode() != WorkspaceSelection.Mode.NONE) {
                    var extraBinding = workspaceSelections.newProjectConversation(principal, agentId, conversation.id(), workspaceSelection);
                    if (extraBinding != null) {
                        workspaceSelections.saveNewConversation(extraBinding);
                    }
                }
                audit(principal, projectId, "PROJECT_CONVERSATION_CREATE");
                return conversation;
            });
        } catch (VersionConflict failure) {
            throw access.reject(principal, projectId, "PROJECT_BINDING_CONFLICT", 409, "项目会话来源已变化，请刷新后重试");
        } catch (AgentNotReady failure) {
            throw access.reject(principal, projectId, "PROJECT_AGENT_NOT_READY", 409, selectedAgent
                    ? "所选 Agent 未启用，请选择已启用的 Agent"
                    : "所选 Agent 未启用或尚未准备项目工具，请选择已配置的 Agent");
        } catch (LocalProjectAccessException | com.cmagent.core.runtime.WorkspaceContextException | DeferredWorkspaceFailure failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, projectId, "PROJECT_CONVERSATION_CREATE", failure); }
    }

    /**
     * 供有管理权限的部署主体预置 Agent 的固定项目工具；普通聊天入口只消费已存在的授权。
     * @param principal 认证管理主体
     * @param agentId 当前租户内明确选择的 Agent
     */
    public void prepareAgentTools(PrincipalRef principal, UUID agentId) {
        access.authorize(principal, "project:manage", agentId);
        access.authorize(principal, "tool:grant", agentId);
        try {
            requireAgent(principal, agentId, agentId);
            transactions.executeWithoutResult(status -> ensureProjectTools(principal, agentId, agentId, false));
        } catch (LocalProjectAccessException failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, agentId, "PROJECT_AGENT_TOOLS_PREPARE", failure); }
    }

    /**
     * 查询指定 Agent 当前已授权的本机项目工具能力档位。
     *
     * <p>只需 {@code project:read} 与 {@code agent:read} 权限，便于聊天页在普通成员切换 Agent 时
     * 提前展示是否具备项目文件访问能力，而不会向模型静默发送无工具请求。同时返回当前主体是否拥有
     * 修改权限（{@code project:manage} 且 {@code tool:grant}），供页面决定展示“一键开启”还是“联系管理员”。</p>
     *
     * @param principal 当前已认证主体
     * @param agentId   当前租户内的目标 Agent 标识
     * @return Agent 当前的项目工具档位与读写状态视图
     */
    public AgentProjectToolsView agentProjectTools(PrincipalRef principal, UUID agentId) {
        access.authorize(principal, "project:read", agentId);
        access.authorize(principal, "agent:read", agentId);
        try {
            requireAgent(principal, agentId, agentId);
            return buildAgentProjectToolsView(principal, agentId);
        } catch (LocalProjectAccessException failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, agentId, "PROJECT_AGENT_TOOLS_READ", failure); }
    }

    /**
     * 按能力档位同步指定 Agent 的固定本机项目工具授权（只增删本机项目受管工具，不触碰其他业务工具）。
     *
     * <p>当目标档位非 {@link LocalProjectToolCatalog.ProjectToolProfile#NONE} 时会自动幂等登记固定目录，
     * 终端用户无需再先到工具管理页手工点击“登记固定项目工具目录”。所有授权与撤销在同一短事务中落库并记录审计。</p>
     *
     * @param principal 当前具备项目管理与工具授权权限的认证主体
     * @param agentId   当前租户内的目标 Agent 标识
     * @param profile   目标项目能力档位，不能为 {@code null}
     * @return 同步生效后的最新项目工具档位视图
     */
    public AgentProjectToolsView updateAgentProjectTools(PrincipalRef principal,
                                                         UUID agentId,
                                                         LocalProjectToolCatalog.ProjectToolProfile profile) {
        Objects.requireNonNull(profile, "项目能力档位不能为空");
        access.authorize(principal, "project:manage", agentId);
        access.authorize(principal, "tool:grant", agentId);
        try {
            requireAgent(principal, agentId, agentId);
            // 目标档位需要项目工具时自动幂等登记目录，省去手工前置步骤。
            List<ToolDefinition> installed = profile == LocalProjectToolCatalog.ProjectToolProfile.NONE
                    ? List.of()
                    : toolCatalog.install(principal);
            Map<LocalProjectToolCatalog.Kind, ToolDefinition> definitionsByKind = new LinkedHashMap<>();
            for (ToolDefinition tool : installed) {
                LocalProjectToolCatalog.kind(principal.tenantId(), tool.id())
                        .ifPresent(kind -> definitionsByKind.put(kind, tool));
            }
            return transactions.execute(status -> {
                Set<LocalProjectToolCatalog.Kind> desired = profile.kinds();
                List<ToolGrant> currentGrants = toolGrants.listByTenantAndAgent(principal.tenantId(), agentId);
                Map<UUID, ToolGrant> grantByToolId = new LinkedHashMap<>();
                for (ToolGrant grant : currentGrants) {
                    grantByToolId.put(grant.toolId(), grant);
                }
                for (LocalProjectToolCatalog.Kind kind : LocalProjectToolCatalog.Kind.values()) {
                    UUID toolId = LocalProjectToolCatalog.id(principal.tenantId(), kind);
                    ToolGrant existing = grantByToolId.get(toolId);
                    if (desired.contains(kind)) {
                        if (existing != null && existing.granted()) {
                            // 补齐可能缺失的 Agent toolIds 冗余关联，保持仓储视图一致。
                            agents.addToolToAgent(principal.tenantId(), agentId, toolId);
                            continue;
                        }
                        if (existing != null) {
                            toolGrants.delete(principal.tenantId(), agentId, toolId);
                        }
                        toolGrants.save(new ToolGrant(principal.tenantId(), toolId, agentId, null, true));
                        agents.addToolToAgent(principal.tenantId(), agentId, toolId);
                        ToolDefinition def = definitionsByKind.get(kind);
                        audit.appendControlled(principal.tenantId(), principal.principalId(),
                                "PROJECT_AGENT_TOOL_GRANT", "TOOL", toolId.toString(), "SUCCEEDED",
                                "profile=" + profile.name() + " agent=" + agentId
                                        + " tool=" + (def != null ? def.name() : kind.toolName()));
                    } else if (existing != null) {
                        toolGrants.delete(principal.tenantId(), agentId, toolId);
                        agents.removeToolFromAgent(principal.tenantId(), agentId, toolId);
                        audit.appendControlled(principal.tenantId(), principal.principalId(),
                                "PROJECT_AGENT_TOOL_REVOKE", "TOOL", toolId.toString(), "SUCCEEDED",
                                "profile=" + profile.name() + " agent=" + agentId + " tool=" + kind.toolName());
                    }
                }
                return buildAgentProjectToolsView(principal, agentId);
            });
        } catch (LocalProjectAccessException failure) { throw failure; }
        catch (RuntimeException failure) { throw access.infrastructure(principal, agentId, "PROJECT_AGENT_TOOLS_UPDATE", failure); }
    }

    private AgentProjectToolsView buildAgentProjectToolsView(PrincipalRef principal, UUID agentId) {
        List<ToolGrant> grants = toolGrants.listByTenantAndAgent(principal.tenantId(), agentId);
        Set<LocalProjectToolCatalog.Kind> grantedKinds = toolCatalog.grantedKinds(principal.tenantId(), agentId, grants);
        boolean readable = grantedKinds.stream().anyMatch(kind ->
                kind == LocalProjectToolCatalog.Kind.LIST
                        || kind == LocalProjectToolCatalog.Kind.READ
                        || kind == LocalProjectToolCatalog.Kind.SEARCH);
        // 复用统一权限评估器，兼容通配符管理员（例如 "*"）及显式授予权限，避免只做集合字面匹配漏判。
        boolean manageable = access.allows(principal, "project:manage")
                && access.allows(principal, "tool:grant");
        List<String> grantedToolNames = Arrays.stream(LocalProjectToolCatalog.Kind.values())
                .filter(grantedKinds::contains)
                .map(LocalProjectToolCatalog.Kind::toolName)
                .toList();
        return new AgentProjectToolsView(
                agentId,
                LocalProjectToolCatalog.classifyProfile(grantedKinds),
                readable,
                manageable,
                grantedToolNames
        );
    }

    /**
     * Agent 本机项目工具能力视图。
     *
     * @param agentId      目标 Agent 标识
     * @param profile      当前匹配的能力档位（{@code NONE}/{@code READ_ONLY}/{@code READ_WRITE}/{@code FULL}/{@code CUSTOM}）
     * @param readable     是否已具备至少一项项目文件读取工具
     * @param manageable   当前登录主体是否具备直接修改该 Agent 项目能力的权限
     * @param grantedTools 当前已有效授权的固定本机项目工具名称列表
     */
    public record AgentProjectToolsView(
            UUID agentId,
            String profile,
            boolean readable,
            boolean manageable,
            List<String> grantedTools
    ) {
        public AgentProjectToolsView {
            grantedTools = grantedTools == null ? List.of() : List.copyOf(grantedTools);
        }
    }

    private AgentDefinition requireAgent(PrincipalRef principal, UUID resourceId, UUID agentId) {
        return agents.findByTenantAndId(principal.tenantId(), agentId)
                .orElseThrow(() -> access.reject(principal, resourceId, "PROJECT_AGENT_NOT_FOUND", 404, "Agent不存在或不可访问"));
    }

    private static UUID conversationId(PrincipalRef principal, UUID projectId, UUID agentId, UUID requestId) {
        String owner = Base64.getUrlEncoder().withoutPadding().encodeToString(principal.principalId().getBytes(StandardCharsets.UTF_8));
        return UUID.nameUUIDFromBytes(("cm-agent/desktop-project-conversation/v1/" + principal.tenantId() + "/" + owner
                + "/" + projectId + "/" + agentId + "/" + requestId).getBytes(StandardCharsets.UTF_8));
    }

    private Conversation requireOriginalConversation(PrincipalRef principal, LocalProject project, Conversation existing) {
        var source = bindings.conversation(principal.tenantId(), principal.principalId(), existing.id()).orElseThrow(VersionConflict::new);
        if (!principal.principalId().equals(existing.createdBy()) || !project.id().equals(source.projectId())
                || !java.util.Objects.equals(existing.agentId(), source.agentId()) || !project.rootBindingId().equals(source.rootBindingId())
                || !project.rootIdentity().equals(source.rootIdentity()) || !nodeId.equals(source.nodeId()) || source.runId() != null
                || conversations.workspaceProtocol(principal.tenantId(), existing.agentId(), existing.id()) != LocalProjectBinding.PROTOCOL)
            throw new VersionConflict();
        return existing;
    }

    /**
     * 确保选择 Agent 的项目会话具有当前固定工具目录的精确 grant。
     *
     * <p>项目会话创建是用户的显式选择；此处只准备由目录派生、定义完全一致的工具，
     * 不接受浏览器提交的工具 ID。定义安装、Agent 关联、grant 和审计与项目会话处于同一事务，
     * 任一步失败都不会留下一个表面可创建但实际没有文件能力的会话。</p>
     */
    private void ensureProjectTools(PrincipalRef principal, UUID resourceId, UUID agentId, boolean replaceDeniedGrant) {
        List<ToolDefinition> available = toolCatalog.install(principal);
        Set<UUID> granted = toolGrants.listByTenantAndAgent(principal.tenantId(), agentId).stream()
                .filter(ToolGrant::granted)
                .map(ToolGrant::toolId)
                .collect(java.util.stream.Collectors.toSet());
        for (ToolDefinition tool : available) {
            if (granted.contains(tool.id())) continue;
            ToolGrant existing = toolGrants.listByTenantAgentAndTool(principal.tenantId(), agentId, tool.id()).stream()
                    .findFirst().orElse(null);
            if (existing != null) {
                // 新部署入口尊重已明确禁止的工具；旧管理入口保留原本显式补齐能力的兼容行为。
                if (!replaceDeniedGrant) continue;
                toolGrants.delete(principal.tenantId(), agentId, tool.id());
            }
            toolGrants.save(new ToolGrant(principal.tenantId(), tool.id(), agentId, null, true));
            agents.addToolToAgent(principal.tenantId(), agentId, tool.id());
            audit.appendControlled(principal.tenantId(), principal.principalId(), "PROJECT_AGENT_TOOL_GRANT",
                    "TOOL", tool.id().toString(), "SUCCEEDED",
                    (replaceDeniedGrant ? "project=" + resourceId + " " : "") + "agent=" + agentId + " tool=" + tool.name());
        }
    }

    /** @param principal 认证主体 @param projectId 项目标识 @param path 根内相对目录 @param cursor 原服务端游标 @param limit 页容量 @return 安全文件目录，不含正文 */
    public Tree tree(PrincipalRef principal, UUID projectId, String path, String cursor, int limit) {
        var scope = access.scope(principal, projectId, "project:read");
        try {
            access.record(principal, projectId, "PROJECT_TREE", "STARTED");
            var result = files.list(scope.root(), path, cursor, limit);
            access.record(principal, projectId, "PROJECT_TREE", "SUCCEEDED");
            return new Tree(result.items().stream().map(entry -> new Item(entry.name(), entry.path(), entry.kind().name(), entry.sizeBytes(), entry.readable())).toList(), result.nextCursor());
        } catch (LocalProjectFileException failure) { throw access.fileFailure(principal, projectId, failure); }
        catch (LocalProjectAccessException failure) { throw failure; }
        catch (Exception failure) { throw access.infrastructure(principal, projectId, "PROJECT_TREE", failure); }
    }

    /**
     * 整份有界文本先脱敏再按UTF-8字节分页；offset只针对脱敏视图，sha256仍标识实际原文件。
     * @param principal 认证主体
     * @param projectId 项目标识
     * @param path 根内相对文件
     * @param offset 脱敏视图的UTF-8续读位置
     * @param maxBytes 单次预算，最多64KiB
     * @return 不进入日志/toString的显式正文响应
     */
    public Text read(PrincipalRef principal, UUID projectId, String path, int offset, int maxBytes) {
        var scope = access.scope(principal, projectId, "project:read");
        byte[] raw = null, safe = null;
        try {
            if (offset < 0 || maxBytes < 4 || maxBytes > 65_536)
                throw access.reject(principal, projectId, "PROJECT_READ_RANGE_INVALID", 400, "文件预览范围无效");
            access.record(principal, projectId, "PROJECT_FILE_READ", "STARTED");
            raw = files.mutationSnapshot(scope.root(), path);
            String text = new String(raw, StandardCharsets.UTF_8);
            String redacted = text.isBlank() ? text : redactor.redact(text);
            safe = redacted.getBytes(StandardCharsets.UTF_8);
            if (offset > safe.length || offset < safe.length && (safe[offset] & 0xc0) == 0x80)
                throw access.reject(principal, projectId, "PROJECT_READ_RANGE_INVALID", 400, "文件预览续读位置无效，请从头读取");
            int end = Math.min(safe.length, offset + maxBytes);
            while (end < safe.length && (safe[end] & 0xc0) == 0x80) end--;
            String sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw));
            access.record(principal, projectId, "PROJECT_FILE_READ", "SUCCEEDED");
            return new Text(path, sha, safe.length, offset, end, end < safe.length, !text.equals(redacted),
                    new String(safe, offset, end - offset, StandardCharsets.UTF_8));
        } catch (LocalProjectFileException failure) { throw access.fileFailure(principal, projectId, failure); }
        catch (LocalProjectAccessException failure) { throw failure; }
        catch (Exception failure) { throw access.infrastructure(principal, projectId, "PROJECT_FILE_READ", failure); }
        finally { if (raw != null) Arrays.fill(raw, (byte) 0); if (safe != null) Arrays.fill(safe, (byte) 0); }
    }

    /** @param principal 认证主体 @param projectId 项目标识 @param query 有界字面查询 @param content 是否搜索已脱敏正文 @return 有界片段及覆盖不完整标记 */
    public Search search(PrincipalRef principal, UUID projectId, String query, boolean content) {
        var scope = access.scope(principal, projectId, "project:read");
        try {
            access.record(principal, projectId, "PROJECT_SEARCH", "STARTED");
            var result = files.search(scope.root(), query, content, text -> text.isBlank() ? text : redactor.redact(text));
            access.record(principal, projectId, "PROJECT_SEARCH", "SUCCEEDED");
            return new Search(result.matches().stream().map(match -> new Match(match.relativePath(), match.contentMatch(), match.excerpt())).toList(),
                    result.partial(), result.scanned(), result.skipped());
        } catch (LocalProjectFileException failure) { throw access.fileFailure(principal, projectId, failure); }
        catch (LocalProjectAccessException failure) { throw failure; }
        catch (Exception failure) { throw access.infrastructure(principal, projectId, "PROJECT_SEARCH", failure); }
    }

    private void requireName(PrincipalRef principal, UUID id, String name) {
        if (name == null || name.isBlank() || name.length() > 120 || name.codePoints().anyMatch(Character::isISOControl))
            throw access.reject(principal, id, "PROJECT_NAME_INVALID", 400, "项目名称须为1至120个可见字符");
    }
    private void audit(PrincipalRef principal, UUID id, String action) {
        audit.appendControlled(principal.tenantId(), principal.principalId(), action, "LOCAL_PROJECT", id.toString(), "SUCCEEDED", "本机项目显式操作");
    }
    private static View view(LocalProject project) { return new View(project.id(), project.name(), project.state().name(), project.version(), project.createdAt(), project.updatedAt()); }

    /** 只跨出元数据短事务，不包含请求值或路径；随后由最终访问边界补写严格拒绝审计。 */
    private static final class VersionConflict extends RuntimeException {}
    /** 短事务回滚后再写拒绝审计，避免授权拒绝记录随回滚丢失。 */
    private static final class AgentNotReady extends RuntimeException {}

    /** @param id 项目标识 @param name 展示名 @param state 登记状态 @param version 条件更新版本 @param createdAt 创建时间 @param updatedAt 最近修改时间 */
    public record View(UUID id, String name, String state, long version, Instant createdAt, Instant updatedAt) {}
    /** @param name 安全显示名 @param path 根内相对路径 @param kind 项目条目类型 @param sizeBytes 元数据大小 @param readable 是否为允许预览的文本候选 */
    public record Item(String name, String path, String kind, long sizeBytes, boolean readable) {}
    /** @param items 有界条目 @param nextCursor 下一页不透明游标，没有更多时为空 */
    public record Tree(List<Item> items, String nextCursor) { public Tree { items = List.copyOf(items); } }
    /** @param path 根内相对路径 @param sha256 原文件版本 @param totalBytes 脱敏视图字节数 @param offset 本次起点 @param nextOffset UTF-8安全续读点 @param hasMore 是否还有内容 @param redacted 是否含脱敏替换 @param content 有界脱敏正文 */
    public record Text(String path, String sha256, int totalBytes, int offset, int nextOffset, boolean hasMore, boolean redacted, String content) {
        @Override public String toString() { return "Text[受保护的项目正文]"; }
    }
    /** @param path 根内相对路径 @param contentMatch 是否匹配脱敏正文 @param excerpt 脱敏后截取的有界片段 */
    public record Match(String path, boolean contentMatch, String excerpt) { @Override public String toString() { return "Match[受保护的搜索片段]"; } }
    /** @param matches 有界命中 @param partial 是否未完全覆盖 @param scanned 已扫描元数据项数 @param skipped 排除/不可读项数 */
    public record Search(List<Match> matches, boolean partial, int scanned, int skipped) {
        public Search { matches = List.copyOf(matches); }
        @Override public String toString() { return "Search[受保护的搜索结果]"; }
    }
}
