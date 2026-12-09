package com.cmagent.server.web;

import com.cmagent.server.security.JwtService;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.security.ConsoleSessionCookie;
import com.cmagent.server.security.CurrentUserResponse;
import com.cmagent.server.security.LoginRequest;
import com.cmagent.server.security.LoginResponse;
import com.cmagent.server.config.LocalProjectProperties;
import com.cmagent.server.config.ClientProjectProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
/** 登录和当前用户信息接口，不在响应中暴露任何敏感配置。 */
public class AuthController {
    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final List<String> PERMISSIONS = List.of(
            "agent:run",
            "agent:approve",
            "agent:read",
            "agent:write",
            "agent:delete",
            "model:read",
            "model:write",
            "model:delete",
            "tool:read",
            "tool:grant",
            "tool:delete",
            "tool:debug",
            "tool:mcp:invoke",
            "skill:read",
            "skill:write",
            "sandbox:read",
            "sandbox:write",
            "sandbox:delete",
            "sandbox:test",
            "sandbox:credential:write",
            "audit:read",
            "apikey:write"
    );

    private final JwtService jwtService;
    private final BootstrapAdminProperties bootstrapAdminProperties;
    private final AuditAppender auditAppender;
    /** 默认独立关闭；部署配置只影响当前bootstrap主体，不修改角色、数据库权限或Agent工具grant。 */
    private LocalProjectProperties localProjects=new LocalProjectProperties();
    /** 已配对设备项目可在 Server 本机项目关闭时独立提供项目权限。 */
    private ClientProjectProperties clientProjects=new ClientProjectProperties();
    /** 可信Spring环境再次限定local/test；不能靠客户端声明本机模式获得项目权限。 */
    private org.springframework.core.env.Environment environment;

    /** 保留既有构造器给独立认证测试；生产装配按配置显式选择项目权限，不引入原生组件依赖。 */
    /** 既有测试入口；只配置 Server 本机项目。 */
    void configureLocalProjects(org.springframework.beans.factory.ObjectProvider<LocalProjectProperties> provider,
                                org.springframework.core.env.Environment environment) {
        configureProjects(provider, null, environment);
    }

    /** 生产装配同时读取两种项目开关，但两者仍使用独立部署策略。 */
    @org.springframework.beans.factory.annotation.Autowired
    void configureProjects(org.springframework.beans.factory.ObjectProvider<LocalProjectProperties> localProvider,
                           org.springframework.beans.factory.ObjectProvider<ClientProjectProperties> clientProvider,
                           org.springframework.core.env.Environment environment) {
        localProjects=localProvider.getIfAvailable(LocalProjectProperties::new);
        clientProjects=clientProvider==null?new ClientProjectProperties()
                :clientProvider.getIfAvailable(ClientProjectProperties::new);
        this.environment=environment;
        if(localProjects.isEnabled()||clientProjects.isEnabled())projectLoginPermissions();
    }
    /**
     * 创建 {@code AuthController} 实例并保存其运行所需依赖。
     *
     * @param jwtService 负责当前业务流程的服务。
     * @param bootstrapAdminProperties 启动管理员账号及凭据引用配置
     * @param auditAppender 负责追加安全审计事件的组件。
     */
    public AuthController(JwtService jwtService, BootstrapAdminProperties bootstrapAdminProperties, AuditAppender auditAppender) {
        this.jwtService = jwtService;
        this.bootstrapAdminProperties = bootstrapAdminProperties;
        this.auditAppender = auditAppender;
    }

    /**
     * 校验登录凭据并签发访问令牌。
     *
     * @param request 用户名和密码
     * @param httpRequest 当前 HTTP 请求，用于按实际协议设置 Cookie 安全属性
     * @param httpResponse 当前 HTTP 响应，用于写入前端不可读取的会话 Cookie
     * @return 访问令牌及当前主体信息；保留令牌字段以兼容既有 API 客户端和 v1 控制台
     * @throws ResponseStatusException 凭据无效或 bootstrap admin 未启用时抛出
     */
    @PostMapping("/login")
    public LoginResponse login(@RequestBody LoginRequest request,
                               HttpServletRequest httpRequest,
                               HttpServletResponse httpResponse) {
        String username = principalFrom(request);
        String password = request == null || request.password() == null ? "" : request.password();
        if (!bootstrapAdminProperties.isBootstrapAdminEnabled()) {
            // 登录失败属于安全相关事件：审计已记录 LOGIN FAILED，应用日志补一条 WARN
            // 便于把瞬时失败风暴与配置错误（bootstrap admin 根本未启用）区分开。
            // 只输出提交的用户名，不输出密码。
            log.warn("登录被拒绝。principalId={}, reason=bootstrap admin 未启用", username);
            auditLogin(username, "FAILED", "bootstrap admin 未启用");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "bootstrap admin 未启用");
        }
        if (!bootstrapAdminProperties.getBootstrapAdminUsername().equals(username)
                || !bootstrapAdminProperties.getBootstrapAdminPassword().equals(password)) {
            log.warn("登录被拒绝。principalId={}, reason=凭据不匹配", username);
            auditLogin(username, "FAILED", "用户名或密码错误");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        String configuredUsername = bootstrapAdminProperties.getBootstrapAdminUsername();
        String displayName = bootstrapAdminProperties.getBootstrapAdminDisplayName();
        List<String> permissions=projectLoginPermissions();
        String token = jwtService.createToken(TENANT_ID, configuredUsername, displayName, permissions);
        httpResponse.addHeader(
                HttpHeaders.SET_COOKIE,
                ConsoleSessionCookie.active(token, httpRequest.isSecure()).toString()
        );
        auditLogin(configuredUsername, "SUCCEEDED", "登录成功");
        // 登录成功只记录主体标识，绝不含 token 或密码；token 已写入 HttpOnly Cookie 与响应体。
        log.info("登录成功。principalId={}, tenantId={}", configuredUsername, TENANT_ID);
        return new LoginResponse(TENANT_ID.toString(), configuredUsername, displayName, permissions, token);
    }

