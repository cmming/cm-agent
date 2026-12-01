package com.cmagent.server.config;

import com.cmagent.core.audit.AuditEventRepository;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.ConversationRepository;
import com.cmagent.core.repository.ConversationMessageRepository;
import com.cmagent.core.repository.ModelConfigRepository;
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
import com.cmagent.persistence.JdbcAuditEventRepository;
import com.cmagent.persistence.JdbcAgentDefinitionRepository;
import com.cmagent.persistence.CmAgentFlyway;
import com.cmagent.persistence.JdbcRunRepository;
import com.cmagent.persistence.JdbcConversationRepository;
import com.cmagent.persistence.JdbcConversationMessageRepository;
import com.cmagent.persistence.JdbcModelConfigRepository;
import com.cmagent.persistence.JdbcToolDefinitionRepository;
import com.cmagent.persistence.JdbcToolCallRepository;
import com.cmagent.persistence.JdbcToolGrantRepository;
import com.cmagent.persistence.JdbcHttpToolConfigRepository;
import com.cmagent.persistence.JdbcMcpToolPublicationRepository;
import com.cmagent.persistence.JdbcToolApprovalRepository;
import com.cmagent.persistence.JdbcRuntimeCheckpointRepository;
import com.cmagent.persistence.JdbcAgentSkillBindingRepository;
import com.cmagent.persistence.JdbcRunSkillSnapshotRepository;
import com.cmagent.persistence.JdbcSkillDefinitionRepository;
import com.cmagent.persistence.JdbcSkillDependencyMappingRepository;
import com.cmagent.persistence.JdbcSkillDependencyRepository;
import com.cmagent.persistence.JdbcSkillLoadRecordRepository;
import com.cmagent.persistence.JdbcSkillPreflightRepository;
import com.cmagent.persistence.JdbcSkillReleaseRepository;
import com.cmagent.persistence.JdbcSkillResourceRepository;
import com.cmagent.persistence.JdbcSkillTrialRepository;
import com.cmagent.persistence.JdbcSkillVersionRepository;
import com.cmagent.persistence.JdbcLocalClientDeviceRepository;
import com.cmagent.server.service.SkillUnitOfWork;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;

