package com.cmagent.server.store;

import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditPageRequest;
import com.cmagent.core.audit.AuditQueryFilter;
import com.cmagent.core.audit.AuditEventRepository;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RunToolCall;
import com.cmagent.core.domain.RunToolCallBatch;
import com.cmagent.core.domain.ToolDefinition;
import com.cmagent.core.domain.ToolGrant;
import com.cmagent.core.domain.HttpToolConfig;
import com.cmagent.core.domain.McpToolPublication;
import com.cmagent.core.domain.ToolType;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ToolCallRepository;
import org.springframework.dao.DuplicateKeyException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 本地和测试使用的内存存储实现，不作为生产持久化方案。
 */
public class InMemoryPlatformStore implements AuditEventRepository, RunRepository, ToolCallRepository {
    @Override public boolean supportsWorkspaceProtocol(){return true;}
    /** 与Run首次保存同一监视器写入的不可变来源见证；终态/选择清理不删除。 */
    private final java.util.Map<UUID,Integer> workspaceProtocols=new java.util.HashMap<>();
    /** 内存测试也保留固定范围，不能通过设备授权失效把原 Run 切换回项目执行。 */
    private final java.util.Map<UUID, com.cmagent.core.domain.ConversationExecutionScope> conversationScopes =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 校验租户与活动态后只允许首次写入；与内存 Run 仓储共用监视器。 */
    @Override
    public synchronized void fixConversationExecutionScope(UUID tenantId, UUID runId,
            com.cmagent.core.domain.ConversationExecutionScope scope) {
        var run = findByTenantAndId(tenantId, runId).orElseThrow();
        if (run.kind() != com.cmagent.core.domain.RunKind.NORMAL || run.status() != RunStatus.RUNNING || run.agentId() == null
                || conversationScopes.putIfAbsent(runId, scope) != null) {
            throw new IllegalStateException("无法固定本轮执行范围");
        }
    }

    /** Run 仍须存在并属于认证租户。 */
    @Override
    public Optional<com.cmagent.core.domain.ConversationExecutionScope> conversationExecutionScope(UUID tenantId, UUID runId) {
        return findByTenantAndId(tenantId, runId).map(run -> conversationScopes.get(run.id()));
    }
    @Override public synchronized RunRecord saveWithWorkspaceProtocol(UUID tenant,RunRecord run,int protocol){
        if(protocol!=0 && protocol!=3
                && protocol!=com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                && protocol!=com.cmagent.core.domain.ClientProjectBinding.PROTOCOL)
            throw new IllegalArgumentException("工作区运行协议不合法");
        var saved=save(tenant,run);if(protocol!=0)workspaceProtocols.put(run.id(),protocol);return saved;
    }
    @Override public synchronized int workspaceProtocol(UUID tenant,UUID agent,UUID run){
        findByTenantAndAgentAndId(tenant,agent,run).orElseThrow(()->new java.util.NoSuchElementException("运行不存在"));
        var protocol=workspaceProtocols.get(run);if(protocol==null)throw new IllegalStateException("运行来源见证缺失");return protocol;
    }
    @Override public synchronized boolean visibleConversationFromWorkspace(com.cmagent.core.domain.Conversation conversation,String principal){
        if(workspaceConversations==null)throw new UnsupportedOperationException("当前内存仓储未装配导入会话来源见证");
        // 换 Agent 后，受限导入的证明仍依赖该 Run 属于原会话，而不是两个 Agent 相同。
        return runs.values().stream().filter(r->r.tenantId().equals(conversation.tenantId()))
                .filter(r->{
                    int protocol=workspaceProtocol(r.tenantId(),r.agentId(),r.id());
                    return protocol==3 || protocol==com.cmagent.core.domain.LocalProjectBinding.PROTOCOL
                            || protocol==com.cmagent.core.domain.ClientProjectBinding.PROTOCOL;
                })
                .filter(r->workspaceConversations.findByRun(r.tenantId(),r.id()).map(c->c.id().equals(conversation.id())).orElse(false))
                .allMatch(r->workspaceProtocol(r.tenantId(),r.agentId(),r.id())==3
                        && principal.equals(r.principalId()) && principal.equals(conversation.createdBy()));
    }
    /** 可信来源元数据，与会话仓储一起在分页截断前执行owner过滤。 */
    private final com.cmagent.core.repository.WorkspaceSelectionRepository workspaceSelections;
    /** 只用于按Run读取真实关联会话，不接受客户端提供关联。 */
    private final com.cmagent.core.repository.ConversationRepository workspaceConversations;
    /** 兼容旧手工装配；新可见分页必须显式装配依赖。 */
    public InMemoryPlatformStore() { workspaceSelections = null; workspaceConversations = null; }
    /**
     * @param selections 可信来源
     * @param conversations 会话仓储
     */
    public InMemoryPlatformStore(com.cmagent.core.repository.WorkspaceSelectionRepository selections, com.cmagent.core.repository.ConversationRepository conversations) {
        workspaceSelections = Objects.requireNonNull(selections); workspaceConversations = Objects.requireNonNull(conversations);
    }
    @Override public synchronized List<RunRecord> listVisible(UUID tenantId, UUID agentId, String principalId, RunPageRequest pageRequest) {
        return listVisible(tenantId, agentId, principalId, pageRequest, RunQueryFilter.EMPTY);
    }

