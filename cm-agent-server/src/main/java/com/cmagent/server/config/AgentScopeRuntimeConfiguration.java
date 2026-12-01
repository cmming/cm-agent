package com.cmagent.server.config;

import com.cmagent.agentscope.AgentScopeRuntimeAdapter;
import com.cmagent.agentscope.AgentScopeRuntimeOptions;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.ModelCredentialProvider;
import com.cmagent.core.runtime.ToolInvocationGateway;
import com.cmagent.core.runtime.SkillAccessGateway;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.server.runtime.DatabaseModelCredentialProvider;
import com.cmagent.server.runtime.ModelCredentialCipher;
import com.cmagent.server.runtime.RepositoryAgentStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.state.AgentStateStore;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.Objects;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AgentScopeRuntimeProperties.class)
@ConditionalOnProperty(prefix = "cm-agent.agentscope", name = "enabled", havingValue = "true")
/** AgentScope 真实运行时的条件化装配，凭据由外部提供者按租户隔离。 */
public class AgentScopeRuntimeConfiguration {

    /**
     * 创建 AgentScope 运行时配置校验回调。
     *
     * @param properties         AgentScope 配置属性
     * @param fakeRuntimeEnabled 是否启用 fake runtime
     * @return Spring 初始化回调
     * @throws IllegalStateException 配置冲突或参数不合法时抛出
     */
    @Bean
    InitializingBean agentScopeRuntimePropertiesValidator(
            AgentScopeRuntimeProperties properties,
            @Value("${cm-agent.fake-runtime-enabled:false}") boolean fakeRuntimeEnabled
    ) {
        return () -> properties.validate(fakeRuntimeEnabled);
    }

    /**
     * 创建从数据库按租户和模型配置解析凭据的默认提供者。
     *
     * @param repository 模型配置仓储
     * @param cipher     数据库模型凭据编解码器
     * @return 数据库模型凭据提供者
     */
    @Bean
    @ConditionalOnMissingBean({AgentRuntime.class, ModelCredentialProvider.class})
    ModelCredentialProvider databaseModelCredentialProvider(
            ModelConfigRepository repository,
            ModelCredentialCipher cipher
    ) {
        return new DatabaseModelCredentialProvider(repository, cipher);
    }

    /** 创建使用 AES/GCM 密文持久化 AgentScope 状态的 Store。 */
    @Bean
    @ConditionalOnMissingBean(AgentRuntime.class)
    AgentStateStore agentScopeStateStore(
            RuntimeCheckpointRepository repository,
            ModelCredentialCipher cipher,
            ObjectProvider<ObjectMapper> objectMapper,
            AgentScopeRuntimeProperties properties
    ) {
        return new RepositoryAgentStateStore(
                repository, cipher, objectMapper.getIfAvailable(ObjectMapper::new),
                Clock.systemUTC(), properties::getApprovalTtl);
    }

    /**
     * 创建 AgentScope 真实运行时，并接入受治理的工具调用网关。
     *
     * @param properties         AgentScope 运行时配置
     * @param credentialProvider Spring 管理的模型凭据提供者
     * @param gateway            工具调用治理网关
     * @param skillGateway       技能正文读取治理网关
     * @return AgentScope AgentRuntime
     * @throws IllegalStateException 未找到模型凭据提供者或运行时配置不合法时抛出
     */
    @Bean
    @ConditionalOnMissingBean(AgentRuntime.class)
    AgentRuntime agentScopeRuntime(
            AgentScopeRuntimeProperties properties,
            ObjectProvider<ModelCredentialProvider> credentialProvider,
            ToolInvocationGateway gateway,
            AgentStateStore stateStore,
            SkillAccessGateway skillGateway,
            com.cmagent.core.repository.RuntimeExecutionModeRepository modes
    ) {
        properties.validate(false);
        ModelCredentialProvider provider = Objects.requireNonNull(
                credentialProvider.getIfAvailable(),
                "启用 AgentScope runtime 时必须配置 ModelCredentialProvider");
        java.util.function.Supplier<AgentScopeRuntimeOptions> optionsSupplier = () -> new AgentScopeRuntimeOptions(
                properties.getModelTimeout(), properties.getToolTimeout(), properties.getModelMaxAttempts(),
                properties.isPermissionEnabled());
        // 启动阶段先校验一次当前参数合法性，避免非法配置延迟到首次 Run 才暴露。
        optionsSupplier.get();
        var mode = com.cmagent.agentscope.AgentScopeExecutionMode.parse(properties.getExecutionMode());
        modes.activate(mode.configValue());
        // Run 编排先登记 RUNNING，再进入凭据解析；在途记录因此阻塞切换。旧实例在数据集模式改变后
        // 不得用缓存继续调用模型/工具，失败在凭据读取前返回受控拒绝。读取故障继续抛出，不假装匹配。
        ModelCredentialProvider guardedProvider = new ModelCredentialProvider() {
            @Override
            public com.cmagent.core.runtime.ModelCredential resolve(java.util.UUID tenant, java.util.UUID model) {
                verifyMode();
                return provider.resolve(tenant, model);
            }

            @Override
            public com.cmagent.core.runtime.ModelCredential resolve(java.util.UUID tenant, java.util.UUID model,
                    String expectedFingerprint) {
                verifyMode();
                return provider.resolve(tenant, model, expectedFingerprint);
            }

            private void verifyMode() {
                if (!mode.configValue().equals(modes.currentMode())) {
                    throw new com.cmagent.core.runtime.RuntimeExecutionModeConflictException();
                }
            }
        };
        return AgentScopeRuntimeAdapter.create(
                guardedProvider, gateway, optionsSupplier, Clock.systemUTC(), stateStore, skillGateway, mode);
    }
}
