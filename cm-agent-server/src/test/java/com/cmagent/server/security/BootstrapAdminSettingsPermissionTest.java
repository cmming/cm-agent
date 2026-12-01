package com.cmagent.server.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 验证 Bootstrap 管理员可选附加系统配置权限的安全白名单与生产 Profile 禁令。
 */
class BootstrapAdminSettingsPermissionTest {

    @Test
    void 默认不附加任何系统配置权限且允许显式附加受控白名单权限() {
        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setActiveProfiles("local");
        BootstrapAdminProperties props = new BootstrapAdminProperties(localEnv);
        assertThat(props.getBootstrapAdminSettingsPermissions()).isEmpty();

        props.setBootstrapAdminEnabled(true);
        props.setBootstrapAdminPassword("local-dev-password-only");
        props.setBootstrapAdminSettingsPermissions(List.of("settings:read", "settings:write"));
        props.validate();

        assertThat(props.getBootstrapAdminSettingsPermissions()).containsExactly("settings:read", "settings:write");
    }

    @Test
    void 拒绝附加白名单以外的任意权限码以及重复项() {
        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setActiveProfiles("local");
        BootstrapAdminProperties props = new BootstrapAdminProperties(localEnv);
        props.setBootstrapAdminSettingsPermissions(List.of("settings:read", "admin:super"));

        assertThatThrownBy(props::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("仅允许 settings:read 与 settings:write");

        props.setBootstrapAdminSettingsPermissions(List.of("settings:read", "settings:read"));
        assertThatThrownBy(props::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("不能重复");
    }

    @Test
    void 严格生产Profile禁止配置bootstrapAdminSettingsPermissions() {
        for (String profile : List.of("prod", "production", "supabase")) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(profile);
            BootstrapAdminProperties props = new BootstrapAdminProperties(env);
            props.setBootstrapAdminEnabled(false);
            props.setBootstrapAdminSettingsPermissions(List.of("settings:read"));

            assertThatThrownBy(props::validate)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("禁止配置 bootstrap admin 系统配置权限");
        }
    }
}