    @Override public synchronized List<RunRecord> listVisible(UUID tenantId, UUID agentId, String principalId,
            RunPageRequest pageRequest, RunQueryFilter filter) {
        if (workspaceSelections == null) throw new UnsupportedOperationException("当前内存仓储未装配导入可见分页");
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        return runs.values().stream().filter(r -> tenantId.equals(r.tenantId()) && agentId.equals(r.agentId()) && r.kind() == com.cmagent.core.domain.RunKind.NORMAL)
                .filter(r -> {
                    int protocol = workspaceProtocol(r.tenantId(), r.agentId(), r.id());
                    // 与 JDBC 保持一致：项目运行（4/5）绝不进入普通可见运行列表。
                    return protocol == 0 || (protocol == 3 && principalId.equals(r.principalId()));
                })
                .filter(r -> {
                    var conversation = workspaceConversations.findByRun(tenantId, r.id()).orElse(null);
                    return workspaceSelections.visibleRun(r, conversation, principalId)
                            && (conversation == null || visibleConversationFromWorkspace(conversation, principalId));
                })
                .filter(effective::matches)
                .filter(r -> RunRepository.isStrictlyBeforeCursor(r, pageRequest)).sorted(RunRepository.keysetOrder()).limit(pageRequest.limit()).toList();
    }
    @Override
    public boolean resumeWaitingApproval(RunRecord snapshot) {
        return snapshot.status() == RunStatus.WAITING_APPROVAL
                && runs.replace(snapshot.id(), snapshot, snapshot.resumeAfterApproval());
    }
    @Override
    public boolean requestCancellation(RunRecord snapshot) {
        RunRecord current = runs.get(snapshot.id());
        return snapshot.equals(current) && current.status().isActive()
                && current.status() != RunStatus.CANCELLING
                && runs.replace(snapshot.id(), current, current.requestCancellation());
    }

    @Override
    public boolean expireWaitingApproval(RunRecord snapshot, java.time.Instant finishedAt) {
        boolean[] changed = {false};
        // 仅在同一可信运行仍等待时更新；单行原子性不等于跨仓储回滚。
        runs.computeIfPresent(snapshot.id(), (id, current) -> {
            if (!current.tenantId().equals(snapshot.tenantId()) || !current.agentId().equals(snapshot.agentId())
                    || !current.principalId().equals(snapshot.principalId())
                    || current.status() != RunStatus.WAITING_APPROVAL) {
                return current;
            }
            changed[0] = true;
            return current.complete(RunStatus.DENIED, "", "工具审批已过期", finishedAt);
        });
        return changed[0];
    }

    private final ConcurrentHashMap<UUID, AgentDefinition> agents = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ModelConfig> modelConfigs = new ConcurrentHashMap<>();
    // 内存模式同样只保留密文，保证测试和本地行为不会弱化生产安全边界。
    private final ConcurrentHashMap<UUID, String> encryptedModelApiKeys = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ToolDefinition> tools = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> deletedToolIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<TenantToolName, UUID> toolIdsByTenantAndName = new ConcurrentHashMap<>();
    private final Object toolLock = new Object();
    private final List<ToolGrant> grants = Collections.synchronizedList(new ArrayList<>());
    private final List<AuditEvent> auditEvents = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentHashMap<UUID, RunRecord> runs = new ConcurrentHashMap<>();

    /** 只供系统部署排空门禁使用，不返回跨租户资源；未知状态同样阻塞策略切换。 */
    public boolean hasNonTerminalRuns() {
        return countNonTerminalRuns() > 0;
    }

