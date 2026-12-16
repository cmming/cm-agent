package com.cmagent.server.config;

import com.cmagent.agentscope.AgentScopeRuntimeAdapter;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.SkillAccessGateway;
import com.cmagent.core.runtime.ToolInvocationGateway;
import com.cmagent.core.runtime.ToolInvocationResult;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.server.security.BootstrapAdminConfiguration;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.security.JwtSecurityConfiguration;
import com.cmagent.server.security.ProfileSafetyValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ApplicationProfileConfigurationTest {
    private static final String EXTERNAL_LOCAL_JWT_SECRET = "external-local-jwt-secret-with-at-least-32-bytes";
    private static final String EXTERNAL_LOCAL_ADMIN_PASSWORD = "external-local-admin-password";
    private static final String EXTERNAL_TEST_JWT_SECRET = "external-test-jwt-secret-with-at-least-32-bytes";
    private static final String EXTERNAL_JWT_SECRET = "external-strict-jwt-secret-with-at-least-32-bytes";
    private static final String EXTERNAL_JDBC_URL = "jdbc:postgresql://external-host:5432/cm_agent";
    private static final String EXTERNAL_JDBC_USERNAME = "external-user";
    private static final String EXTERNAL_JDBC_PASSWORD = "external-password";

    /**
     * 验证或支持 {@code externalConfigProperties} 所描述的测试场景。
     *
     * @param profileSelector 测试辅助方法使用的 profileSelector 参数
     */
    private static String[] externalConfigProperties(String profileSelector) {
        return new String[]{
                profileSelector,
                "CM_AGENT_JWT_SECRET=" + EXTERNAL_JWT_SECRET,
                "CM_AGENT_JDBC_URL=" + EXTERNAL_JDBC_URL,
                "CM_AGENT_JDBC_USERNAME=" + EXTERNAL_JDBC_USERNAME,
                "CM_AGENT_JDBC_PASSWORD=" + EXTERNAL_JDBC_PASSWORD,
                "cm-agent.model-credentials.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        };
    }

    private static final String[] ISOLATED_LOCAL_DOTENV = {
            "CM_AGENT_LOCAL_ENV_PARENT=__cm_agent_test_isolated_parent__.env",
            "CM_AGENT_LOCAL_ENV_FILE=__cm_agent_test_isolated_local__.env"
    };

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            // 隔离开发者本机工作目录中的可选 `.env`，确保单元测试在有无 `.env` 的环境下结果完全一致。
            .withPropertyValues(ISOLATED_LOCAL_DOTENV)
            .withInitializer(new ConfigDataApplicationContextInitializer());

    private final ApplicationContextRunner productionGuardContextRunner = new ApplicationContextRunner()
            .withPropertyValues(ISOLATED_LOCAL_DOTENV)
            .withUserConfiguration(
                    ServerRepositoryConfiguration.class,
                    JwtSecurityConfiguration.class,
                    BootstrapAdminConfiguration.class,
                    BootstrapAdminProperties.class,
                    ProfileSafetyValidator.class,
                    TestAgentRuntimeConfiguration.class
            )
            .withInitializer(new ConfigDataApplicationContextInitializer());

    private final ApplicationContextRunner productionGuardWithoutRuntimeContextRunner = new ApplicationContextRunner()
            .withPropertyValues(ISOLATED_LOCAL_DOTENV)
            .withUserConfiguration(
                    ServerRepositoryConfiguration.class,
                    JwtSecurityConfiguration.class,
                    BootstrapAdminConfiguration.class,
                    BootstrapAdminProperties.class,
                    ProfileSafetyValidator.class
            )
            .withInitializer(new ConfigDataApplicationContextInitializer());

    private final ApplicationContextRunner realRuntimeProfileContextRunner = new ApplicationContextRunner()
            .withPropertyValues(ISOLATED_LOCAL_DOTENV)
            .withUserConfiguration(
                    AgentScopeRuntimeConfiguration.class,
                    ModelCredentialEncryptionConfiguration.class,
                    ProfileSafetyValidator.class)
            .withBean(ToolInvocationGateway.class,
                    () -> request -> ToolInvocationResult.succeeded("测试结果"))
            .withBean(SkillAccessGateway.class, () -> mock(SkillAccessGateway.class))
            .withBean(ModelConfigRepository.class, () -> mock(ModelConfigRepository.class))
            .withBean(RuntimeCheckpointRepository.class, () -> mock(RuntimeCheckpointRepository.class))
            // 本上下文只验证生产 profile 装配，不连接数据库；部署模式门禁由独立仓储合同覆盖。
            .withBean(com.cmagent.core.repository.RuntimeExecutionModeRepository.class,
                    () -> mock(com.cmagent.core.repository.RuntimeExecutionModeRepository.class))
            .withInitializer(new ConfigDataApplicationContextInitializer());

    @Test
    /**
     * 验证未显式传入 Profile 时，公共配置默认激活 {@code local} Profile 以支持本地便捷启动。
     */
    void defaultConfigurationActivatesLocalProfileWhenNoProfileSpecified() {
        contextRunner
                .withUserConfiguration(ProfileSafetyValidator.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertLocalProfileLoaded(context.getEnvironment());
                });
    }

    @Test
    /**
     * 验证当 {@code CM_AGENT_PROFILE} 或 {@code spring.profiles.active} 被显式置空导致无激活 Profile 时，
     * {@link ProfileSafetyValidator} 仍会拒绝启动。
     */
    void explicitEmptyProfileRejectsStartup() {
        contextRunner
                .withPropertyValues("CM_AGENT_PROFILE=")
                .withUserConfiguration(ProfileSafetyValidator.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("必须显式配置 spring.profiles.active 或 CM_AGENT_PROFILE");
                });
    }

    @Test
    /**
     * 验证或支持 {@code explicitSpringProfileArgumentCanActivateLocalProfileAndLoadLocalConfiguration} 所描述的测试场景。
     */
    void explicitSpringProfileArgumentCanActivateLocalProfileAndLoadLocalConfiguration() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> assertLocalProfileLoaded(context.getEnvironment()));
    }

    @Test
    /**
     * 验证或支持 {@code explicitSpringProfileArgumentCanActivateTestProfileAndLoadTestConfiguration} 所描述的测试场景。
     */
    void explicitSpringProfileArgumentCanActivateTestProfileAndLoadTestConfiguration() {
        contextRunner
                .withPropertyValues("spring.profiles.active=test")
                .run(context -> assertTestProfileLoaded(context.getEnvironment()));
    }

    @Test
    /**
     * 验证或支持 {@code localProfileVariablesOverrideCommonConfiguration} 所描述的测试场景。
     */
    void localProfileVariablesOverrideCommonConfiguration() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "CM_AGENT_JWT_SECRET=" + EXTERNAL_LOCAL_JWT_SECRET,
                        "CM_AGENT_BOOTSTRAP_ADMIN_PASSWORD=" + EXTERNAL_LOCAL_ADMIN_PASSWORD
                )
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isEqualTo(EXTERNAL_LOCAL_JWT_SECRET);
                    assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-password"))
                            .isEqualTo(EXTERNAL_LOCAL_ADMIN_PASSWORD);
                });
    }

    @Test
    /**
     * 验证或支持 {@code productionProfileProvidesJdbcConfigurationVariables} 所描述的测试场景。
     */
    void productionProfileProvidesJdbcConfigurationVariables() {
        contextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=production"))
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
                    assertThat(environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.agentscope.enabled", Boolean.class)).isTrue();
                    assertThat(environment.getProperty("cm-agent.http-tools.enabled", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.http-tools.allow-http", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isEqualTo(EXTERNAL_JWT_SECRET);
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.url")).isEqualTo(EXTERNAL_JDBC_URL);
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.username"))
                            .isEqualTo(EXTERNAL_JDBC_USERNAME);
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.password"))
                            .isEqualTo(EXTERNAL_JDBC_PASSWORD);
                });
    }

    @Test
    /**
     * 验证或支持 {@code localProfileRejectsFakeAndAgentScopeRuntimeTogether} 所描述的测试场景。
     */
    void localProfileRejectsFakeAndAgentScopeRuntimeTogether() {
        contextRunner
                .withUserConfiguration(ProfileSafetyValidator.class, TestAgentRuntimeConfiguration.class)
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "cm-agent.fake-runtime-enabled=true",
                        "cm-agent.agentscope.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("AgentScope 真实运行时与 fake runtime 不能同时启用");
                });
    }

    @Test
    /**
     * 验证或支持 {@code legacyProfileSelectorActivatesProductionInsteadOfFallingBackToLocal} 所描述的测试场景。
     */
    void legacyProfileSelectorActivatesProductionInsteadOfFallingBackToLocal() {
        contextRunner
                .withPropertyValues(externalConfigProperties("CM_AGENT_PROFILE=production"))
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getActiveProfiles()).containsExactly("production");
                    assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
                });
    }

    @Test
    /**
     * 验证或支持 {@code externalProductionConfigDataMapsControlledConfigurationVariables} 所描述的测试场景。
     *
     * @param configDirectory 测试辅助方法使用的 configDirectory 参数
     */
    void externalProductionConfigDataMapsControlledConfigurationVariables(@TempDir Path configDirectory)
            throws IOException {
        Files.writeString(configDirectory.resolve("application-production.yml"), """
                cm-agent:
                  security:
                    jwt-secret: external-production-jwt-secret-with-at-least-32-bytes
                  persistence:
                    jdbc:
                      url: jdbc:postgresql://external-host:5432/cm_agent
                      username: external-user
                      password: external-password
                      driver-class-name: org.postgresql.Driver
                """);

        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=production",
                        "spring.config.additional-location=optional:" + configDirectory.toUri()
                )
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getProperty("cm-agent.security.jwt-secret"))
                            .isEqualTo("external-production-jwt-secret-with-at-least-32-bytes");
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.url"))
                            .isEqualTo("jdbc:postgresql://external-host:5432/cm_agent");
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.username")).isEqualTo("external-user");
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.password")).isEqualTo("external-password");
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.driver-class-name"))
                            .isEqualTo("org.postgresql.Driver");
                });
    }

    @Test
    /**
     * 验证或支持 {@code prodProfileActivatesProductionVariableGroup} 所描述的测试场景。
     */
    void prodProfileActivatesProductionVariableGroup() {
        contextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=prod"))
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getActiveProfiles()).contains("prod", "production");
                    assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfileProvidesRealAgentScopeRuntimeWithoutTestRuntime} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfileProvidesRealAgentScopeRuntimeWithoutTestRuntime(String profile) {
        realRuntimeProfileContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment()
                            .getProperty("cm-agent.agentscope.enabled", Boolean.class)).isTrue();
                    assertThat(context).hasSingleBean(AgentRuntime.class);
                    assertThat(context).hasSingleBean(AgentScopeRuntimeAdapter.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfileRejectsAllowHttpEvenWhenHttpExecutorIsDisabled} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfileRejectsAllowHttpEvenWhenHttpExecutorIsDisabled(String profile) {
        productionGuardContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .withPropertyValues(
                        "cm-agent.http-tools.enabled=false",
                        "cm-agent.http-tools.allow-http=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 HTTP 明文协议");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /** 验证严格 profile 会拒绝把 AgentScope Studio 调试消息转发到外部服务。 */
    void strictProfileRejectsAgentScopeStudio(String profile) {
        productionGuardContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .withPropertyValues(
                        "cm-agent.http-tools.allow-http=false",
                        "cm-agent.agentscope.studio.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 AgentScope Studio 调试集成");
                });
    }

    @Test
    /**
     * 验证生产 Profile 默认复用 PostgreSQL 驱动并支持经外部环境变量切换至 MySQL，无需独立数据库 Profile 文件。
     */
    void productionProfileSupportsSwitchingPostgresAndMysqlViaEnvironment() {
        contextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=production"))
                .run(context -> assertDatabaseConfigLoaded(context.getEnvironment(), "org.postgresql.Driver"));

        contextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=production"))
                .withPropertyValues("CM_AGENT_JDBC_DRIVER_CLASS_NAME=com.mysql.cj.jdbc.Driver")
                .run(context -> assertDatabaseConfigLoaded(context.getEnvironment(), "com.mysql.cj.jdbc.Driver"));
    }

    @Test
    /**
     * 验证或支持 {@code productionProfileRejectsMissingJwtSecretWhenConfigDataDefaultsAreLoaded} 所描述的测试场景。
     */
    void productionProfileRejectsMissingJwtSecretWhenConfigDataDefaultsAreLoaded() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=production")
                .withPropertyValues("cm-agent.security.jwt-secret=")
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=" + EXTERNAL_JDBC_URL)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("未配置 cm-agent.security.jwt-secret");
                });
    }

    @Test
    /**
     * 验证或支持 {@code productionProfileRejectsMemoryPersistenceModeWhenJwtSecretExists} 所描述的测试场景。
     */
    void productionProfileRejectsMemoryPersistenceModeWhenJwtSecretExists() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=production")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=memory")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 必须使用 jdbc 持久化模式");
                });
    }

    @Test
    /**
     * 验证或支持 {@code uppercaseProductionProfileRejectsMemoryPersistenceModeWhenJwtSecretExists} 所描述的测试场景。
     */
    void uppercaseProductionProfileRejectsMemoryPersistenceModeWhenJwtSecretExists() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=PRODUCTION")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=memory")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 必须使用 jdbc 持久化模式");
                });
    }

    @Test
    /**
     * 验证 {@code MixedProductionAndTestProfilesEvenWhenBootstrapAdminDisabled} 异常场景会被正确拒绝。
     */
    void rejectsMixedProductionAndTestProfilesEvenWhenBootstrapAdminDisabled() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=production,test")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=jdbc:postgresql://localhost/cm_agent")
                .withPropertyValues("cm-agent.security.bootstrap-admin-enabled=false")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止与 local/test/postgres/mysql profile 同时启用");
                });
    }

    @Test
    /**
     * 验证或支持 {@code productionProfileRejectsFakeRuntimeWhenJdbcAndJwtAreConfigured} 所描述的测试场景。
     */
    void productionProfileRejectsFakeRuntimeWhenJdbcAndJwtAreConfigured() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=production")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=jdbc:postgresql://localhost/cm_agent")
                .withPropertyValues("cm-agent.fake-runtime-enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 fake runtime");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfilesRejectMemoryPersistenceMode} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfilesRejectMemoryPersistenceMode(String profile) {
        strictProfileContextRunner(profile)
                .withPropertyValues("cm-agent.persistence.mode=memory")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 必须使用 jdbc 持久化模式");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfilesRejectBootstrapAdmin} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfilesRejectBootstrapAdmin(String profile) {
        strictProfileContextRunner(profile)
                .withPropertyValues(
                        "cm-agent.security.bootstrap-admin-enabled=true",
                        "cm-agent.security.bootstrap-admin-password=local-password"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 bootstrap admin");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfilesRejectDevelopmentJwtFallback} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfilesRejectDevelopmentJwtFallback(String profile) {
        strictProfileContextRunner(profile)
                .withPropertyValues("cm-agent.security.allow-dev-jwt-fallback=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用开发 JWT 回退");
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /**
     * 验证或支持 {@code strictProfilesRejectFakeRuntime} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    void strictProfilesRejectFakeRuntime(String profile) {
        strictProfileContextRunner(profile)
                .withPropertyValues("cm-agent.fake-runtime-enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 fake runtime");
                });
    }

    @Test
    /**
     * 验证或支持 {@code strictProfileRejectsStartupWhenRealRuntimeBeanIsMissing} 所描述的测试场景。
     */
    void strictProfileRejectsStartupWhenRealRuntimeBeanIsMissing() {
        productionGuardWithoutRuntimeContextRunner
                .withPropertyValues("spring.profiles.active=production")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=" + EXTERNAL_JDBC_URL)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 必须提供真实 AgentRuntime");
                });
    }

    /**
     * 验证或支持 {@code strictProfileContextRunner} 所描述的测试场景。
     *
     * @param profile 测试辅助方法使用的 profile 参数
     */
    private ApplicationContextRunner strictProfileContextRunner(String profile) {
        return productionGuardContextRunner
                .withPropertyValues(
                        "spring.profiles.active=" + profile,
                        "cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET,
                        "cm-agent.persistence.mode=jdbc",
                        "cm-agent.persistence.jdbc.url=" + EXTERNAL_JDBC_URL
                );
    }

    @Test
    /**
     * 验证 {@code MixedProductionAndLocalProfilesBeforeLoadingMemoryDefaults} 异常场景会被正确拒绝。
     */
    void rejectsMixedProductionAndLocalProfilesBeforeLoadingMemoryDefaults() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=production,local")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=jdbc:postgresql://localhost/cm_agent")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止与 local/test/postgres/mysql profile 同时启用");
                });
    }

    @Test
    /**
     * 验证或支持 {@code supabaseProfileLoadsJdbcDefaultsFromConfigData} 所描述的测试场景。
     */
    void supabaseProfileLoadsJdbcDefaultsFromConfigData() {
        contextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=supabase"))
                .run(context -> {
                    Environment environment = context.getEnvironment();

                    assertThat(environment.getActiveProfiles()).contains("supabase", "production");
                    assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
                    assertThat(environment.getProperty("cm-agent.persistence.jdbc.driver-class-name"))
                            .isEqualTo("org.postgresql.Driver");
                    assertThat(environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.local-examples.enabled", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.skills.sandbox.enabled", Boolean.class)).isFalse();
                    assertThat(environment.getProperty("cm-agent.security.allow-dev-jwt-fallback")).isNull();
                    assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-enabled", Boolean.class))
                            .isFalse();
                    assertThat(environment.getProperty("cm-agent.security.public-api-docs-enabled", Boolean.class))
                            .isFalse();
                });
    }

    @Test
    /**
     * 验证或支持 {@code supabaseProfileRejectsMissingJdbcUrlWhenJwtSecretExists} 所描述的测试场景。
     */
    void supabaseProfileRejectsMissingJdbcUrlWhenJwtSecretExists() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=supabase")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.jdbc.url=")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("启用 jdbc 持久化模式时必须配置 cm-agent.persistence.jdbc.url");
                });
    }

    @Test
    /**
     * 验证或支持 {@code supabaseProfileRejectsMemoryPersistenceModeWhenJwtSecretExists} 所描述的测试场景。
     */
    void supabaseProfileRejectsMemoryPersistenceModeWhenJwtSecretExists() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=supabase")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=memory")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 必须使用 jdbc 持久化模式");
                });
    }

    @Test
    /**
     * 验证或支持 {@code supabaseProfileRejectsBootstrapAdminWhenJdbcConfigured} 所描述的测试场景。
     */
    void supabaseProfileRejectsBootstrapAdminWhenJdbcConfigured() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=supabase")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=jdbc:postgresql://localhost/cm_agent")
                .withPropertyValues("cm-agent.security.bootstrap-admin-enabled=true")
                .withPropertyValues("cm-agent.security.bootstrap-admin-password=local-password")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用 bootstrap admin");
                });
    }

    @Test
    /**
     * 验证或支持 {@code supabaseProfileRejectsTestProfileMixingWhenJdbcConfigured} 所描述的测试场景。
     */
    void supabaseProfileRejectsTestProfileMixingWhenJdbcConfigured() {
        productionGuardContextRunner
                .withPropertyValues("spring.profiles.active=supabase,test")
                .withPropertyValues("cm-agent.security.jwt-secret=" + EXTERNAL_TEST_JWT_SECRET)
                .withPropertyValues("cm-agent.persistence.mode=jdbc")
                .withPropertyValues("cm-agent.persistence.jdbc.url=jdbc:postgresql://localhost/cm_agent")
                .withPropertyValues("cm-agent.security.bootstrap-admin-enabled=false")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止与 local/test/postgres/mysql profile 同时启用");
                });
    }

    private static void assertDatabaseConfigLoaded(Environment environment, String driverClassName) {
        assertThat(environment.getActiveProfiles()).containsExactly("production");
        assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isEqualTo(EXTERNAL_JWT_SECRET);
        assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
        assertThat(environment.getProperty("cm-agent.persistence.jdbc.url")).isEqualTo(EXTERNAL_JDBC_URL);
        assertThat(environment.getProperty("cm-agent.persistence.jdbc.username")).isEqualTo(EXTERNAL_JDBC_USERNAME);
        assertThat(environment.getProperty("cm-agent.persistence.jdbc.password")).isEqualTo(EXTERNAL_JDBC_PASSWORD);
        assertThat(environment.getProperty("cm-agent.persistence.jdbc.driver-class-name")).isEqualTo(driverClassName);
        assertThat(environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("cm-agent.security.allow-dev-jwt-fallback")).isNull();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-enabled", Boolean.class)).isFalse();
    }

    /**
     * 断言 {@code local} Profile 在未引入本机私有 {@code .env} 时的内置安全基线与开发开关。
     *
     * @param environment 已加载配置数据的 Spring 环境
     */
    private static void assertLocalProfileLoaded(Environment environment) {
        assertThat(environment.getActiveProfiles()).containsExactly("local");
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
        assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isBlank();
        assertThat(environment.getProperty("cm-agent.security.allow-dev-jwt-fallback")).isNull();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-username")).isEqualTo("admin");
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-password")).isBlank();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-display-name")).isEqualTo("系统管理员");
        assertThat(environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("cm-agent.agentscope.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.local-examples.enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.persistence.mode")).isEqualTo("jdbc");
        assertThat(environment.getProperty("cm-agent.local-projects.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("cm-agent.local-projects.expose-tool-trace-payload", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.workspace-context.enabled", Boolean.class)).isFalse();
    }

    /**
     * 验证或支持 {@code assertTestProfileLoaded} 所描述的测试场景。
     *
     * @param environment 测试辅助方法使用的 environment 参数
     */
    private static void assertTestProfileLoaded(Environment environment) {
        assertThat(environment.getActiveProfiles()).containsExactly("test");
        assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isEqualTo(EXTERNAL_TEST_JWT_SECRET);
        assertThat(environment.getProperty("cm-agent.security.allow-dev-jwt-fallback")).isNull();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-username")).isEqualTo("admin");
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-password"))
                .isEqualTo("cm-agent-test-password-only");
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-display-name")).isEqualTo("测试管理员");
        assertThat(environment.getProperty("cm-agent.fake-runtime-enabled", Boolean.class)).isTrue();
        assertThat(environment.getProperty("cm-agent.http-tools.enabled", Boolean.class)).isFalse();
        assertThat(environment.getProperty("cm-agent.http-tools.allow-http", Boolean.class)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /** 验证严格生产 Profile 允许项目工具调用轨迹载荷开关按需开启或关闭（不限制）。 */
    void strictProfileAllowsExposeToolTracePayloadToggle(String profile) {
        productionGuardContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .withPropertyValues("cm-agent.local-projects.expose-tool-trace-payload=true")
                .withPropertyValues("cm-agent.client-projects.expose-tool-trace-payload=true")
                .run(context -> assertThat(context).hasNotFailed());

        productionGuardContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .withPropertyValues("cm-agent.local-projects.expose-tool-trace-payload=false")
                .withPropertyValues("cm-agent.client-projects.expose-tool-trace-payload=false")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    /** 验证 local Profile 默认开启并支持通过环境变量随时关闭本地项目工具调用轨迹载荷透出。 */
    void localProfileSupportsExposeToolTracePayloadViaEnv() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD=false")
                .run(context -> assertThat(context.getEnvironment()
                        .getProperty("cm-agent.local-projects.expose-tool-trace-payload", Boolean.class)).isFalse());
    }

    @ParameterizedTest
    @ValueSource(strings = {"production", "prod", "supabase"})
    /** 验证严格生产 Profile 启用从本机 Codex 目录读取技能时直接拒绝启动。 */
    void strictProfileRejectsSkillCodexImport(String profile) {
        productionGuardContextRunner
                .withPropertyValues(externalConfigProperties("spring.profiles.active=" + profile))
                .withPropertyValues("cm-agent.skills.codex-import.enabled=true")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasMessageContaining("production/prod/supabase profile 禁止启用从本机 Codex 目录读取技能");
                });
    }

    @Test
    /** 验证 local Profile 默认开启本机 Codex 技能读取并支持环境变量关闭。 */
    void localProfileEnablesSkillCodexImportByDefault() {
        contextRunner
                .withPropertyValues("spring.profiles.active=local")
                .run(context -> assertThat(context.getEnvironment()
                        .getProperty("cm-agent.skills.codex-import.enabled", Boolean.class)).isTrue());

        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=local",
                        "CM_AGENT_SKILL_CODEX_IMPORT_ENABLED=false")
                .run(context -> assertThat(context.getEnvironment()
                        .getProperty("cm-agent.skills.codex-import.enabled", Boolean.class)).isFalse());
    }

    @Configuration(proxyBeanMethods = false)
    static class TestAgentRuntimeConfiguration {
        @Bean
        /**
         * 验证或支持 {@code agentRuntime} 所描述的测试场景。
         */
        AgentRuntime agentRuntime() {
            return request -> null;
        }
    }
}
