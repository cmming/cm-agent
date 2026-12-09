package com.cmagent.server.security;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.ApiErrorResponse;
import com.cmagent.server.desktop.DesktopSingleUseLoginService;
import com.cmagent.server.web.RequestCorrelationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import jakarta.servlet.DispatcherType;

import java.io.IOException;
import java.time.Instant;

@Configuration
/** 配置无状态安全链、公开端点和受保护 API 的默认访问策略。 */
public class SecurityConfig {
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final Environment environment;
    private final boolean publicApiDocsEnabled;
    private final ObjectMapper objectMapper;
    /**
     * 创建 {@code SecurityConfig} 实例并保存其运行所需依赖。
     *
     * @param jwtAuthenticationFilter 解析并校验 Bearer JWT 的认证过滤器
     * @param environment Spring 环境及当前激活 profile。
     * @param publicApiDocsEnabled 是否公开访问 OpenAPI 文档端点
     * @param objectMapper JSON 映射器，用于序列化或解析 JSON。
     */
    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                          Environment environment,
                          @Value("${cm-agent.security.public-api-docs-enabled:true}") boolean publicApiDocsEnabled,
                          ObjectMapper objectMapper) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.environment = environment;
        this.publicApiDocsEnabled = publicApiDocsEnabled;
        this.objectMapper = objectMapper;
    }

    /**
     * 创建无状态用户详情服务。
     *
     * @return 不承载业务用户数据的空用户详情服务
     */
    @Bean
    UserDetailsService userDetailsService() {
        return new InMemoryUserDetailsManager();
    }

    /**
     * 创建 Spring Security 过滤链，配置 JWT、公开端点和统一错误响应。
     *
     * @param http Spring Security HTTP 配置器
     * @return 无状态安全过滤链
     * @throws Exception 安全过滤链构建失败时抛出
     */
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint(authenticationEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler()))
                .authorizeHttpRequests(authorize -> {
                    // ASYNC 分派只会发生在同一请求已完成初始认证和授权之后；放行它可让 SSE 正常收尾，
                    // 不会使任何新的 /api 请求绕过 JWT 认证。
                    authorize.dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll();
                    authorize.requestMatchers(
                            "/",
                            "/console",
                            "/console/**",
                            "/assets/**",
                            "/api/auth/login",
                            "/api/auth/logout",
                            "/api/local-client/bootstrap/**",
                            "/actuator/health"
                    ).permitAll();
                    if (isDesktopSingleUseLoginAllowed()) {
                        authorize.requestMatchers("/api/auth/desktop-login").permitAll();
                    }
                    if (isPublicApiDocsAllowed()) {
                        authorize.requestMatchers("/swagger-ui/**", "/v3/api-docs/**").permitAll();
                    }
                    authorize.requestMatchers("/api/auth/me").authenticated();
                    authorize.anyRequest().authenticated();
                });
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * 构建未认证请求的统一 JSON 错误响应处理器。
     */
    private AuthenticationEntryPoint authenticationEntryPoint() {
        return (request, response, exception) -> writeError(
                request,
                response,
                HttpStatus.UNAUTHORIZED,
                ApiErrorCode.UNAUTHORIZED,
                "未登录或令牌无效"
        );
    }

    /**
     * 构建权限拒绝请求的统一 JSON 错误响应处理器。
     */
    private AccessDeniedHandler accessDeniedHandler() {
        return (request, response, exception) -> writeError(
                request,
                response,
                HttpStatus.FORBIDDEN,
                ApiErrorCode.FORBIDDEN,
                "没有权限执行该操作"
        );
    }

    /**
     * 写出规范化结果。
     *
     * @param response 当前 HTTP 响应。
     * @param status 当前处理状态，用于驱动状态分支或记录结果。
     * @param code 稳定的业务错误码。
     * @param message 处理结果或审计消息。
     */
    private void writeError(HttpServletRequest request,
                            HttpServletResponse response,
                            HttpStatus status,
                            ApiErrorCode code,
                            String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        String errorId = RequestCorrelationFilter.errorIdOf(request);
        response.setHeader(RequestCorrelationFilter.ERROR_ID_HEADER, errorId);
        objectMapper.writeValue(response.getOutputStream(), new ApiErrorResponse(code, message, Instant.now(), errorId));
    }

    /**
     * 判断方法名所描述的业务条件是否成立。
     */
    private boolean isPublicApiDocsAllowed() {
        if (!publicApiDocsEnabled) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("production".equalsIgnoreCase(profile)
                    || "prod".equalsIgnoreCase(profile)
                    || "supabase".equalsIgnoreCase(profile)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 仅在桌面启动器显式开启单机免密开关且处于非生产 local/test profile 时放行一次性登录端点。
     */
    private boolean isDesktopSingleUseLoginAllowed() {
        Boolean enabled = environment.getProperty(
                DesktopSingleUseLoginService.ENABLED_PROPERTY, Boolean.class, Boolean.FALSE);
        if (!Boolean.TRUE.equals(enabled)) {
            return false;
        }
        boolean hasAllowed = false;
        for (String profile : environment.getActiveProfiles()) {
            if ("production".equalsIgnoreCase(profile)
                    || "prod".equalsIgnoreCase(profile)
                    || "supabase".equalsIgnoreCase(profile)) {
                return false;
            }
            if ("local".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile)) {
                hasAllowed = true;
            }
        }
        return hasAllowed;
    }
}