    /** 只供系统排空门禁与平台级只读诊断使用，返回非终态 Run 聚合数量。 */
    public long countNonTerminalRuns() {
        return runs.values().stream().filter(run -> switch (run.status()) {
            case SUCCEEDED, FAILED, DENIED, CANCELLED -> false;
            default -> true;
        }).count();
    }
    private final List<RunToolCall> toolCalls = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentHashMap<String, HttpToolConfig> httpToolConfigs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, McpToolPublication> mcpToolPublications = new ConcurrentHashMap<>();
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param config 待保存的动态 HTTP 工具配置
     */
    public HttpToolConfig saveHttpToolConfig(HttpToolConfig config) {
        httpToolConfigs.put(toolKey(config.tenantId(), config.toolId()), config);
        return config;
    }
    /**
     * 按租户和工具标识查询动态 HTTP 工具配置，并再次校验键值归属。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public Optional<HttpToolConfig> findHttpToolConfig(UUID tenantId, UUID toolId) {
        return Optional.ofNullable(httpToolConfigs.get(toolKey(tenantId, toolId)))
                .filter(config -> tenantId.equals(config.tenantId()) && toolId.equals(config.toolId()));
    }
    /**
     * 删除当前租户边界内的目标记录或关联。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public void deleteHttpToolConfig(UUID tenantId, UUID toolId) {
        httpToolConfigs.remove(toolKey(tenantId, toolId));
    }
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param publication 待保存或校验的 MCP 发布记录。
     */
    public McpToolPublication saveMcpToolPublication(McpToolPublication publication) {
        mcpToolPublications.put(toolKey(publication.tenantId(), publication.toolId()), publication);
        return publication;
    }
    /**
     * 按租户和工具标识查询 MCP 发布记录，并再次校验键值归属。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public Optional<McpToolPublication> findMcpToolPublication(UUID tenantId, UUID toolId) {
        return Optional.ofNullable(mcpToolPublications.get(toolKey(tenantId, toolId)))
                .filter(publication -> tenantId.equals(publication.tenantId()) && toolId.equals(publication.toolId()));
    }
    /**
     * 删除当前租户边界内的目标记录或关联。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public void deleteMcpToolPublication(UUID tenantId, UUID toolId) {
        mcpToolPublications.remove(toolKey(tenantId, toolId));
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     */
    public List<McpToolPublication> listEnabledMcpToolPublications(UUID tenantId) {
        return mcpToolPublications.values().stream()
                .filter(publication -> tenantId.equals(publication.tenantId()) && publication.enabled())
                .sorted(Comparator.comparing(publication -> publication.toolId().toString()))
                .toList();
    }

    /**
     * 组合租户和工具 ID 形成内存映射键。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    private static String toolKey(UUID tenantId, UUID toolId) {
        return tenantId + ":" + toolId;
    }

    /**
     * 创建 {@code TenantToolName} 实例并保存其运行所需依赖。
     */
    private record TenantToolName(UUID tenantId, String name) {
    }
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param modelConfig 待保存的模型提供商配置
     */
    public ModelConfig saveModelConfig(ModelConfig modelConfig) {
        modelConfigs.put(modelConfig.id(), modelConfig);
        return modelConfig;
    }

    /** 保存模型配置及其 API Key 密文。 */
    public ModelConfig saveModelConfig(ModelConfig modelConfig, String encryptedApiKey) {
        ModelConfig saved = saveModelConfig(modelConfig);
        encryptedModelApiKeys.put(modelConfig.id(), encryptedApiKey);
        return saved;
    }

    /**
     * 更新租户内已有模型配置，防止把同 ID 的跨租户对象覆盖进当前存储。
     *
     * @param modelConfig 待更新的模型配置
     * @return 更新后的配置
     */
    public ModelConfig updateModelConfig(ModelConfig modelConfig) {
        AtomicReference<ModelConfig> updated = new AtomicReference<>();
        modelConfigs.computeIfPresent(modelConfig.id(), (id, existing) -> {
            if (!existing.tenantId().equals(modelConfig.tenantId())) {
                return existing;
            }
            updated.set(modelConfig);
            return modelConfig;
        });
        if (updated.get() == null) {
            throw new NoSuchElementException("模型配置不存在");
        }
        return updated.get();
    }

    /** 更新模型配置并在提供新密文时轮换 API Key。 */
    public ModelConfig updateModelConfig(ModelConfig modelConfig, String encryptedApiKey) {
        ModelConfig updated = updateModelConfig(modelConfig);
        if (encryptedApiKey != null) {
            encryptedModelApiKeys.put(modelConfig.id(), encryptedApiKey);
        }
        return updated;
    }

    /** 按租户读取模型 API Key 密文。 */
    public Optional<String> findEncryptedModelApiKey(UUID tenantId, UUID modelConfigId) {
        return findModelConfig(tenantId, modelConfigId)
                .map(ignored -> encryptedModelApiKeys.get(modelConfigId));
    }
    /**
     * 按租户和配置标识查询模型配置，防止返回跨租户数据。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param modelConfigId 模型配置标识，用于定位目标模型配置。
     */
    public Optional<ModelConfig> findModelConfig(UUID tenantId, UUID modelConfigId) {
        ModelConfig modelConfig = modelConfigs.get(modelConfigId);
        if (modelConfig == null || !tenantId.equals(modelConfig.tenantId())) {
            return Optional.empty();
        }
        return Optional.of(modelConfig);
    }

    /**
     * 按名称和 ID 稳定列出当前租户模型配置。
     *
     * @param tenantId 当前租户标识
     * @return 当前租户配置列表
     */
    public List<ModelConfig> listModelConfigs(UUID tenantId) {
        return modelConfigs.values().stream()
                .filter(modelConfig -> tenantId.equals(modelConfig.tenantId()))
                .sorted(Comparator.comparing(ModelConfig::displayName)
                        .thenComparing(modelConfig -> modelConfig.id().toString()))
                .toList();
    }

