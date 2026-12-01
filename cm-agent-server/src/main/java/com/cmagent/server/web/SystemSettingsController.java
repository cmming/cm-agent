package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.service.PlatformSettingsModels.PlatformSettingsView;
import com.cmagent.server.service.PlatformSettingsModels.UpdateCommand;
import com.cmagent.server.service.PlatformSettingsService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 平台级系统配置与脱敏运行诊断 REST 控制器。
 *
 * <p>本入口面向拥有独立平台配置权限（{@code settings:read} / {@code settings:write}）的运维主体；
 * 认证主体完全来自已校验的 JWT 上下文，不信任任何客户端提交的租户、角色或路径字段。
 * 所有权限拒绝均经 {@link AuditAppender} 写入严格审计，且响应一律禁止浏览器缓存。</p>
 */
@RestController
@RequestMapping("/api/system-settings")
public class SystemSettingsController {

    private static final String RESOURCE_TYPE = "PLATFORM_SETTINGS";
    private static final String RESOURCE_ID = "global";

    private final PlatformSettingsService settingsService;
    private final PermissionEvaluator permissionEvaluator;
    private final AuditAppender auditAppender;

    public SystemSettingsController(
            PlatformSettingsService settingsService,
            PermissionEvaluator permissionEvaluator,
            AuditAppender auditAppender
    ) {
        this.settingsService = Objects.requireNonNull(settingsService, "settingsService 不能为空");
        this.permissionEvaluator = Objects.requireNonNull(permissionEvaluator, "permissionEvaluator 不能为空");
        this.auditAppender = Objects.requireNonNull(auditAppender, "auditAppender 不能为空");
    }

    /**
     * 读取当前平台系统配置快照、热覆盖状态、执行模式排空聚合计数及脱敏安全诊断。
     *
     * @param request 当前 HTTP 请求，用于绑定统一错误关联上下文
     * @return 禁止缓存的系统配置完整视图
     */
    @GetMapping
    public ResponseEntity<PlatformSettingsView> getSystemSettings(HttpServletRequest request) {
        PrincipalRef principal = currentPrincipal();
        bindDiagnosticContext(request, principal, "SYSTEM_SETTINGS_READ");
        requirePermission(principal, PlatformSettingsService.READ_PERMISSION);
        boolean writable = permissionEvaluator.check(principal, PlatformSettingsService.WRITE_PERMISSION).allowed();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(settingsService.getView(writable));
    }

    /**
     * 批量提交白名单热生效配置更新或恢复部署默认值。
     *
     * @param requestBody 包含条件乐观锁版本、必填审计变更原因及变更明细的请求体
     * @param request 当前 HTTP 请求，用于绑定统一错误关联上下文
     * @return 更新生效后的最新系统配置视图
     */
    @PutMapping
    public ResponseEntity<PlatformSettingsView> updateSystemSettings(
            @Valid @RequestBody UpdateSystemSettingsRequest requestBody,
            HttpServletRequest request
    ) {
        PrincipalRef principal = currentPrincipal();
        bindDiagnosticContext(request, principal, "SYSTEM_SETTINGS_UPDATE");
        requirePermission(principal, PlatformSettingsService.WRITE_PERMISSION);
        PlatformSettingsView updated = settingsService.updateSettings(
                principal,
                new UpdateCommand(
                        requestBody.expectedVersion(),
                        requestBody.reason(),
                        requestBody.updates() == null ? Map.of() : requestBody.updates(),
                        requestBody.resetKeys() == null ? Set.of() : requestBody.resetKeys()
                )
        );
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(updated);
    }

    private void requirePermission(PrincipalRef principal, String permission) {
        AuthorizationDecision decision = permissionEvaluator.check(principal, permission);
        if (!decision.allowed()) {
            auditAppender.accessDenied(principal, RESOURCE_TYPE, RESOURCE_ID, permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "没有权限执行该操作");
        }
    }

    private void bindDiagnosticContext(HttpServletRequest request, PrincipalRef principal, String operation) {
        String errorId = RequestCorrelationFilter.errorIdOf(request);
        request.setAttribute(
                ErrorDiagnosticLogger.DiagnosticContext.class.getName(),
                new ErrorDiagnosticLogger.DiagnosticContext(
                        errorId, operation, "-",
                        principal.tenantId().toString(), principal.principalId(),
                        "-", "-", RESOURCE_ID, "-", "SYSTEM_SETTINGS"
                )
        );
    }

    private PrincipalRef currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new PrincipalRef(
                session.tenantId(), session.principalId(), session.displayName(), Set.copyOf(session.permissions()));
    }

    /**
     * 平台系统配置批量更新请求体。
     *
     * @param expectedVersion 调用方持有的条件乐观锁版本号，必须为非负整数
     * @param reason 必填的中文变更原因说明，长度 1–160 字符，将写入严格审计记录
     * @param updates 待设置的新值映射，键必须属于白名单热生效配置项
     * @param resetKeys 待清除在线覆盖并恢复部署基线默认值的配置键集合
     */
    public record UpdateSystemSettingsRequest(
            @NotNull(message = "expectedVersion 不能为空")
            @Min(value = 0, message = "expectedVersion 不能为负数")
            Long expectedVersion,
            @NotBlank(message = "变更原因不能为空")
            @Size(max = 160, message = "变更原因长度不能超过 160 字符")
            String reason,
            Map<String, Object> updates,
            Set<String> resetKeys
    ) {
    }
}