@Configuration
@ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "jdbc")
/** JDBC 持久化条件配置，负责装配事务、Flyway 和 JDBC 访问所需组件。 */
public class JdbcPersistenceConfiguration {
    /** @param jdbc 项目统一数据源客户端 @return 与业务事务共用连接的项目聊天配置仓储 */
    @Bean
    com.cmagent.core.repository.ProjectChatConfigurationRepository jdbcProjectChatConfigurationRepository(JdbcClient jdbc) {
        return new com.cmagent.persistence.JdbcProjectChatConfigurationRepository(jdbc);
    }
    /** 设备配对、挑战、单轮授权和操作队列必须共用一个带短事务的 JDBC 实现。 */
    @Bean
    com.cmagent.persistence.JdbcLocalClientDeviceRepository jdbcLocalClientDeviceRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new JdbcLocalClientDeviceRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }
    /** @return 与会话短事务共用连接的工作区选择仓储 */
    @Bean
    com.cmagent.core.repository.WorkspaceSelectionRepository jdbcWorkspaceSelectionRepository(JdbcClient jdbcClient) {
        return new com.cmagent.persistence.JdbcWorkspaceSelectionRepository(jdbcClient);
    }
    private static final Logger log = LoggerFactory.getLogger(JdbcPersistenceConfiguration.class);
    private static final String DEFAULT_TENANT_ID = "00000000-0000-0000-0000-000000000001";
    private static final String DEFAULT_MODEL_PROVIDER_ID = "00000000-0000-0000-0000-000000000301";

    /**
     * 创建 JDBC 连接池，并从外部配置读取连接信息。
     *
     * @param properties 持久化和 JDBC 连接配置
     * @return CM Agent 数据源
     */
    @Bean(destroyMethod = "close")
    DataSource cmAgentDataSource(CmAgentPersistenceProperties properties) {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(properties.getJdbc().getUrl());
        dataSource.setUsername(properties.getJdbc().getUsername());
        dataSource.setPassword(properties.getJdbc().getPassword());
        if (!properties.getJdbc().getDriverClassName().isBlank()) {
            dataSource.setDriverClassName(properties.getJdbc().getDriverClassName());
        }
        dataSource.setPoolName("cm-agent-jdbc");
        return dataSource;
    }

    /**
     * 创建并执行 Flyway 数据库迁移。
     *
     * @param cmAgentDataSource CM Agent 数据源
     * @return 已完成迁移的 Flyway 组件
     * @throws RuntimeException 迁移执行失败时抛出
     */
    @Bean
    Flyway cmAgentFlyway(DataSource cmAgentDataSource) {
        Flyway flyway = CmAgentFlyway.configure(cmAgentDataSource).load();
        // migrate() 返回 MigrateResult，其中 migrationsExecuted 为本次应用的迁移数量（int），
        // 0 表示已处于最新版本。迁移是 jdbc 模式启动的第一个外部依赖动作；输出成功结果便于
        // 把"启动正常但表结构滞后"与"迁移失败"区分开。失败异常保持原样上抛，由 Spring 启动日志统一记录。
        var result = flyway.migrate();
        log.info("Flyway 迁移完成。migrationsExecuted={}", result.migrationsExecuted);
        return flyway;
    }

    /**
     * 创建基于命名参数的 JDBC 客户端。
     *
     * @param cmAgentDataSource CM Agent 数据源
     * @param cmAgentFlyway     已完成迁移的 Flyway 组件，用于保证初始化顺序
     * @return JDBC 客户端
     */
    @Bean
    JdbcClient cmAgentJdbcClient(DataSource cmAgentDataSource, Flyway cmAgentFlyway) {
        return JdbcClient.create(cmAgentDataSource);
    }

    /**
     * 创建 JDBC 事务管理器。
     *
     * @param cmAgentDataSource CM Agent 数据源
     * @return 数据源事务管理器
     */
    @Bean
    PlatformTransactionManager cmAgentTransactionManager(DataSource cmAgentDataSource) {
        return new DataSourceTransactionManager(cmAgentDataSource);
    }

    /**
     * 创建声明式事务模板，供服务和 Repository 复用。
     *
     * @param cmAgentTransactionManager JDBC 事务管理器
     * @return Spring 事务模板
     */
    @Bean
    TransactionTemplate cmAgentTransactionTemplate(PlatformTransactionManager cmAgentTransactionManager) {
        return new TransactionTemplate(cmAgentTransactionManager);
    }

    /** 部署模式记录和排空检查使用同一数据源短事务；迁移先于此 Bean 初始化。 */
    @Bean
    com.cmagent.core.repository.RuntimeExecutionModeRepository jdbcRuntimeExecutionModeRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new com.cmagent.persistence.JdbcRuntimeExecutionModeRepository(
                cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /** 平台热生效配置覆盖仓储，与审计共用同一数据源与短事务模板以支持审计失败自动回滚。 */
    @Bean
    com.cmagent.core.repository.PlatformSettingRepository jdbcPlatformSettingRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new com.cmagent.persistence.JdbcPlatformSettingRepository(
                cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /**
     * 创建与审计 Repository 共用事务管理器的技能工作单元。
     *
     * <p>管理和运行服务通过该边界组合技能状态与严格审计；嵌套调用沿用 Spring 当前事务，
     * 不跨模型请求、外部调用或审批等待持有连接。</p>
     *
     * @param cmAgentTransactionTemplate CM Agent JDBC 事务模板
     * @return 技能短事务工作单元
     */
    @Bean
    SkillUnitOfWork jdbcSkillUnitOfWork(TransactionTemplate cmAgentTransactionTemplate) {
        return new SkillUnitOfWork() {
            @Override
            public <T> T execute(java.util.function.Supplier<T> operation) {
                return cmAgentTransactionTemplate.execute(status -> operation.get());
            }
        };
    }

    /** 创建技能定义 JDBC Repository。 */
    @Bean
    SkillDefinitionRepository jdbcSkillDefinitionRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillDefinitionRepository(cmAgentJdbcClient);
    }

    /** 创建不可变技能版本 JDBC Repository。 */
    @Bean
    SkillVersionRepository jdbcSkillVersionRepository(
            JdbcClient cmAgentJdbcClient, ObjectMapper objectMapper) {
        return new JdbcSkillVersionRepository(cmAgentJdbcClient, objectMapper);
    }

    /** 创建技能文本资源 JDBC Repository。 */
    @Bean
    SkillResourceRepository jdbcSkillResourceRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillResourceRepository(cmAgentJdbcClient);
    }

    /** 创建 Agent 技能绑定 JDBC Repository。 */
    @Bean
    AgentSkillBindingRepository jdbcAgentSkillBindingRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcAgentSkillBindingRepository(cmAgentJdbcClient);
    }

    /** 创建 Run 技能快照 JDBC Repository。 */
    @Bean
    RunSkillSnapshotRepository jdbcRunSkillSnapshotRepository(
            JdbcClient cmAgentJdbcClient, ObjectMapper objectMapper) {
        return new JdbcRunSkillSnapshotRepository(cmAgentJdbcClient, objectMapper);
    }

    /** 创建技能读取记录 JDBC Repository。 */
    @Bean
    SkillLoadRecordRepository jdbcSkillLoadRecordRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillLoadRecordRepository(cmAgentJdbcClient);
    }

    /** 创建技能依赖声明 JDBC Repository。 */
    @Bean
    SkillDependencyRepository jdbcSkillDependencyRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillDependencyRepository(cmAgentJdbcClient);
    }

    /** 创建技能依赖映射 JDBC Repository。 */
    @Bean
    SkillDependencyMappingRepository jdbcSkillDependencyMappingRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillDependencyMappingRepository(cmAgentJdbcClient);
    }

    /** 创建使用事务边界的技能预检 JDBC Repository。 */
    @Bean
    SkillPreflightRepository jdbcSkillPreflightRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new JdbcSkillPreflightRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /** 创建技能发布事实 JDBC Repository。 */
    @Bean
    SkillReleaseRepository jdbcSkillReleaseRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcSkillReleaseRepository(cmAgentJdbcClient);
    }

    /** 创建使用事务边界的技能试运行 JDBC Repository。 */
    @Bean
    SkillTrialRepository jdbcSkillTrialRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new JdbcSkillTrialRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /**
     * 创建带 JSON 工具关联映射和事务支持的 Agent 定义 Repository。
     *
     * @param cmAgentJdbcClient JDBC 客户端
     * @param objectMapper JSON 映射器
     * @param cmAgentTransactionTemplate 事务模板
     * @return Agent 定义 Repository
     */
    @Bean
    AgentDefinitionRepository jdbcAgentDefinitionRepository(
            JdbcClient cmAgentJdbcClient,
            ObjectMapper objectMapper,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcAgentDefinitionRepository(cmAgentJdbcClient, objectMapper, cmAgentTransactionTemplate);
    }

    /**
     * @param cmAgentJdbcClient JDBC 客户端 @return 工具定义 Repository
     */
    @Bean
    ToolDefinitionRepository jdbcToolDefinitionRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcToolDefinitionRepository(cmAgentJdbcClient);
    }

    /**
     * @param cmAgentJdbcClient JDBC 客户端 @return 工具授权 Repository
     */
    @Bean
    ToolGrantRepository jdbcToolGrantRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcToolGrantRepository(cmAgentJdbcClient);
    }

    /**
     * 创建带事务支持的审计 Repository。
     *
     * @param cmAgentJdbcClient          JDBC 客户端
     * @param cmAgentTransactionTemplate 事务模板
     * @return 审计事件 Repository
     */
    @Bean
    AuditEventRepository jdbcAuditEventRepository(
            JdbcClient cmAgentJdbcClient,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcAuditEventRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /**
     * @param cmAgentJdbcClient JDBC 客户端 @return 运行记录 Repository
     */
    @Bean
    RunRepository jdbcRunRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcRunRepository(cmAgentJdbcClient);
    }

    /** 创建支持原子多明细决定的 JDBC 审批 Repository。 */
    @Bean
    ToolApprovalRepository jdbcToolApprovalRepository(
            JdbcClient cmAgentJdbcClient, TransactionTemplate cmAgentTransactionTemplate) {
        return new JdbcToolApprovalRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /** 创建只保存密文载荷的 JDBC Runtime 检查点 Repository。 */
    @Bean
    RuntimeCheckpointRepository jdbcRuntimeCheckpointRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcRuntimeCheckpointRepository(cmAgentJdbcClient);
    }

    /** 创建会话元数据 Repository。 */
    @Bean
    ConversationRepository jdbcConversationRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcConversationRepository(cmAgentJdbcClient);
    }

    /** 创建使用事务和会话行锁的消息 Repository。 */
    @Bean
    ConversationMessageRepository jdbcConversationMessageRepository(
            JdbcClient cmAgentJdbcClient,
            ObjectMapper objectMapper,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcConversationMessageRepository(
                cmAgentJdbcClient, objectMapper, cmAgentTransactionTemplate);
    }

    /**
     * @param cmAgentJdbcClient JDBC 客户端 @return 模型配置 Repository
     */
    @Bean
    ModelConfigRepository jdbcModelConfigRepository(JdbcClient cmAgentJdbcClient) {
        return new JdbcModelConfigRepository(cmAgentJdbcClient);
    }

    /**
     * 创建带事务支持的工具调用 Repository。
     *
     * @param cmAgentJdbcClient          JDBC 客户端
     * @param cmAgentTransactionTemplate 事务模板
     * @return 工具调用 Repository
     */
    @Bean
    ToolCallRepository jdbcToolCallRepository(
            JdbcClient cmAgentJdbcClient,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcToolCallRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /**
     * 创建带 JSON 映射和事务支持的 HTTP 工具配置 Repository。
     *
     * @param cmAgentJdbcClient          JDBC 客户端
     * @param objectMapper               JSON 映射器
     * @param cmAgentTransactionTemplate 事务模板
     * @return HTTP 工具配置 Repository
     */
    @Bean
    HttpToolConfigRepository jdbcHttpToolConfigRepository(
            JdbcClient cmAgentJdbcClient,
            ObjectMapper objectMapper,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcHttpToolConfigRepository(cmAgentJdbcClient, objectMapper, cmAgentTransactionTemplate);
    }

    /**
     * 创建带行锁和事务支持的 MCP 发布 Repository。
     *
     * @param cmAgentJdbcClient          JDBC 客户端
     * @param cmAgentTransactionTemplate 事务模板
     * @return MCP 工具发布 Repository
     */
    @Bean
    McpToolPublicationRepository jdbcMcpToolPublicationRepository(
            JdbcClient cmAgentJdbcClient,
            TransactionTemplate cmAgentTransactionTemplate
    ) {
        return new JdbcMcpToolPublicationRepository(cmAgentJdbcClient, cmAgentTransactionTemplate);
    }

    /**
     * 创建 JDBC 默认租户和默认模型数据初始化器。
     *
     * @param cmAgentJdbcClient JDBC 客户端
     * @param cmAgentFlyway     Flyway 组件，用于保证迁移先于初始化执行
     * @return Spring 应用启动回调
     */
    @Bean
    ApplicationRunner defaultTenantDataInitializer(JdbcClient cmAgentJdbcClient, Flyway cmAgentFlyway) {
        return args -> {
            Timestamp now = Timestamp.from(Instant.now());
            // 初始化固定示例租户；NOT EXISTS 使重复启动保持幂等。
            cmAgentJdbcClient.sql("""
                            INSERT INTO tenants (id, code, name, enabled, created_at)
                            SELECT :id, :code, :name, true, :createdAt
                            WHERE NOT EXISTS (SELECT 1 FROM tenants WHERE id = :id)
                            """)
                    .param("id", DEFAULT_TENANT_ID)
                    .param("code", "default")
                    .param("name", "默认租户")
                    .param("createdAt", now)
                    .update();
            // 模型元数据不包含真实凭据，仅为本地 fake runtime 提供可引用的默认配置。
            cmAgentJdbcClient.sql("""
                            INSERT INTO model_configs (
                                id,
                                tenant_id,
                                provider_type,
                                display_name,
                                base_url,
                                model_name,
                                encrypted_api_key,
                                enabled,
                                created_at
                            )
                            SELECT :id,
                                   :tenantId,
                                   'OPENAI_COMPATIBLE',
                                   '默认模型',
                                   'https://example.invalid',
                                   'qwen-max',
                                   'not-configured',
                                   true,
                                   :createdAt
                            WHERE NOT EXISTS (SELECT 1 FROM model_configs WHERE id = :id)
                            """)
                    .param("id", DEFAULT_MODEL_PROVIDER_ID)
                    .param("tenantId", DEFAULT_TENANT_ID)
                    .param("createdAt", now)
                    .update();
            // 默认初始化结果只在首次插入时有排障价值；幂等重跑不输出，避免正常启动噪音。
            log.info("JDBC 默认数据初始化完成。tenantId={}, modelProviderId={}", DEFAULT_TENANT_ID, DEFAULT_MODEL_PROVIDER_ID);
        };
    }
}