    /**
     * 判断同租户 Agent 是否仍引用目标模型配置。
     */
    public boolean isModelConfigReferenced(UUID tenantId, UUID modelConfigId) {
        return agents.values().stream().anyMatch(agent -> tenantId.equals(agent.tenantId())
                && modelConfigId.equals(agent.modelProviderId()));
    }

    /**
     * 删除租户内目标模型配置。
     *
     * @return 实际删除记录时为 {@code true}
     */
    public boolean deleteModelConfig(UUID tenantId, UUID modelConfigId) {
        Optional<ModelConfig> existing = findModelConfig(tenantId, modelConfigId);
        boolean deleted = existing.isPresent() && modelConfigs.remove(modelConfigId, existing.get());
        if (deleted) {
            encryptedModelApiKeys.remove(modelConfigId);
        }
        return deleted;
    }
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param agent 当前处理的 Agent 定义。
     */
    public AgentDefinition saveAgent(AgentDefinition agent) {
        agents.put(agent.id(), agent);
        return agent;
    }

    /**
     * 更新内存 Agent 定义，并保留与 JDBC 更新一致的租户边界。
     *
     * @param agent 包含最新可编辑字段的 Agent 定义
     * @return 更新后的 Agent 定义
     */
    public AgentDefinition updateAgent(AgentDefinition agent) {
        AgentDefinition existing = agents.get(agent.id());
        if (existing == null || !existing.tenantId().equals(agent.tenantId())) {
            throw new NoSuchElementException("Agent 不存在");
        }
        agents.put(agent.id(), agent);
        return agent;
    }
    /**
     * 按租户和 Agent 标识查询定义，防止返回跨租户数据。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     */
    public Optional<AgentDefinition> findAgent(UUID tenantId, UUID agentId) {
        AgentDefinition agent = agents.get(agentId);
        if (agent == null || !agent.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(agent);
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     */
    public List<AgentDefinition> listAgents(UUID tenantId) {
        return agents.values().stream()
                .filter(agent -> agent.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(AgentDefinition::name, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(agent -> agent.id().toString()))
                .toList();
    }

    /**
     * 内存模式只会产生运行记录，仍使用与生产相同的删除拒绝语义，避免本地
     * 调试误以为已有运行历史的 Agent 可以安全删除。
     *
     * @param tenantId 当前租户标识
     * @param agentId 目标 Agent 标识
     * @return 存在运行历史时为 {@code true}
     */
    public boolean hasAgentUsageHistory(UUID tenantId, UUID agentId) {
        return runs.values().stream().anyMatch(run -> tenantId.equals(run.tenantId()) && agentId.equals(run.agentId()));
    }

    /**
     * 删除无历史依赖的内存 Agent。
     *
     * @param tenantId 当前租户标识
     * @param agentId 目标 Agent 标识
     * @return 实际删除记录时为 {@code true}
     */
    public boolean deleteAgent(UUID tenantId, UUID agentId) {
        return findAgent(tenantId, agentId)
                .map(agent -> agents.remove(agentId, agent))
                .orElse(false);
    }
    /**
     * 增加指定目标或关联。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public AgentDefinition addToolToAgent(UUID tenantId, UUID agentId, UUID toolId) {
        AtomicReference<AgentDefinition> updated = new AtomicReference<>();
        agents.computeIfPresent(agentId, (id, agent) -> {
            if (!agent.tenantId().equals(tenantId)) {
                throw new NoSuchElementException("Agent 不存在");
            }
            if (agent.toolIds().contains(toolId)) {
                updated.set(agent);
                return agent;
            }
            List<UUID> toolIds = new ArrayList<>(agent.toolIds());
            toolIds.add(toolId);
            AgentDefinition merged = new AgentDefinition(
                    agent.id(),
                    agent.tenantId(),
                    agent.name(),
                    agent.description(),
                    agent.systemPrompt(),
                    agent.modelProviderId(),
                    agent.modelName(),
                    agent.temperature(),
                    agent.maxIterations(),
                    agent.enabled(),
                    toolIds,
                    agent.createdBy(),
                    agent.updatedBy()
            );
            updated.set(merged);
            return merged;
        });
        AgentDefinition result = updated.get();
        if (result == null) {
            throw new NoSuchElementException("Agent 不存在");
        }
        return result;
    }
    /**
     * removeToolFromAgent：移除 Agent 与工具的关联。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public AgentDefinition removeToolFromAgent(UUID tenantId, UUID agentId, UUID toolId) {
        AtomicReference<AgentDefinition> updated = new AtomicReference<>();
        agents.computeIfPresent(agentId, (id, agent) -> {
            if (!agent.tenantId().equals(tenantId)) {
                throw new NoSuchElementException("Agent 不存在");
            }
            if (!agent.toolIds().contains(toolId)) {
                updated.set(agent);
                return agent;
            }
            AgentDefinition reduced = new AgentDefinition(
                    agent.id(),
                    agent.tenantId(),
                    agent.name(),
                    agent.description(),
                    agent.systemPrompt(),
                    agent.modelProviderId(),
                    agent.modelName(),
                    agent.temperature(),
                    agent.maxIterations(),
                    agent.enabled(),
                    agent.toolIds().stream().filter(idToKeep -> !idToKeep.equals(toolId)).toList(),
                    agent.createdBy(),
                    agent.updatedBy()
            );
            updated.set(reduced);
            return reduced;
        });
        AgentDefinition result = updated.get();
        if (result == null) {
            throw new NoSuchElementException("Agent 不存在");
        }
        return result;
    }
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param tool 当前处理的工具定义。
     */
    public ToolDefinition saveTool(ToolDefinition tool) {
        Objects.requireNonNull(tool, "tool 不能为空");
        TenantToolName name = new TenantToolName(tool.tenantId(), tool.name());
        synchronized (toolLock) {
            if (deletedToolIds.contains(tool.id())) {
                throw new DuplicateKeyException("duplicate key tool_definitions_pkey");
            }
            UUID existingToolId = toolIdsByTenantAndName.putIfAbsent(name, tool.id());
            if (existingToolId != null && !existingToolId.equals(tool.id())) {
                throw new DuplicateKeyException("duplicate key ux_tool_definitions_tenant_name");
            }
            ToolDefinition existing = tools.putIfAbsent(tool.id(), tool);
            if (existing != null) {
                if (!existing.tenantId().equals(tool.tenantId()) || !existing.name().equals(tool.name())) {
                    toolIdsByTenantAndName.remove(name, tool.id());
                    throw new DuplicateKeyException("duplicate key tool_definitions_pkey");
                }
                return existing;
            }
            return tool;
        }
    }

    /**
     * 原位恢复与墓碑身份完全匹配的受管 LOCAL 工具。
     *
     * @param tool 待恢复的受管 LOCAL 工具定义
     * @return 是否成功恢复
     */
    public boolean restoreManagedLocalTool(ToolDefinition tool) {
        Objects.requireNonNull(tool, "tool 不能为空");
        if (tool.type() != ToolType.LOCAL) {
            throw new IllegalArgumentException("只能恢复受管 LOCAL 工具");
        }
        synchronized (toolLock) {
            ToolDefinition deleted = tools.get(tool.id());
            if (deleted == null || !deletedToolIds.contains(tool.id())
                    || !deleted.tenantId().equals(tool.tenantId())
                    || !deleted.name().equals(tool.name())
                    || deleted.type() != ToolType.LOCAL) {
                return false;
            }
            TenantToolName name = new TenantToolName(tool.tenantId(), tool.name());
            UUID existingToolId = toolIdsByTenantAndName.putIfAbsent(name, tool.id());
            if (existingToolId != null && !existingToolId.equals(tool.id())) {
                throw new DuplicateKeyException("duplicate key ux_tool_definitions_tenant_name");
            }
            ToolDefinition restored = new ToolDefinition(
                    deleted.id(),
                    deleted.tenantId(),
                    tool.name(),
                    tool.description(),
                    deleted.type(),
                    tool.inputSchema(),
                    tool.riskLevel(),
                    tool.enabled(),
                    tool.endpoint(),
                    deleted.createdBy(),
                    tool.updatedBy()
            );
            tools.put(tool.id(), restored);
            deletedToolIds.remove(tool.id());
            return true;
        }
    }

    /**
     * 恢复当前命令刚软删除的完整快照，仅供无事务命令失败补偿。
     *
     * @param tool 删除前的完整工具快照
     * @return 是否成功恢复
     */
    public boolean restoreDeletedToolForCompensation(ToolDefinition tool) {
        Objects.requireNonNull(tool, "tool 不能为空");
        synchronized (toolLock) {
            ToolDefinition deleted = tools.get(tool.id());
            if (deleted == null || !deletedToolIds.contains(tool.id())
                    || !deleted.tenantId().equals(tool.tenantId())
                    || !deleted.name().equals(tool.name())
                    || deleted.type() != tool.type()) {
                return false;
            }
            TenantToolName name = new TenantToolName(tool.tenantId(), tool.name());
            UUID existingToolId = toolIdsByTenantAndName.putIfAbsent(name, tool.id());
            if (existingToolId != null && !existingToolId.equals(tool.id())) {
                throw new DuplicateKeyException("duplicate key ux_tool_definitions_tenant_name");
            }
            tools.put(tool.id(), tool);
            deletedToolIds.remove(tool.id());
            return true;
        }
    }
    /**
     * updateTool：更新已存在工具的可编辑字段。
     *
     * @param tool 当前处理的工具定义。
     */
    public ToolDefinition updateTool(ToolDefinition tool) {
        Objects.requireNonNull(tool, "tool 不能为空");
        synchronized (toolLock) {
            ToolDefinition existing = tools.get(tool.id());
            if (existing == null || deletedToolIds.contains(tool.id())
                    || !existing.tenantId().equals(tool.tenantId())) {
                throw new NoSuchElementException("工具不存在");
            }
            TenantToolName originalName = new TenantToolName(existing.tenantId(), existing.name());
            TenantToolName updatedName = new TenantToolName(tool.tenantId(), tool.name());
            if (!originalName.equals(updatedName)) {
                UUID existingToolId = toolIdsByTenantAndName.putIfAbsent(updatedName, tool.id());
                if (existingToolId != null && !existingToolId.equals(tool.id())) {
                    throw new DuplicateKeyException("duplicate key ux_tool_definitions_tenant_name");
                }
                toolIdsByTenantAndName.remove(originalName, tool.id());
            }
            ToolDefinition merged = new ToolDefinition(
                    existing.id(),
                    existing.tenantId(),
                    tool.name(),
                    tool.description(),
                    existing.type(),
                    tool.inputSchema(),
                    tool.riskLevel(),
                    tool.enabled(),
                    tool.endpoint(),
                    existing.createdBy(),
                    tool.updatedBy()
            );
            tools.put(tool.id(), merged);
            return tool;
        }
    }
    /**
     * 按租户和工具标识查询定义，防止返回跨租户数据。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public Optional<ToolDefinition> findTool(UUID tenantId, UUID toolId) {
        ToolDefinition tool = tools.get(toolId);
        if (tool == null || deletedToolIds.contains(toolId) || !tool.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(tool);
    }
    /**
     * 删除当前租户边界内的目标记录或关联。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public void deleteTool(UUID tenantId, UUID toolId) {
        synchronized (toolLock) {
            ToolDefinition tool = tools.get(toolId);
            if (tool == null || !tenantId.equals(tool.tenantId())) {
                return;
            }
            deletedToolIds.add(toolId);
            toolIdsByTenantAndName.remove(new TenantToolName(tenantId, tool.name()), toolId);
        }
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     */
    public List<ToolDefinition> listTools(UUID tenantId) {
        return tools.values().stream()
                .filter(tool -> tool.tenantId().equals(tenantId) && !deletedToolIds.contains(tool.id()))
                .sorted(Comparator.comparing(ToolDefinition::name, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(tool -> tool.id().toString()))
                .toList();
    }

    /**
     * 判断指定工具是否已经产生需要保留的调用历史。
     *
     * @param tenantId 当前租户标识
     * @param toolId 目标工具标识
     * @return 存在调用历史时返回 {@code true}
     */
    public boolean hasToolCallHistory(UUID tenantId, UUID toolId) {
        synchronized (toolCalls) {
            return toolCalls.stream()
                    .anyMatch(toolCall -> tenantId.equals(toolCall.tenantId())
                            && toolId.equals(toolCall.toolId()));
        }
    }
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param grant 待保存或校验的工具授权。
     */
    public ToolGrant saveGrant(ToolGrant grant) {
        synchronized (grants) {
            return grants.stream()
                    .filter(existing -> existing.tenantId().equals(grant.tenantId())
                            && existing.agentId().equals(grant.agentId())
                            && existing.toolId().equals(grant.toolId()))
                    .findFirst()
                    .orElseGet(() -> {
                        grants.add(grant);
                        return grant;
                    });
        }
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     */
    public List<ToolGrant> listGrants(UUID tenantId) {
        synchronized (grants) {
            return grants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId))
                    .toList();
        }
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     */
    public List<ToolGrant> listGrants(UUID tenantId, UUID agentId) {
        synchronized (grants) {
            return grants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId) && grant.agentId().equals(agentId))
                    .toList();
        }
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public List<ToolGrant> listGrants(UUID tenantId, UUID agentId, UUID toolId) {
        synchronized (grants) {
            return grants.stream()
                    .filter(grant -> grant.tenantId().equals(tenantId)
                            && grant.agentId().equals(agentId)
                            && grant.toolId().equals(toolId))
                    .toList();
        }
    }

    /**
     * deleteGrant：移除指定 Agent 与工具的授权关系。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public void deleteGrant(UUID tenantId, UUID agentId, UUID toolId) {
        synchronized (grants) {
            grants.removeIf(grant -> grant.tenantId().equals(tenantId)
                    && grant.agentId().equals(agentId)
                    && grant.toolId().equals(toolId));
        }
    }

    /**
     * deleteGrantsByTenantAndToolId：移除指定工具的全部授权关系。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolId 目标工具标识，用于定位关联的工具定义。
     */
    public void deleteGrantsByTenantAndToolId(UUID tenantId, UUID toolId) {
        synchronized (grants) {
            grants.removeIf(grant -> grant.tenantId().equals(tenantId) && grant.toolId().equals(toolId));
        }
    }

    @Override
    /**
     * 线程安全地追加单条审计事件。
     *
     * @param event 待处理的审计事件。
     */
    public void append(AuditEvent event) {
        synchronized (auditEvents) {
            auditEvents.add(event);
        }
    }

    @Override
    /**
     * 线程安全地批量追加审计事件快照。
     *
     * @param events 待追加的审计事件集合
     */
    public void appendAll(List<AuditEvent> events) {
        Objects.requireNonNull(events, "events 不能为空");
        synchronized (auditEvents) {
            auditEvents.addAll(List.copyOf(events));
        }
    }

    @Override
    /**
     * 按租户及方法声明的条件列出匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param limit 单页最大返回数量。
     */
    public List<AuditEvent> listByTenant(UUID tenantId, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit 必须大于 0");
        }
        synchronized (auditEvents) {
            return auditEvents.stream()
                    .filter(event -> event.tenantId().equals(tenantId))
                    .sorted(auditEventOrder())
                    .limit(limit)
                    .toList();
        }
    }

    @Override
    /**
     * 声明当前仓储支持稳定复合游标分页。
     */
    public boolean supportsCursorPagination() {
        return true;
    }

    @Override
    /** 声明内存审计仓储支持条件筛选，保持与 JDBC 仓储一致的查询语义。 */
    public boolean supportsFiltering() {
        return true;
    }

    @Override
    /**
     * 按租户及方法声明的条件列出匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param pageRequest 分页查询参数，定义查询范围和游标。
     */
    public List<AuditEvent> listByTenant(UUID tenantId, AuditPageRequest pageRequest) {
        return listByTenant(tenantId, pageRequest, AuditQueryFilter.EMPTY);
    }

    @Override
    /** 在租户隔离内按筛选条件和复合游标列出审计事件。 */
    public List<AuditEvent> listByTenant(UUID tenantId, AuditPageRequest pageRequest, AuditQueryFilter filter) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        AuditQueryFilter effective = filter == null ? AuditQueryFilter.EMPTY : filter;
        synchronized (auditEvents) {
            return auditEvents.stream()
                    .filter(event -> tenantId.equals(event.tenantId()))
                    .filter(effective::matches)
                    .filter(event -> isBeforeAuditCursor(event, pageRequest))
                    .sorted(auditEventOrder())
                    .limit(pageRequest.limit())
                    .toList();
        }
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     */
    public List<AuditEvent> listAuditEvents(UUID tenantId) {
        return listAuditEvents(tenantId, 100);
    }
    /**
     * 列出当前范围内符合条件的记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param limit 单页最大返回数量。
     */
    public List<AuditEvent> listAuditEvents(UUID tenantId, int limit) {
        return listByTenant(tenantId, limit);
    }

    @Override
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param run 当前处理的运行记录。
     */
    public synchronized RunRecord save(UUID tenantId, RunRecord run) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(run, "run 不能为空");
        if (!tenantId.equals(run.tenantId())) {
            throw new IllegalArgumentException("tenantId 与 run.tenantId 不匹配");
        }
        if (runs.putIfAbsent(run.id(), run) != null) {
            throw new IllegalStateException("Run 已存在");
        }
        workspaceProtocols.put(run.id(),0);
        return run;
    }

    @Override
    public RunRecord waitForApproval(UUID tenantId, UUID runId) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        RunRecord existing = findByTenantAndId(tenantId, runId)
                .orElseThrow(() -> new NoSuchElementException("Run 不存在"));
        RunRecord waiting = existing.waitForApproval();
        if (!runs.replace(runId, existing, waiting)) {
            throw new NoSuchElementException("Run 不存在或状态已变化");
        }
        return waiting;
    }

