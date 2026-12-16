package com.cmagent.server.security;

import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.runtime.FakeAgentRuntime;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

@Component
/** 启动时校验 profile 与安全配置组合，阻止生产环境误启用开发能力。 */
public class ProfileSafetyValidator implements InitializingBean {
    private static final Set<String> STRICT_PROFILES = Set.of("production", "prod", "supabase");
    private static final Set<String> NON_PRODUCTION_PROFILES = Set.of("local", "test", "postgres", "mysql");

    private final Environment environment;
    private final String persistenceMode;
    private final boolean bootstrapAdminEnabled;
    private final boolean devJwtFallbackEnabled;
    private final boolean fakeRuntimeEnabled;
    private final boolean agentScopeRuntimeEnabled;
    private final boolean agentScopeStudioEnabled;
    private final boolean httpAllowed;
    private final boolean skillCodexImportEnabled;
    private final ObjectProvider<AgentRuntime> agentRuntimeProvider;
    /**
     * 创建 {@code ProfileSafetyValidator} 实例并保存其运行所需依赖。
     *
     * @param environment Spring 环境及当前激活 profile。
     * @param persistenceMode 当前启用的持久化模式
     * @param bootstrapAdminEnabled 是否启用启动期管理员初始化
     * @param devJwtFallbackEnabled 是否启用仅限开发环境的 JWT 密钥回退
     * @param fakeRuntimeEnabled 是否启用模拟 Agent 运行时
     * @param agentScopeRuntimeEnabled AgentScope 真实运行时是否启用
     * @param agentScopeStudioEnabled AgentScope Studio 调试集成是否启用
     * @param httpAllowed 当前配置是否允许调用外部 HTTP 工具
     * @param skillCodexImportEnabled 是否启用从宿主机本机 Codex 目录读取技能
     * @param agentRuntimeProvider 为当前流程提供外部数据的组件。
     */
    public ProfileSafetyValidator(
            Environment environment,
            @Value("${cm-agent.persistence.mode:memory}") String persistenceMode,
            @Value("${cm-agent.security.bootstrap-admin-enabled:false}") boolean bootstrapAdminEnabled,
            @Value("${cm-agent.security.allow-dev-jwt-fallback:false}") boolean devJwtFallbackEnabled,
            @Value("${cm-agent.fake-runtime-enabled:false}") boolean fakeRuntimeEnabled,
            @Value("${cm-agent.agentscope.enabled:false}") boolean agentScopeRuntimeEnabled,
            @Value("${cm-agent.agentscope.studio.enabled:false}") boolean agentScopeStudioEnabled,
            @Value("${cm-agent.http-tools.allow-http:false}") boolean httpAllowed,
            @Value("${cm-agent.skills.codex-import.enabled:false}") boolean skillCodexImportEnabled,
            ObjectProvider<AgentRuntime> agentRuntimeProvider
    ) {
        this.environment = environment;
        this.persistenceMode = persistenceMode;
        this.bootstrapAdminEnabled = bootstrapAdminEnabled;
        this.devJwtFallbackEnabled = devJwtFallbackEnabled;
        this.fakeRuntimeEnabled = fakeRuntimeEnabled;
        this.agentScopeRuntimeEnabled = agentScopeRuntimeEnabled;
        this.agentScopeStudioEnabled = agentScopeStudioEnabled;
        this.httpAllowed = httpAllowed;
        this.skillCodexImportEnabled = skillCodexImportEnabled;
        this.agentRuntimeProvider = agentRuntimeProvider;
    }

    @Override
    /**
     * 在应用启动后校验 profile、持久化和安全配置组合。
     */
    public void afterPropertiesSet() {
        Set<String> activeProfiles = Arrays.stream(environment.getActiveProfiles())
                .map(profile -> profile.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (activeProfiles.isEmpty()) {
            throw new IllegalStateException("必须显式配置 spring.profiles.active 或 CM_AGENT_PROFILE");
        }
        boolean strictProfileActive = activeProfiles.stream().anyMatch(STRICT_PROFILES::contains);
        if (!strictProfileActive) {
            if (fakeRuntimeEnabled && agentScopeRuntimeEnabled) {
                throw new IllegalStateException("AgentScope 真实运行时与 fake runtime 不能同时启用");
            }
            return;
        }
        if (activeProfiles.stream().anyMatch(NON_PRODUCTION_PROFILES::contains)) {
            throw new IllegalStateException("production/prod/supabase profile 禁止与 local/test/postgres/mysql profile 同时启用");
        }
        if (httpAllowed) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用 HTTP 明文协议");
        }
        if (!"jdbc".equalsIgnoreCase(persistenceMode)) {
            throw new IllegalStateException("production/prod/supabase profile 必须使用 jdbc 持久化模式");
        }
        if (bootstrapAdminEnabled) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用 bootstrap admin");
        }
        if (devJwtFallbackEnabled) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用开发 JWT 回退");
        }
        if (fakeRuntimeEnabled) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用 fake runtime");
        }
        if (agentScopeStudioEnabled) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用 AgentScope Studio 调试集成");
        }
        if (skillCodexImportEnabled) {
            throw new IllegalStateException("production/prod/supabase profile 禁止启用从本机 Codex 目录读取技能");
        }
        AgentRuntime agentRuntime = agentRuntimeProvider.getIfAvailable();
        if (agentRuntime == null || agentRuntime instanceof FakeAgentRuntime) {
            throw new IllegalStateException("production/prod/supabase profile 必须提供真实 AgentRuntime");
        }
    }
}
