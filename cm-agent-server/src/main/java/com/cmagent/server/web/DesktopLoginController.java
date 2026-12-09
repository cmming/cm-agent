package com.cmagent.server.web;

import com.cmagent.server.desktop.DesktopSingleUseLoginService;
import com.cmagent.server.config.LocalProjectProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;
import java.util.Set;

/**
 * 离线单机桌面版的一次性回环免密登录入口。
 *
 * <p>仅当同进程桌面启动器装配了 {@link DesktopSingleUseLoginService} 时才注册本控制器。
 * 安全边界：拒绝任何转发头、拒绝非回环客户端 IP、校验 Host 为回环地址（防 DNS Rebinding），
 * 票据严格消费一次并仅允许重定向到固定白名单控制台页面，响应头附加 {@code Cache-Control: no-store} 与
 * {@code Referrer-Policy: no-referrer} 防止票据滞留浏览器缓存或泄漏到外部来源。</p>
 */
@RestController
@RequestMapping("/api/auth")
@ConditionalOnBean(DesktopSingleUseLoginService.class)
public class DesktopLoginController {
    private static final Logger log = LoggerFactory.getLogger(DesktopLoginController.class);
    private static final String DEFAULT_CHAT_PATH = "/console/v2/chat.html";
    /** 仅允许重定向到固定内置控制台页面，杜绝任意开放重定向。 */
    private static final Set<String> ALLOWED_NEXT_PATHS = Set.of(
            "/console/v2/chat.html",
            "/console/v3/chat.html",
            "/console/v3/overview.html",
            "/console/v3/settings.html"
    );
    private static final List<String> FORWARDED_HEADERS = List.of(
            "Forwarded", "X-Forwarded-For", "X-Forwarded-Host", "X-Forwarded-Proto", "X-Real-IP"
    );

    private final DesktopSingleUseLoginService loginService;
    private final AuthController authController;

    /**
     * 创建桌面一次性登录控制器。
     *
     * @param loginService   一次性票据核验服务
     * @param authController 复用的管理员会话签发与审计边界
     */
    public DesktopLoginController(DesktopSingleUseLoginService loginService, AuthController authController) {
        this.loginService = loginService;
        this.authController = authController;
    }

    /**
     * 消费桌面启动器签发的一次性回环票据，写入 HttpOnly 控制台会话 Cookie 并跳转到白名单控制台页。
     *
     * @param ticket       一次性 256 位随机票据，不写入任何日志或审计详情
     * @param next         可选的目标控制台路径，仅接受内置白名单，缺省或非法值统一回退到默认聊天页
     * @param httpRequest  当前 HTTP 请求，用于核验回环来源与禁止代理转发头
     * @param httpResponse 当前 HTTP 响应，用于写入 HttpOnly 会话 Cookie
     * @return 302 重定向到白名单控制台页面
     */
    @GetMapping("/desktop-login")
    public ResponseEntity<Void> desktopLogin(@RequestParam(name = "ticket", required = false) String ticket,
                                             @RequestParam(name = "next", required = false) String next,
                                             HttpServletRequest httpRequest,
                                             HttpServletResponse httpResponse) {
        if (hasForwardedHeader(httpRequest)) {
            log.warn("桌面一次性登录被拒绝。reason=存在代理转发头");
            authController.auditDesktopLogin("FAILED", "拒绝带代理转发头的桌面登录请求");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "桌面登录仅允许本机直连访问");
        }
        if (!isLoopbackAddress(httpRequest.getRemoteAddr())) {
            log.warn("桌面一次性登录被拒绝。reason=非回环来源");
            authController.auditDesktopLogin("FAILED", "拒绝非回环地址的桌面登录请求");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "桌面登录仅允许本机回环地址访问");
        }
        if (!isLoopbackHostHeader(httpRequest.getHeader(HttpHeaders.HOST))) {
            log.warn("桌面一次性登录被拒绝。reason=Host 非回环主机");
            authController.auditDesktopLogin("FAILED", "拒绝非回环 Host 头的桌面登录请求");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "桌面登录 Host 头无效");
        }
        if (!loginService.consumeTicket(ticket)) {
            log.warn("桌面一次性登录被拒绝。reason=票据无效或已过期");
            authController.auditDesktopLogin("FAILED", "桌面一次性登录票据无效或已过期");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "桌面登录票据无效或已过期，请从桌面窗口重新打开");
        }

        authController.issueDesktopBootstrapCookie(httpRequest, httpResponse);
        URI targetLocation = resolveAllowedTarget(next);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(targetLocation)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header("Referrer-Policy", "no-referrer")
                .build();
    }

    private static URI resolveAllowedTarget(String next) {
        if (next != null && ALLOWED_NEXT_PATHS.contains(next.trim())) {
            return URI.create(next.trim());
        }
        return URI.create(DEFAULT_CHAT_PATH);
    }

    private static boolean hasForwardedHeader(HttpServletRequest request) {
        for (String header : FORWARDED_HEADERS) {
            if (request.getHeader(header) != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLoopbackAddress(String remoteAddr) {
        return "127.0.0.1".equals(remoteAddr)
                || "::1".equals(remoteAddr)
                || "0:0:0:0:0:0:0:1".equals(remoteAddr);
    }

    private static boolean isLoopbackHostHeader(String hostHeader) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return true;
        }
        try {
            URI parsed = URI.create("http://" + hostHeader.trim());
            return parsed.getHost() != null
                    && parsed.getRawUserInfo() == null
                    && (parsed.getRawPath() == null || parsed.getRawPath().isEmpty())
                    && LocalProjectProperties.loopbackHost(parsed.getHost());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