    /**
     * 供同包 {@link DesktopLoginController} 复用：在桌面一次性票据校验通过后签发与普通登录完全一致的
     * HttpOnly 会话 Cookie，并写入安全审计，避免两处权限计算漂移。
     *
     * @param httpRequest  当前 HTTP 请求
     * @param httpResponse 当前 HTTP 响应
     */
    void issueDesktopBootstrapCookie(HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        if (!bootstrapAdminProperties.isBootstrapAdminEnabled()) {
            auditDesktopLogin("FAILED", "bootstrap admin 未启用");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "bootstrap admin 未启用");
        }
        String configuredUsername = bootstrapAdminProperties.getBootstrapAdminUsername();
        String displayName = bootstrapAdminProperties.getBootstrapAdminDisplayName();
        List<String> permissions = projectLoginPermissions();
        String token = jwtService.createToken(TENANT_ID, configuredUsername, displayName, permissions);
        httpResponse.addHeader(
                HttpHeaders.SET_COOKIE,
                ConsoleSessionCookie.active(token, httpRequest.isSecure()).toString()
        );
        auditDesktopLogin("SUCCEEDED", "桌面一次性票据登录成功");
        log.info("桌面一次性登录成功。principalId={}, tenantId={}", configuredUsername, TENANT_ID);
    }

    /**
     * 记录桌面一次性登录的成功或拒绝审计，不记录任何票据原文。
     *
     * @param status  审计结果状态（SUCCEEDED / FAILED）
     * @param message 已脱敏的中文原因
     */
    void auditDesktopLogin(String status, String message) {
        auditAppender.append(
                TENANT_ID,
                bootstrapAdminProperties.getBootstrapAdminUsername(),
                "DESKTOP_LOGIN",
                "AUTH",
                "desktop-single-use-ticket",
                status,
                message
        );
    }

    /** 只在完整本机部署或显式配置系统配置权限时追加白名单权限；默认均保持原固定登录权限集合。 */
    private List<String> projectLoginPermissions() {
        bootstrapAdminProperties.validateSettingsPermissions();
        boolean hasProjectPermissions = localProjects.isEnabled() || clientProjects.isEnabled();
        boolean hasSettingsPermissions = !bootstrapAdminProperties.getBootstrapAdminSettingsPermissions().isEmpty();
        if (!hasProjectPermissions && !hasSettingsPermissions) {
            return PERMISSIONS;
        }
        var profiles = environment == null ? List.<String>of() : Arrays.asList(environment.getActiveProfiles());
        boolean allowNonProductionBootstrap = profiles.stream()
                .anyMatch(value -> "local".equalsIgnoreCase(value) || "test".equalsIgnoreCase(value))
                && profiles.stream().noneMatch(value ->
                "prod".equalsIgnoreCase(value) || "production".equalsIgnoreCase(value) || "supabase".equalsIgnoreCase(value));
        var permissions = new ArrayList<>(PERMISSIONS);
        if (hasProjectPermissions) {
            localProjects.validate();
            clientProjects.validate();
            if (!allowNonProductionBootstrap) {
                throw new IllegalStateException("本地项目bootstrap授权仅允许明确启用的local/test部署");
            }
            if (localProjects.isEnabled()) permissions.addAll(localProjects.getBootstrapPermissions());
            if (clientProjects.isEnabled()) permissions.addAll(List.of("project:read", "project:manage",
                    "project:write", "project:execute"));
        }
        if (hasSettingsPermissions) {
            // 平台级配置权限仅在显式 local/test 环境允许通过 bootstrap admin 附加，生产环境必须由外部身份系统签发。
            if (!allowNonProductionBootstrap) {
                throw new IllegalStateException("bootstrap admin 附加系统配置权限仅允许明确启用的 local/test 部署");
            }
            permissions.addAll(bootstrapAdminProperties.getBootstrapAdminSettingsPermissions());
        }
        return permissions.stream().distinct().toList();
    }

    /**
     * 清除控制台浏览器会话。接口保持公开，使过期或损坏的 Cookie 也能被可靠删除。
     *
     * @param request 当前 HTTP 请求，用于按实际协议设置 Cookie 安全属性
     * @return 不包含响应体的成功结果
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, ConsoleSessionCookie.expired(request.isSecure()).toString())
                .build();
    }

    /**
     * 返回当前 JWT 主体的非敏感信息。
     *
     * @return 当前用户信息
     * @throws ResponseStatusException 请求未携带有效认证主体时抛出
     */
    @GetMapping("/me")
    public CurrentUserResponse me() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new CurrentUserResponse(
                session.tenantId().toString(),
                session.principalId(),
                session.displayName(),
                session.permissions()
        );
    }

    /**
     * 将认证信息转换为平台主体，并校验所需身份字段完整。
     *
     * @param request 客户端提交的登录凭据
     */
    private String principalFrom(LoginRequest request) {
        if (request == null || request.username() == null || request.username().isBlank()) {
            return "anonymous";
        }
        return request.username();
    }

    /**
     * 记录登录成功或失败审计，并在严格模式下传播写入失败。
     *
     * @param principalId 目标 principal 标识，用于定位本次处理对象。
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     * @param message 处理结果或审计消息。
     */
    private void auditLogin(String principalId, String status, String message) {
        auditAppender.append(
                TENANT_ID,
                principalId,
                "LOGIN",
                "AUTH",
                "bootstrap-admin",
                status,
                message
        );
    }
}
