package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.service.LocalToolExampleSummary;
import com.cmagent.server.service.MysqlLocalExampleService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 提供固定内置 LOCAL 示例的只读目录和显式安装入口。
 *
 * <p>本控制器始终随 Web 应用装配，不直接加 {@code @Profile} 或持久化条件注解：
 * 否则在桌面版（{@code local} + 内嵌 PostgreSQL）、{@code test}、{@code memory} 或生产 profile 下，
 * 控制台发出的 {@code GET /api/tools/local-examples} 会落入 {@link ToolController} 的
 * {@code PUT/DELETE /api/tools/{id}} 路径映射并触发 HTTP 405。真正的示例查询、安装与执行器注册仍由
 * {@link MysqlLocalExampleService} 及注册配置严格限制在非生产环境且显式启用
 * {@code cm-agent.local-examples.enabled=true} 与 {@code jdbc} 持久化的场景。</p>
 */
@RestController
@RequestMapping("/api/tools/local-examples")
public class LocalToolExampleController {
    private final PermissionEvaluator permissionEvaluator;
    private final AuditAppender auditAppender;
    private final ObjectProvider<MysqlLocalExampleService> serviceProvider;

    /**
     * 校验并构造 {@code LocalToolExampleController} 实例。
     *
     * @param permissionEvaluator 执行主体权限判断的组件。
     * @param auditAppender 负责追加安全审计事件的组件。
     * @param serviceProvider 本地工具示例服务提供者，仅在非生产且启用 {@code cm-agent.local-examples.enabled=true} 与 {@code jdbc} 时可用
     */
    public LocalToolExampleController(
            PermissionEvaluator permissionEvaluator,
            AuditAppender auditAppender,
            ObjectProvider<MysqlLocalExampleService> serviceProvider
    ) {
        this.permissionEvaluator = Objects.requireNonNull(permissionEvaluator, "permissionEvaluator 不能为空");
        this.auditAppender = Objects.requireNonNull(auditAppender, "auditAppender 不能为空");
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider 不能为空");
    }

    /**
     * 列出当前范围内可见的本地示例工具。
     *
     * <p>始终先完成认证与 {@code tool:read} 权限校验；在非允许 profile 或非 JDBC 持久化模式下
     * 返回空列表，不暴露安装入口，也避免跨路径匹配触发 405。</p>
     *
     * @param authentication Spring Security 认证信息
     * @return 当前租户可见的本地示例摘要列表；功能未启用或非示例租户时返回空列表
     */
    @GetMapping
    public List<LocalToolExampleSummary> list(Authentication authentication) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "tool:read", "local-examples");
        // 先完成认证与权限校验再判断服务是否启用，防止未授权主体探测后端 profile 或持久化模式。
        MysqlLocalExampleService service = serviceProvider.getIfAvailable();
        return service == null ? List.of() : service.list(principal);
    }

    /**
     * 安装指定本地示例工具并返回摘要。
     *
     * <p>始终先完成认证与 {@code tool:grant} 权限校验；在非允许 profile 或非 JDBC 持久化模式下
     * 返回 {@code 404}，与非示例租户保持一致的不可见语义。</p>
     *
     * @param key 本地示例工具键
     * @param authentication Spring Security 认证信息
     * @return 安装后的本地示例工具摘要
     */
    @PostMapping("/{key}")
    public LocalToolExampleSummary install(@PathVariable("key") String key, Authentication authentication) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "tool:grant", key);
        MysqlLocalExampleService service = serviceProvider.getIfAvailable();
        if (service == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "内置 LOCAL 示例不可用");
        }
        return service.install(principal, key);
    }

    /**
     * 从 Spring Security 认证对象提取可信主体上下文。
     *
     * @param authentication Spring Security 认证信息
     */
    private PrincipalRef principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new PrincipalRef(session.tenantId(), session.principalId(), session.displayName(), Set.copyOf(session.permissions()));
    }

    /**
     * 校验主体权限，并在拒绝时记录审计事件。
     *
     * @param principal 当前认证主体
     * @param permission 待校验的权限编码。
     * @param resourceId 审计资源标识。
     */
    private void authorize(PrincipalRef principal, String permission, String resourceId) {
        AuthorizationDecision decision = permissionEvaluator.check(principal, permission);
        if (!decision.allowed()) {
            auditAppender.accessDenied(principal, "TOOL", resourceId, permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }
}
