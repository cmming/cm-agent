package com.cmagent.server.security;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/** 本地/测试 bootstrap admin 配置；生产 profile 必须显式禁止该能力。 */
@Component
@ConfigurationProperties(prefix = "cm-agent.security")
public class BootstrapAdminProperties {
    private static final String DEFAULT_USERNAME = "admin";
    private static final String DEFAULT_DISPLAY_NAME = "系统管理员";
    /** 仅允许在非生产 bootstrap admin 上可选附带的平台系统配置权限白名单。 */
    private static final java.util.Set<String> ALLOWED_SETTINGS_PERMISSIONS =
            java.util.Set.of("settings:read", "settings:write");

    private final Environment environment;
    /** 是否启用本地/测试 bootstrap 初始管理员；生产 profile 必须保持关闭。 */
    private boolean bootstrapAdminEnabled;
    /** bootstrap 初始管理员登录用户名，默认 admin。 */
    private String bootstrapAdminUsername = DEFAULT_USERNAME;
    /** bootstrap 初始管理员登录密码，仅用于本地/测试认证，生产严禁配置。 */
    private String bootstrapAdminPassword = "";
    /** bootstrap 初始管理员在控制台与审计记录中的中文展示名称。 */
    private String bootstrapAdminDisplayName = DEFAULT_DISPLAY_NAME;
    /** 默认空列表，不扩大既有测试或基础管理员权限；仅在显式配置且处于 local/test 时附加。 */
    private java.util.List<String> bootstrapAdminSettingsPermissions = java.util.List.of();

    /**
     * 创建 {@code BootstrapAdminProperties} 实例并保存其运行所需依赖。
     *
     * <p>显式标注 {@link Autowired} 是为了向 Spring Boot 3 配置元数据处理器表明该单参构造器用于
     * Spring 依赖注入而非隐式 {@code @ConstructorBinding}，否则处理器会只生成错误的
     * {@code cm-agent.security.environment} 而遗漏全部 {@code bootstrap-admin-*} 配置项。</p>
     *
     * @param environment Spring 环境及当前激活 profile。
     */
    @Autowired
    public BootstrapAdminProperties(Environment environment) {
        this.environment = environment;
    }

    /**
     * @return 是否启用 bootstrap admin。
     */
    public boolean isBootstrapAdminEnabled() {
        return bootstrapAdminEnabled;
    }

    /**
     * @param bootstrapAdminEnabled 是否启用 bootstrap admin。
     */
    public void setBootstrapAdminEnabled(boolean bootstrapAdminEnabled) {
        this.bootstrapAdminEnabled = bootstrapAdminEnabled;
    }

    /**
     * @return bootstrap admin 用户名；为空时使用本地默认用户名。
     */
    public String getBootstrapAdminUsername() {
        return blankToDefault(bootstrapAdminUsername, DEFAULT_USERNAME);
    }

    /**
     * @param bootstrapAdminUsername bootstrap admin 用户名。
     */
    public void setBootstrapAdminUsername(String bootstrapAdminUsername) {
        this.bootstrapAdminUsername = bootstrapAdminUsername;
    }

    /**
     * @return bootstrap admin 密码；调用方不得记录该值。
     */
    public String getBootstrapAdminPassword() {
        return bootstrapAdminPassword == null ? "" : bootstrapAdminPassword;
    }

    /**
     * @param bootstrapAdminPassword bootstrap admin 密码，仅用于本地/测试认证。
     */
    public void setBootstrapAdminPassword(String bootstrapAdminPassword) {
        this.bootstrapAdminPassword = bootstrapAdminPassword;
    }

    /**
     * @return bootstrap admin 展示名称。
     */
    public String getBootstrapAdminDisplayName() {
        return blankToDefault(bootstrapAdminDisplayName, DEFAULT_DISPLAY_NAME);
    }

    /**
     * @param bootstrapAdminDisplayName bootstrap admin 展示名称。
     */
    public void setBootstrapAdminDisplayName(String bootstrapAdminDisplayName) {
        this.bootstrapAdminDisplayName = bootstrapAdminDisplayName;
    }

    /**
     * 返回显式配置附带给 bootstrap admin 的平台系统配置权限子集。
     *
     * @return 不可变权限列表，默认为空
     */
    public java.util.List<String> getBootstrapAdminSettingsPermissions() {
        return bootstrapAdminSettingsPermissions;
    }

    /**
     * 设置可选附带给 bootstrap admin 的平台系统配置权限，仅允许 {@code settings:read} 与 {@code settings:write}。
     *
     * @param permissions 配置的权限集合，传 {@code null} 时按空列表处理
     */
    public void setBootstrapAdminSettingsPermissions(java.util.List<String> permissions) {
        this.bootstrapAdminSettingsPermissions = permissions == null
                ? java.util.List.of()
                : java.util.List.copyOf(permissions);
    }

    /**
     * 校验 bootstrap admin 附加的系统配置权限白名单，防止误配通配符或越权权限码。
     *
     * @throws IllegalStateException 包含未知或重复权限项，或在生产 profile 下配置时抛出
     */
    public void validateSettingsPermissions() {
        if (bootstrapAdminSettingsPermissions.isEmpty()) {
            return;
        }
        if (hasProductionProfile()) {
            throw new IllegalStateException("production/prod/supabase profile 禁止配置 bootstrap admin 系统配置权限");
        }
        if (bootstrapAdminSettingsPermissions.size() > ALLOWED_SETTINGS_PERMISSIONS.size()
                || bootstrapAdminSettingsPermissions.stream().distinct().count() != bootstrapAdminSettingsPermissions.size()
                || !ALLOWED_SETTINGS_PERMISSIONS.containsAll(bootstrapAdminSettingsPermissions)) {
            throw new IllegalStateException(
                    "cm-agent.security.bootstrap-admin-settings-permissions 仅允许 settings:read 与 settings:write 且不能重复");
        }
    }

    /**
     * 校验 bootstrap admin 是否违反生产 profile 安全约束。
     *
     * @throws IllegalStateException 生产环境启用 bootstrap admin 或缺少密码时抛出
     */
    public void validate() {
        validateSettingsPermissions();
        if (!bootstrapAdminEnabled) {
            return;
        }
        if (hasProductionProfile()) {
            String profileLabel = hasSupabaseProfile()
                    ? "production/prod/supabase profile"
                    : "production/prod profile";
            throw new IllegalStateException(profileLabel + " 禁止启用 bootstrap admin");
        }
        if (getBootstrapAdminPassword().isBlank()) {
            throw new IllegalStateException("启用 bootstrap admin 时必须配置 cm-agent.security.bootstrap-admin-password");
        }
    }

    /**
     * 判断是否存在方法名所描述的目标。
     */
    private boolean hasProductionProfile() {
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(profile -> "production".equalsIgnoreCase(profile)
                        || "prod".equalsIgnoreCase(profile)
                        || "supabase".equalsIgnoreCase(profile));
    }

    /**
     * 判断是否存在方法名所描述的目标。
     */
    private boolean hasSupabaseProfile() {
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(profile -> "supabase".equalsIgnoreCase(profile));
    }

    /**
     * 将空白配置回退为安全默认值，并裁剪非空文本两侧空格。
     *
     * @param value 待检查、转换或规范化的值。
     * @param defaultValue 配置缺失或空白时采用的默认值
     */
    private String blankToDefault(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
