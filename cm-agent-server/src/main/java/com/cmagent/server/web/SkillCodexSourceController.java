package com.cmagent.server.web;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.service.CodexSkillSourceService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;

/**
 * 本机 Codex 技能源的受控列表与候选导入接口。
 *
 * <p>列表会暴露宿主机本机 Codex 技能清单，因此与导入接口统一要求 {@code skill:write} 权限，
 * 不按 {@code skill:read} 放行；租户标识与操作者身份仅取自 JWT 会话主体，拒绝访问统一记录审计。</p>
 */
@RestController
@RequestMapping("/api/skills/codex-source")
public class SkillCodexSourceController {

    private final CodexSkillSourceService service;
    private final PermissionEvaluator permissions;
    private final AuditAppender audit;

    /** 创建本机 Codex 技能源控制器并保存服务、权限与审计依赖。 */
    public SkillCodexSourceController(
            CodexSkillSourceService service,
            PermissionEvaluator permissions,
            AuditAppender audit
    ) {
        this.service = service;
        this.permissions = permissions;
        this.audit = audit;
    }

    /** 列出本机 Codex 技能目录中可识别的技能及其兼容性预检结果。 */
    @GetMapping("/skills")
    public SkillResponses.CodexSkillList list(Authentication authentication) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "skill:write", "codex-source:list");
        return service.list(principal);
    }

    /** 将勾选的本机 Codex 技能逐条导入为当前租户的默认停用候选技能。 */
    @PostMapping("/imports")
    public SkillResponses.CodexImportBatchResult importSkills(
            @Valid @RequestBody SkillRequests.CodexImportRequest request,
            Authentication authentication
    ) {
        PrincipalRef principal = principal(authentication);
        authorize(principal, "skill:write", "codex-source:import");
        return service.importSkills(principal, request.items());
    }

    private PrincipalRef principal(Authentication authentication) {
        // 租户与权限只信任 JWT 过滤器建立的会话主体，绝不信任请求体或查询参数。
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof JwtService.JwtSession session)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "未登录或令牌无效");
        }
        return new PrincipalRef(session.tenantId(), session.principalId(), session.displayName(),
                Set.copyOf(session.permissions()));
    }

    private void authorize(PrincipalRef principal, String permission, String resourceId) {
        AuthorizationDecision decision = permissions.check(principal, permission);
        if (!decision.allowed()) {
            audit.accessDenied(principal, "SKILL_CODEX_SOURCE", resourceId, permission, decision.reason());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, decision.reason());
        }
    }
}
