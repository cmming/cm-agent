package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.runtime.ProjectChatConfigurationService;
import com.cmagent.server.security.JwtService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 项目聊天模型选择入口；复用项目控制器对请求来源和项目所有者的校验。 */
@RestController
@RequestMapping("/api/{kind:projects|client-projects}/{projectId}/chat/configuration")
public final class ProjectChatConfigurationController {
    private final LocalProjectController local;
    private final ClientProjectController client;
    private final ProjectChatConfigurationService configurations;
    private final PermissionEvaluator permissions;
    private final AuditAppender audit;

    public ProjectChatConfigurationController(LocalProjectController local, ClientProjectController client,
            ProjectChatConfigurationService configurations, PermissionEvaluator permissions, AuditAppender audit) {
        this.local = local;
        this.client = client;
        this.configurations = configurations;
        this.permissions = permissions;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<View> get(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        verifyProject(kind, projectId, authentication, request);
        authorize(principal, "model:read", projectId);
        var configuration = configurations.get(principal, projectKind(kind), projectId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(configuration == null
                ? new View(null, 0) : new View(configuration.modelConfigId(), configuration.version()));
    }

    @PutMapping
    public ResponseEntity<View> put(@PathVariable("kind") String kind, @PathVariable("projectId") UUID projectId,
            @Valid @RequestBody Update body, Authentication authentication, HttpServletRequest request) {
        PrincipalRef principal = principal(authentication);
        verifyProject(kind, projectId, authentication, request);
        authorize(principal, "project:manage", projectId);
        authorize(principal, "model:read", projectId);
        var configuration = configurations.put(principal, projectKind(kind), projectId,
                body.modelConfigId(), body.expectedVersion());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new View(configuration.modelConfigId(), configuration.version()));
    }

    private void verifyProject(String kind, UUID projectId, Authentication authentication, HttpServletRequest request) {
        // 两类控制器分别校验请求来源、可信租户和精确 owner；路径参数只用于定位。
        if ("projects".equals(kind)) local.get(authentication, request, projectId);
        else client.project(authentication, request, projectId);
    }

    private void authorize(PrincipalRef principal, String permission, UUID projectId) {
        var decision = permissions.check(principal, permission);
        if (!decision.allowed()) {
            audit.accessDenied(principal, "PROJECT", projectId.toString(), permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }

    private static PrincipalRef principal(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        }
        return new PrincipalRef(session.tenantId(), session.principalId(), session.displayName(), Set.copyOf(session.permissions()));
    }

    private static ProjectChatConfiguration.ProjectKind projectKind(String kind) {
        return "projects".equals(kind) ? ProjectChatConfiguration.ProjectKind.LOCAL : ProjectChatConfiguration.ProjectKind.CLIENT;
    }

    /** @param modelConfigId 已选模型标识；未配置时为空 @param version 当前版本，零表示未配置 */
    public record View(UUID modelConfigId, long version) { }
    /** @param modelConfigId 当前租户模型标识 @param expectedVersion 读取到的版本；首次创建为零 */
    public record Update(@NotNull UUID modelConfigId, @Min(0) long expectedVersion) { }
}
