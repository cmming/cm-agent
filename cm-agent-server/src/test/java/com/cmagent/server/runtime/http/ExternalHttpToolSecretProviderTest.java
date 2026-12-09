package com.cmagent.server.runtime.http;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalHttpToolSecretProviderTest {
    private static final UUID TENANT_ID = UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_TENANT_ID = UUID.fromString("10000000-0000-0000-0000-000000000002");
    private static final String SECRET_REF = "secret/integration/api-key";
    private static final String SECRET_VALUE = "仅用于单元测试的敏感值";

    @Test
    /**
     * 验证或支持 {@code propertiesUseSecureDefaults} 所描述的测试场景。
     */
    void propertiesUseSecureDefaults() {
        HttpToolProperties properties = new HttpToolProperties();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.isAllowHttp()).isFalse();
        assertThat(properties.getAllowedHosts()).isEmpty();
        assertThat(properties.getSecrets()).isEmpty();
        assertThat(properties.getMinTimeout()).isEqualTo(Duration.ofMillis(100));
        assertThat(properties.getMaxTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(properties.getMaxResponseBytes()).isEqualTo(DataSize.ofKilobytes(256));
        assertThat(properties.maxResponseBytes()).isEqualTo(262_144);
        assertThat(properties.getMaxRedirects()).isEqualTo(3);
    }

    @Test
    /**
     * 验证或支持 {@code propertiesRejectConfigurationThatWidensAbsoluteSafetyBounds} 所描述的测试场景。
     */
    void propertiesRejectConfigurationThatWidensAbsoluteSafetyBounds() {
        HttpToolProperties properties = new HttpToolProperties();

        assertThatThrownBy(() -> properties.setMinTimeout(Duration.ofMillis(99)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.setMaxTimeout(Duration.ofSeconds(31)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.setMaxResponseBytes(DataSize.ofBytes(262_145)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.setMaxResponseBytes(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties.setMaxRedirects(4))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    /**
     * 验证或支持 {@code resolvesOnlyExactTenantAndSecretReferenceCompositeKey} 所描述的测试场景。
     */
    void resolvesOnlyExactTenantAndSecretReferenceCompositeKey() {
        HttpToolProperties properties = new HttpToolProperties();
        properties.setSecrets(Map.of(
                ExternalHttpToolSecretProvider.compositeKey(TENANT_ID, SECRET_REF), SECRET_VALUE
        ));
        ExternalHttpToolSecretProvider provider = new ExternalHttpToolSecretProvider(properties);

        assertThat(provider.resolve(TENANT_ID, SECRET_REF)).contains(SECRET_VALUE);
        assertThat(provider.resolve(OTHER_TENANT_ID, SECRET_REF)).isEmpty();
        assertThat(provider.resolve(TENANT_ID, "secret/integration/other")).isEmpty();
    }

    @Test
    /**
     * 验证或支持 {@code propertiesAndProviderToStringNeverExposeSecretValue} 所描述的测试场景。
     */
    void propertiesAndProviderToStringNeverExposeSecretValue() {
        HttpToolProperties properties = new HttpToolProperties();
        properties.setSecrets(Map.of(
                ExternalHttpToolSecretProvider.compositeKey(TENANT_ID, SECRET_REF), SECRET_VALUE
        ));
        ExternalHttpToolSecretProvider provider = new ExternalHttpToolSecretProvider(properties);

        assertThat(properties.toString()).doesNotContain(SECRET_VALUE);
        assertThat(provider.toString()).doesNotContain(SECRET_VALUE);
    }

    @Test
    /**
     * 验证或支持 {@code runtimeConfigurationBindsExternalPropertiesAndProvidesOverridableDefaultProvider} 所描述的测试场景。
     */
    void runtimeConfigurationBindsExternalPropertiesAndProvidesOverridableDefaultProvider() {
        ApplicationContextRunner defaultRunner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(HttpToolRuntimeConfiguration.class))
                .withPropertyValues(
                        "cm-agent.http-tools.enabled=true",
                        "cm-agent.http-tools.allowed-hosts[0]=api.example.com",
                        "cm-agent.http-tools.secrets[" +
                                ExternalHttpToolSecretProvider.compositeKey(TENANT_ID, SECRET_REF) + "]=" +
                                SECRET_VALUE
                );

        defaultRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(HttpToolSecretProvider.class);
            assertThat(context.getBean(HttpToolSecretProvider.class).resolve(TENANT_ID, SECRET_REF))
                    .contains(SECRET_VALUE);
            assertThat(context.getBean(HttpToolProperties.class).toString()).doesNotContain(SECRET_VALUE);
        });

        defaultRunner.withUserConfiguration(CustomSecretProviderConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(HttpToolSecretProvider.class);
            assertThat(context.getBean(HttpToolSecretProvider.class).resolve(TENANT_ID, SECRET_REF))
                    .contains("custom");
        });

        defaultRunner.withPropertyValues("cm-agent.http-tools.max-response-bytes=128KB").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(HttpToolProperties.class).maxResponseBytes()).isEqualTo(131_072);
        });

        defaultRunner.withPropertyValues("cm-agent.http-tools.max-response-bytes=65536").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(HttpToolProperties.class).maxResponseBytes()).isEqualTo(65_536);
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomSecretProviderConfiguration {
        @Bean
        /**
         * 验证或支持 {@code customHttpToolSecretProvider} 所描述的测试场景。
         */
        HttpToolSecretProvider customHttpToolSecretProvider() {
            return (tenantId, secretRef) -> java.util.Optional.of("custom");
        }
    }
}