    @Override
    /**
     * 完成当前状态转换并返回最终结果。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param runId 目标运行记录标识，用于定位关联的执行数据。
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     * @param output 本次处理产生或待处理的输出内容。
     * @param errorMessage 已控制敏感信息的错误说明。
     * @param finishedAt 运行进入终态的时间
     */
    public RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            java.time.Instant finishedAt
    ) {
        return complete(tenantId, runId, status, output, errorMessage, finishedAt, null, null, null);
    }

    @Override
    /** 完成运行并保存可选的模型 Token 用量统计。 */
    public RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            java.time.Instant finishedAt,
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens
    ) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        RunRecord existing = findByTenantAndId(tenantId, runId)
                .orElseThrow(() -> new NoSuchElementException("Run 不存在"));
        RunRecord completed = existing.complete(
                status, output, errorMessage, finishedAt, promptTokens, completionTokens, totalTokens);
        if (!runs.replace(runId, existing, completed)) {
            throw new NoSuchElementException("Run 不存在");
        }
        return completed;
    }

    @Override
    /**
     * 按租户及方法声明的标识查询匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param runId 目标运行记录标识，用于定位关联的执行数据。
     */
    public Optional<RunRecord> findByTenantAndAgentAndId(UUID tenantId, UUID agentId, UUID runId) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(agentId, "agentId 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        RunRecord run = runs.get(runId);
        if (run == null || !tenantId.equals(run.tenantId()) || !agentId.equals(run.agentId())) {
            return Optional.empty();
        }
        return Optional.of(run);
    }

    @Override
    /**
     * 按租户及方法声明的条件列出匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
     * @param pageRequest 分页查询参数，定义查询范围和游标。
     */
    public List<RunRecord> listByTenantAndAgent(UUID tenantId, UUID agentId, RunPageRequest pageRequest) {
        return listByTenantAndAgent(tenantId, agentId, pageRequest, RunQueryFilter.EMPTY);
    }

    @Override
    /** 在租户与 Agent 边界内按筛选条件和复合游标列出运行记录。 */
    public List<RunRecord> listByTenantAndAgent(
            UUID tenantId, UUID agentId, RunPageRequest pageRequest, RunQueryFilter filter) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(agentId, "agentId 不能为空");
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        RunQueryFilter effective = filter == null ? RunQueryFilter.EMPTY : filter;
        return runs.values().stream()
                .filter(run -> tenantId.equals(run.tenantId()) && agentId.equals(run.agentId()))
                .filter(effective::matches)
                .filter(run -> RunRepository.isStrictlyBeforeCursor(run, pageRequest))
                .sorted(RunRepository.keysetOrder())
                .limit(pageRequest.limit())
                .toList();
    }

    @Override
    /**
     * 保存传入的领域对象或配置，并返回当前存储快照。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param toolCallBatch 同一运行下待原子保存的工具调用批次
     */
    public void saveAll(UUID tenantId, RunToolCallBatch toolCallBatch) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(toolCallBatch, "toolCalls 不能为空");
        toolCallBatch.requireTenant(tenantId);
        synchronized (toolCalls) {
            HashSet<UUID> batchIds = new HashSet<>();
            for (RunToolCall toolCall : toolCallBatch.toolCalls()) {
                RunRecord run = runs.get(toolCall.runId());
                if (run == null || !tenantId.equals(run.tenantId())) {
                    throw new IllegalArgumentException("toolCall 的 run 不存在或 tenant 不匹配");
                }
                ToolDefinition tool = tools.get(toolCall.toolId());
                if (tool == null || !tenantId.equals(tool.tenantId())) {
                    throw new IllegalArgumentException("toolCall 的 tool 不存在或 tenant 不匹配");
                }
                if (!batchIds.add(toolCall.id())
                        || toolCalls.stream().anyMatch(existing -> existing.id().equals(toolCall.id()))) {
                    throw new IllegalStateException("ToolCall 已存在");
                }
            }
            toolCalls.addAll(toolCallBatch.toolCalls());
        }
    }

    @Override
    /**
     * 按租户及方法声明的条件列出匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param runId 目标运行记录标识，用于定位关联的执行数据。
     */
    public List<RunToolCall> listByTenantAndRun(UUID tenantId, UUID runId) {
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        synchronized (toolCalls) {
            return toolCalls.stream()
                    .filter(toolCall -> tenantId.equals(toolCall.tenantId()) && runId.equals(toolCall.runId()))
                    .sorted(Comparator.comparing(RunToolCall::createdAt).thenComparing(RunToolCall::id))
                    .toList();
        }
    }

    /**
     * 按租户及方法声明的标识查询匹配记录。
     *
     * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
     * @param runId 目标运行记录标识，用于定位关联的执行数据。
     */
    @Override
    public Optional<RunRecord> findByTenantAndId(UUID tenantId, UUID runId) {
        RunRecord run = runs.get(runId);
        if (run == null || !tenantId.equals(run.tenantId())) {
            return Optional.empty();
        }
        return Optional.of(run);
    }

    /**
     * 返回审计事件复合游标使用的稳定排序器。
     */
    private static Comparator<AuditEvent> auditEventOrder() {
        return Comparator.comparing(AuditEvent::createdAt).reversed()
                .thenComparing(AuditEvent::id, (left, right) -> right.toString().compareTo(left.toString()));
    }

    /**
     * 判断审计事件是否严格位于复合游标之后一页。
     *
     * @param event 待处理的审计事件。
     * @param pageRequest 分页查询参数，定义查询范围和游标。
     */
    private static boolean isBeforeAuditCursor(AuditEvent event, AuditPageRequest pageRequest) {
        if (pageRequest.beforeCreatedAt() == null) {
            return true;
        }
        int createdAtComparison = event.createdAt().compareTo(pageRequest.beforeCreatedAt());
        return createdAtComparison < 0
                || (createdAtComparison == 0
                && event.id().toString().compareTo(pageRequest.beforeId().toString()) < 0);
    }
}
