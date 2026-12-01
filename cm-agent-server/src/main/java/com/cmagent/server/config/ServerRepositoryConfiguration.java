package com.cmagent.server.config;

import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.ToolDefinition;
import com.cmagent.core.domain.ToolGrant;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ConversationRepository;
import com.cmagent.core.repository.ConversationMessageRepository;
import com.cmagent.core.repository.ToolDefinitionRepository;
import com.cmagent.core.repository.ToolCallRepository;
import com.cmagent.core.repository.ToolGrantRepository;
import com.cmagent.core.repository.HttpToolConfigRepository;
import com.cmagent.core.repository.McpToolPublicationRepository;
import com.cmagent.core.repository.ToolApprovalRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.core.repository.AgentSkillBindingRepository;
import com.cmagent.core.repository.RunSkillSnapshotRepository;
import com.cmagent.core.repository.SkillDefinitionRepository;
import com.cmagent.core.repository.SkillDependencyMappingRepository;
import com.cmagent.core.repository.SkillDependencyRepository;
import com.cmagent.core.repository.SkillLoadRecordRepository;
import com.cmagent.core.repository.SkillPreflightRepository;
import com.cmagent.core.repository.SkillReleaseRepository;
import com.cmagent.core.repository.SkillResourceRepository;
import com.cmagent.core.repository.SkillTrialRepository;
import com.cmagent.core.repository.SkillVersionRepository;
import com.cmagent.server.store.InMemoryPlatformStore;
import com.cmagent.server.store.InMemorySkillStore;
import com.cmagent.server.store.InMemoryConversationStore;
import com.cmagent.server.store.InMemoryLocalClientAuthorizationRepository;
import com.cmagent.server.store.InMemoryToolApprovalRepository;
import com.cmagent.server.store.InMemoryRuntimeCheckpointRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Configuration
@EnableConfigurationProperties(CmAgentPersistenceProperties.class)
/** 按持久化模式选择 memory 或 JDBC Repository 实现。 */
public class ServerRepositoryConfiguration {
    /** @return 仅供本地和测试使用的项目聊天配置；重启恢复依赖 JDBC */
    @Bean
    @ConditionalOnMissingBean(com.cmagent.core.repository.ProjectChatConfigurationRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    com.cmagent.core.repository.ProjectChatConfigurationRepository memoryProjectChatConfigurationRepository() {
        return new com.cmagent.server.store.InMemoryProjectChatConfigurationRepository();
    }
    /** memory 模式的设备、配对、单轮授权、挑战和操作队列共享一份同步状态。 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    InMemoryLocalClientAuthorizationRepository inMemoryLocalClientAuthorizationRepository() {
        return new InMemoryLocalClientAuthorizationRepository();
    }
    /** @return 只供本地/测试的选择仓储；生产重启恢复必须使用 JDBC */
    @Bean
    @ConditionalOnMissingBean(com.cmagent.core.repository.WorkspaceSelectionRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    com.cmagent.core.repository.WorkspaceSelectionRepository memoryWorkspaceSelectionRepository() {
        return new com.cmagent.server.store.InMemoryWorkspaceSelectionRepository();
    }
    /** 仅供本地和测试使用的进程内平台热配置覆盖仓储；重启后还原部署基线。 */
    @Bean
    @ConditionalOnMissingBean(com.cmagent.core.repository.PlatformSettingRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    com.cmagent.core.repository.PlatformSettingRepository memoryPlatformSettingRepository() {
        return new com.cmagent.server.store.InMemoryPlatformSettingRepository();
    }

    /** 本地/测试模式的部署门禁与三个内存存储共享实例，不能以空替代绕过真实阻塞。 */
    @Bean
    @ConditionalOnMissingBean(com.cmagent.core.repository.RuntimeExecutionModeRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    com.cmagent.core.repository.RuntimeExecutionModeRepository memoryRuntimeExecutionModeRepository(
            InMemoryPlatformStore runs, InMemorySkillStore trials, RuntimeCheckpointRepository checkpoints,
            RunRepository runRepository, SkillTrialRepository trialRepository) {
        return new com.cmagent.server.store.InMemoryRuntimeExecutionModeRepository(
                () -> {
                    // 替换任一底层仓储后不能把默认空存储当作排空证据；兼容同模式启动，切换需宿主提供门禁 SPI。
                    if (runRepository != runs || trialRepository != trials.trials()
                            || !(checkpoints instanceof InMemoryRuntimeCheckpointRepository memory))
                        throw new IllegalStateException("自定义仓储必须提供执行模式排空门禁");
                    return runs.hasNonTerminalRuns() || trials.hasNonTerminalTrials() || memory.hasAnyCheckpoints();
                },
                mode -> {
                    if (runRepository != runs || trialRepository != trials.trials()
                            || !(checkpoints instanceof InMemoryRuntimeCheckpointRepository memory)) {
                        return com.cmagent.core.domain.ExecutionModeDrainSnapshot.unavailable(mode);
                    }
                    return new com.cmagent.core.domain.ExecutionModeDrainSnapshot(
                            mode, runs.countNonTerminalRuns(), trials.countNonTerminalTrials(),
                            memory.countCheckpoints(), true);
                });
    }
    private static final Logger log = LoggerFactory.getLogger(ServerRepositoryConfiguration.class);
    private static final String MEMORY_MODE_LOG = "当前使用 memory 持久化，重启后数据全部丢失，禁止用于生产";

    /**
     * 创建仅供本地和测试使用的技能内存工作单元。
     *
     * <p>底层存储和六个仓储视图必须在同一配置边界内装配，保证单独加载仓储配置时也共享
     * 同一个暂存状态和提交锁。</p>
     *
     * @return 同时提供六个仓储视图和原子暂存发布的内存存储
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    InMemorySkillStore inMemorySkillStore() {
        return new InMemorySkillStore();
    }

    /** @return memory 模式下的技能定义仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillDefinitionRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillDefinitionRepository memorySkillDefinitionRepository(InMemorySkillStore store) {
        return store.definitions();
    }

    /** @return memory 模式下的技能版本仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillVersionRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillVersionRepository memorySkillVersionRepository(InMemorySkillStore store) {
        return store.versions();
    }

    /** @return memory 模式下的技能资源仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillResourceRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillResourceRepository memorySkillResourceRepository(InMemorySkillStore store) {
        return store.resources();
    }

    /** @return memory 模式下的 Agent 技能绑定仓储 */
    @Bean
    @ConditionalOnMissingBean(AgentSkillBindingRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    AgentSkillBindingRepository memoryAgentSkillBindingRepository(InMemorySkillStore store) {
        return store.bindings();
    }

    /** @return memory 模式下的 Run 技能快照仓储 */
    @Bean
    @ConditionalOnMissingBean(RunSkillSnapshotRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    RunSkillSnapshotRepository memoryRunSkillSnapshotRepository(InMemorySkillStore store) {
        return store.snapshots();
    }

    /** @return memory 模式下的技能读取记录仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillLoadRecordRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillLoadRecordRepository memorySkillLoadRecordRepository(InMemorySkillStore store) {
        return store.loads();
    }

    /** @return memory 模式下的技能版本依赖声明仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillDependencyRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillDependencyRepository memorySkillDependencyRepository(InMemorySkillStore store) {
        return store.dependencies();
    }

    /** @return memory 模式下的技能依赖映射仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillDependencyMappingRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillDependencyMappingRepository memorySkillDependencyMappingRepository(InMemorySkillStore store) {
        return store.mappings();
    }

    /** @return memory 模式下的技能依赖预检仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillPreflightRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillPreflightRepository memorySkillPreflightRepository(InMemorySkillStore store) {
        return store.preflights();
    }

    /** @return memory 模式下的技能发布事实仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillReleaseRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillReleaseRepository memorySkillReleaseRepository(InMemorySkillStore store) {
        return store.releases();
    }

    /** @return memory 模式下的技能试运行仓储 */
    @Bean
    @ConditionalOnMissingBean(SkillTrialRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    SkillTrialRepository memorySkillTrialRepository(InMemorySkillStore store) {
        return store.trials();
    }

    @Bean
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public InMemoryConversationStore inMemoryConversationStore(com.cmagent.core.repository.WorkspaceSelectionRepository selections,
            org.springframework.beans.factory.ObjectProvider<RunRepository> runs) {
        // memory 是默认值，静默装配会让运行数据丢失风险完全不可见；这里在装配首个 memory
        // bean 时输出一次 INFO，生产 profile 的强制校验由 CmAgentPersistenceProperties.validate 负责。
        log.info(MEMORY_MODE_LOG);
        return new InMemoryConversationStore(selections,runs::getObject);
    }

    @Bean
    @ConditionalOnMissingBean(ConversationRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ConversationRepository memoryConversationRepository(InMemoryConversationStore store) {
        return store;
    }

    @Bean
    @ConditionalOnMissingBean(ConversationMessageRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ConversationMessageRepository memoryConversationMessageRepository(InMemoryConversationStore store) {
        return store;
    }

    private static final UUID DEFAULT_MODEL_ID = UUID.fromString("00000000-0000-0000-0000-000000000301");
    private static final UUID DEFAULT_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    /**
     * 创建内存平台存储，并植入本地 fake runtime 所需的默认模型元数据。
     *
     * @return 内存平台存储实例
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public InMemoryPlatformStore inMemoryPlatformStore(com.cmagent.core.repository.WorkspaceSelectionRepository selections, ConversationRepository conversations) {
        InMemoryPlatformStore store = new InMemoryPlatformStore(selections, conversations);
        store.saveModelConfig(new ModelConfig(
                DEFAULT_MODEL_ID,
                DEFAULT_TENANT_ID,
                ModelProviderType.OPENAI_COMPATIBLE,
                "默认模型",
                "https://example.invalid",
                "qwen-max",
                true
        ));
        return store;
    }

    /**
     * 创建内存模型配置 Repository。
     *
     * @param store 内存平台存储
     * @param projectConfigurations 本地测试用项目配置仓储，删除模型前须检查其引用
     * @return 模型配置 Repository
     */
    @Bean
    @ConditionalOnMissingBean(ModelConfigRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ModelConfigRepository memoryModelConfigRepository(InMemoryPlatformStore store,
            com.cmagent.core.repository.ProjectChatConfigurationRepository projectConfigurations) {
        return new ModelConfigRepository() {
            @Override
            public ModelConfig save(ModelConfig modelConfig) {
                return store.saveModelConfig(modelConfig);
            }

            @Override
            public ModelConfig save(ModelConfig modelConfig, String encryptedApiKey) {
                return store.saveModelConfig(modelConfig, encryptedApiKey);
            }

            @Override
            public ModelConfig update(ModelConfig modelConfig) {
                return store.updateModelConfig(modelConfig);
            }

            @Override
            public ModelConfig update(ModelConfig modelConfig, String encryptedApiKey) {
                return store.updateModelConfig(modelConfig, encryptedApiKey);
            }

            @Override
            public Optional<ModelConfig> findByTenantAndId(UUID tenantId, UUID modelConfigId) {
                return store.findModelConfig(tenantId, modelConfigId);
            }

            @Override
            public Optional<String> findEncryptedApiKeyByTenantAndId(UUID tenantId, UUID modelConfigId) {
                return store.findEncryptedModelApiKey(tenantId, modelConfigId);
            }

            @Override
            public List<ModelConfig> listByTenant(UUID tenantId) {
                return store.listModelConfigs(tenantId);
            }

            @Override
            public boolean isReferencedByAgent(UUID tenantId, UUID modelConfigId) {
                return store.isModelConfigReferenced(tenantId, modelConfigId);
            }

            @Override
            public boolean isReferencedByProject(UUID tenantId, UUID modelConfigId) {
                return projectConfigurations.isReferencedByModel(tenantId, modelConfigId);
            }

            @Override
            public boolean delete(UUID tenantId, UUID modelConfigId) {
                return store.deleteModelConfig(tenantId, modelConfigId);
            }
        };
    }

    /**
     * 创建内存运行记录 Repository。
     *
     * @param store 内存平台存储
     * @return 运行记录 Repository
     */
    @Bean
    @ConditionalOnMissingBean(RunRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public RunRepository memoryRunRepository(InMemoryPlatformStore store) {
        return store;
    }

    /** 创建仅供 memory profile 使用的审批 Repository。 */
    @Bean
    @ConditionalOnMissingBean(ToolApprovalRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ToolApprovalRepository memoryToolApprovalRepository() {
        return new InMemoryToolApprovalRepository();
    }

    /** 创建仅供 memory profile 使用的加密检查点 Repository。 */
    @Bean
    @ConditionalOnMissingBean(RuntimeCheckpointRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public InMemoryRuntimeCheckpointRepository memoryRuntimeCheckpointRepository() {
        return new InMemoryRuntimeCheckpointRepository();
    }

    /**
     * 创建内存工具调用记录 Repository。
     *
     * @param store 内存平台存储
     * @return 工具调用 Repository
     */
    @Bean
    @ConditionalOnMissingBean(ToolCallRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ToolCallRepository memoryToolCallRepository(InMemoryPlatformStore store) {
        return store;
    }

    /**
     * 创建内存 HTTP 工具配置 Repository，并保持所有查询按租户隔离。
     *
     * @param store 内存平台存储
     * @return HTTP 工具配置 Repository
     */
    @Bean
    @ConditionalOnMissingBean(HttpToolConfigRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public HttpToolConfigRepository memoryHttpToolConfigRepository(InMemoryPlatformStore store) {
        return new HttpToolConfigRepository() {
            @Override
            /**
             * 保存传入的领域对象或配置，并返回当前存储快照。
             *
             * @param config 待写入内存仓储的动态 HTTP 工具配置
             */
            public com.cmagent.core.domain.HttpToolConfig save(com.cmagent.core.domain.HttpToolConfig config) {
                return store.saveHttpToolConfig(config);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public Optional<com.cmagent.core.domain.HttpToolConfig> findByTenantAndToolId(UUID tenantId, UUID toolId) {
                return store.findHttpToolConfig(tenantId, toolId);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolIds 待批量查询或关联的工具标识集合。
             */
            public Map<UUID, com.cmagent.core.domain.HttpToolConfig> findByTenantAndToolIds(
                    UUID tenantId, List<UUID> toolIds
            ) {
                return toolIds.stream()
                        .map(toolId -> store.findHttpToolConfig(tenantId, toolId))
                        .flatMap(Optional::stream)
                        .collect(java.util.stream.Collectors.toUnmodifiableMap(
                                com.cmagent.core.domain.HttpToolConfig::toolId,
                                config -> config
                        ));
            }

            @Override
            /**
             * 删除当前租户边界内的目标记录或关联。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public void delete(UUID tenantId, UUID toolId) {
                store.deleteHttpToolConfig(tenantId, toolId);
            }
        };
    }

    /**
     * 创建内存 MCP 发布 Repository，并保持发布记录按租户隔离。
     *
     * @param store 内存平台存储
     * @return MCP 工具发布 Repository
     */
    @Bean
    @ConditionalOnMissingBean(McpToolPublicationRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public McpToolPublicationRepository memoryMcpToolPublicationRepository(InMemoryPlatformStore store) {
        return new McpToolPublicationRepository() {
            @Override
            /**
             * 保存传入的领域对象或配置，并返回当前存储快照。
             *
             * @param publication 待保存或校验的 MCP 发布记录。
             */
            public com.cmagent.core.domain.McpToolPublication save(com.cmagent.core.domain.McpToolPublication publication) {
                return store.saveMcpToolPublication(publication);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public Optional<com.cmagent.core.domain.McpToolPublication> findByTenantAndToolId(UUID tenantId, UUID toolId) {
                return store.findMcpToolPublication(tenantId, toolId);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolIds 待批量查询或关联的工具标识集合。
             */
            public Map<UUID, com.cmagent.core.domain.McpToolPublication> findByTenantAndToolIds(
                    UUID tenantId, List<UUID> toolIds
            ) {
                return toolIds.stream()
                        .map(toolId -> store.findMcpToolPublication(tenantId, toolId))
                        .flatMap(Optional::stream)
                        .collect(java.util.stream.Collectors.toUnmodifiableMap(
                                com.cmagent.core.domain.McpToolPublication::toolId,
                                publication -> publication
                        ));
            }

            @Override
            /**
             * 列出当前范围内符合条件的记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             */
            public List<com.cmagent.core.domain.McpToolPublication> listEnabledByTenant(UUID tenantId) {
                return store.listEnabledMcpToolPublications(tenantId);
            }

            @Override
            /**
             * 删除当前租户边界内的目标记录或关联。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public void delete(UUID tenantId, UUID toolId) {
                store.deleteMcpToolPublication(tenantId, toolId);
            }
        };
    }

    /**
     * 创建持久化配置启动校验器。
     *
     * @param properties  持久化配置属性
     * @param environment Spring 环境及当前激活 profile
     * @return Spring 初始化回调
     */
    @Bean
    public InitializingBean cmAgentPersistenceValidator(
            CmAgentPersistenceProperties properties,
            Environment environment
    ) {
        return () -> properties.validate(environment);
    }

    /**
     * 创建内存 Agent 定义 Repository。
     *
     * @param store 内存平台存储
     * @return Agent 定义 Repository
     */
    @Bean
    @ConditionalOnMissingBean(AgentDefinitionRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public AgentDefinitionRepository memoryAgentDefinitionRepository(InMemoryPlatformStore store) {
        return new AgentDefinitionRepository() {
            @Override
            /**
             * 保存传入的领域对象或配置，并返回当前存储快照。
             *
             * @param agent 当前处理的 Agent 定义。
             */
            public AgentDefinition save(AgentDefinition agent) {
                return store.saveAgent(agent);
            }

            @Override
            public AgentDefinition update(AgentDefinition agent) {
                return store.updateAgent(agent);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
             */
            public Optional<AgentDefinition> findByTenantAndId(UUID tenantId, UUID agentId) {
                return store.findAgent(tenantId, agentId);
            }

            @Override
            /**
             * 按租户及方法声明的条件列出匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             */
            public List<AgentDefinition> listByTenant(UUID tenantId) {
                return store.listAgents(tenantId);
            }

            @Override
            public boolean hasUsageHistory(UUID tenantId, UUID agentId) {
                return store.hasAgentUsageHistory(tenantId, agentId);
            }

            @Override
            public boolean delete(UUID tenantId, UUID agentId) {
                return store.deleteAgent(tenantId, agentId);
            }

            @Override
            /**
             * 增加指定目标或关联。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public AgentDefinition addToolToAgent(UUID tenantId, UUID agentId, UUID toolId) {
                return store.addToolToAgent(tenantId, agentId, toolId);
            }

            @Override
            /**
             * 从 Agent 的关联集合移除指定工具。
             *
             * @param tenantId 当前租户标识
             * @param agentId 目标 Agent 标识
             * @param toolId 目标工具标识
             */
            public AgentDefinition removeToolFromAgent(UUID tenantId, UUID agentId, UUID toolId) {
                return store.removeToolFromAgent(tenantId, agentId, toolId);
            }
        };
    }

    /**
     * 创建内存工具定义 Repository。
     *
     * @param store 内存平台存储
     * @return 工具定义 Repository
     */
    @Bean
    @ConditionalOnMissingBean(ToolDefinitionRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ToolDefinitionRepository memoryToolDefinitionRepository(InMemoryPlatformStore store) {
        return new ToolDefinitionRepository() {
            @Override
            /**
             * 保存传入的领域对象或配置，并返回当前存储快照。
             *
             * @param tool 当前处理的工具定义。
             */
            public ToolDefinition save(ToolDefinition tool) {
                return store.saveTool(tool);
            }

            @Override
            /**
             * 恢复由平台管理且定义一致的本地工具。
             *
             * @param tool 当前处理的工具定义
             */
            public boolean restoreManagedLocalTool(ToolDefinition tool) {
                return store.restoreManagedLocalTool(tool);
            }

            @Override
            /**
             * 恢复删除流程中已被标记删除的工具，用于失败补偿。
             *
             * @param tool 当前处理的工具定义
             */
            public boolean restoreDeletedToolForCompensation(ToolDefinition tool) {
                return store.restoreDeletedToolForCompensation(tool);
            }

            @Override
            /**
             * 更新现有工具定义并返回最新快照。
             *
             * @param tool 当前处理的工具定义
             */
            public ToolDefinition update(ToolDefinition tool) {
                return store.updateTool(tool);
            }

            @Override
            /**
             * 按租户及方法声明的标识查询匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public Optional<ToolDefinition> findByTenantAndId(UUID tenantId, UUID toolId) {
                return store.findTool(tenantId, toolId);
            }

            @Override
            /**
             * 按租户及方法声明的条件列出匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             */
            public List<ToolDefinition> listByTenant(UUID tenantId) {
                return store.listTools(tenantId);
            }

            @Override
            /**
             * 判断指定工具是否已经产生调用历史。
             *
             * @param tenantId 当前租户标识
             * @param toolId 目标工具标识
             */
            public boolean hasToolCallHistory(UUID tenantId, UUID toolId) {
                return store.hasToolCallHistory(tenantId, toolId);
            }

            @Override
            /**
             * 删除当前租户边界内的目标记录或关联。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public void delete(UUID tenantId, UUID toolId) {
                store.deleteTool(tenantId, toolId);
            }
        };
    }

    /**
     * 创建内存工具授权 Repository。
     *
     * @param store 内存平台存储
     * @return 工具授权 Repository
     */
    @Bean
    @ConditionalOnMissingBean(ToolGrantRepository.class)
    @ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "memory", matchIfMissing = true)
    public ToolGrantRepository memoryToolGrantRepository(InMemoryPlatformStore store) {
        return new ToolGrantRepository() {
            @Override
            /**
             * 保存传入的领域对象或配置，并返回当前存储快照。
             *
             * @param grant 待保存或校验的工具授权。
             */
            public ToolGrant save(ToolGrant grant) {
                return store.saveGrant(grant);
            }

            @Override
            /**
             * 按租户及方法声明的条件列出匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             */
            public List<ToolGrant> listByTenant(UUID tenantId) {
                return store.listGrants(tenantId);
            }

            @Override
            /**
             * 按租户及方法声明的条件列出匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
             */
            public List<ToolGrant> listByTenantAndAgent(UUID tenantId, UUID agentId) {
                return store.listGrants(tenantId, agentId);
            }

            @Override
            /**
             * 按租户及方法声明的条件列出匹配记录。
             *
             * @param tenantId 当前租户标识，用于限定数据访问和隔离范围。
             * @param agentId 目标 Agent 标识，用于定位关联的 Agent 定义。
             * @param toolId 目标工具标识，用于定位关联的工具定义。
             */
            public List<ToolGrant> listByTenantAgentAndTool(UUID tenantId, UUID agentId, UUID toolId) {
                return store.listGrants(tenantId, agentId, toolId);
            }

            @Override
            /**
             * 删除指定租户边界内的目标记录。
             *
             * @param tenantId 当前租户标识
             * @param agentId 目标 Agent 标识
             * @param toolId 目标工具标识
             */
            public void delete(UUID tenantId, UUID agentId, UUID toolId) {
                store.deleteGrant(tenantId, agentId, toolId);
            }

            @Override
            /**
             * 删除租户内指定工具的全部授权。
             *
             * @param tenantId 当前租户标识
             * @param toolId 目标工具标识
             */
            public void deleteByTenantAndToolId(UUID tenantId, UUID toolId) {
                store.deleteGrantsByTenantAndToolId(tenantId, toolId);
            }
        };
    }
}
