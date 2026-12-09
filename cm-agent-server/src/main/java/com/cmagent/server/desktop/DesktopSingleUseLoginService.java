package com.cmagent.server.desktop;

import com.cmagent.server.security.BootstrapAdminProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 离线单机桌面版的一次性回环免密登录票据服务。
 *
 * <p>仅当桌面启动器通过内存属性显式开启 {@code cm-agent.desktop.single-use-login-enabled=true}
 * 时才会装配本 Bean；严禁在 {@code production/prod/supabase} profile 下启用。
 * 内存仅保存票据的 SHA-256 摘要与过期时间，消费采用原子移除，确保每张票据严格生效一次且
 * 不在内存中滞留明文凭据。</p>
 */
@Service
@ConditionalOnProperty(prefix = "cm-agent.desktop", name = "single-use-login-enabled", havingValue = "true")
public class DesktopSingleUseLoginService {
    /** 供安全链和桌面启动器共享的内部条件开关属性名，不写入仓库默认配置文件。 */
    public static final String ENABLED_PROPERTY = "cm-agent.desktop.single-use-login-enabled";
    static final Duration TICKET_TTL = Duration.ofSeconds(60);
    private static final int MAX_PENDING_TICKETS = 16;
    private static final Set<String> STRICT_PROFILES = Set.of("production", "prod", "supabase");
    private static final Set<String> ALLOWED_PROFILES = Set.of("local", "test");

    private final SecureRandom secureRandom = new SecureRandom();
    private final Clock clock;
    private final Map<String, Instant> pendingDigests = new ConcurrentHashMap<>();

    /**
     * 创建受 profile 与 bootstrap admin 门禁保护的一次性登录票据服务。
     *
     * @param environment              Spring 环境，用于核验当前仅处于非生产本地或测试 profile
     * @param bootstrapAdminProperties bootstrap admin 配置，必须已启用才允许桌面免密登录
     * @throws IllegalStateException 处于生产 profile、未激活 local/test 或未启用 bootstrap admin 时抛出
     */
    @Autowired
    public DesktopSingleUseLoginService(Environment environment, BootstrapAdminProperties bootstrapAdminProperties) {
        this(environment, bootstrapAdminProperties, Clock.systemUTC());
    }

    DesktopSingleUseLoginService(Environment environment,
                                 BootstrapAdminProperties bootstrapAdminProperties,
                                 Clock clock) {
        Objects.requireNonNull(environment, "Spring Environment 不能为空");
        Objects.requireNonNull(bootstrapAdminProperties, "bootstrap admin 配置不能为空");
        this.clock = Objects.requireNonNull(clock, "Clock 不能为空");
        validateAllowedEnvironment(environment, bootstrapAdminProperties);
    }

    /**
     * 签发一张 256 位随机一次性登录票据，有效期 60 秒。
     *
     * <p>该方法仅供同进程内的桌面启动器直接调用，绝不通过任何 HTTP 接口暴露签发能力。</p>
     *
     * @return URL 安全的 Base64URL 一次性票据，调用方不得写入日志
     */
    public String issueTicket() {
        Instant now = clock.instant();
        pruneExpired(now);
        evictIfOverCapacity();

        byte[] raw = new byte[32];
        secureRandom.nextBytes(raw);
        String ticket;
        try {
            ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } finally {
            Arrays.fill(raw, (byte) 0);
        }
        pendingDigests.put(digestOf(ticket), now.plus(TICKET_TTL));
        return ticket;
    }

    /**
     * 校验并原子消费一张一次性票据。
     *
     * @param ticket 客户端在查询参数中提交的票据
     * @return 票据存在且尚未过期时返回 {@code true}；空白、未知、已消费或已过期均返回 {@code false}
     */
    public boolean consumeTicket(String ticket) {
        if (ticket == null || ticket.isBlank() || ticket.length() > 128) {
            return false;
        }
        Instant now = clock.instant();
        Instant expiresAt = pendingDigests.remove(digestOf(ticket));
        return expiresAt != null && !now.isAfter(expiresAt);
    }

    private void pruneExpired(Instant now) {
        pendingDigests.entrySet().removeIf(entry -> now.isAfter(entry.getValue()));
    }

    private void evictIfOverCapacity() {
        while (pendingDigests.size() >= MAX_PENDING_TICKETS) {
            pendingDigests.entrySet().stream()
                    .min(Comparator.comparing(Map.Entry::getValue))
                    .map(Map.Entry::getKey)
                    .ifPresent(pendingDigests::remove);
        }
    }

    private static void validateAllowedEnvironment(Environment environment,
                                                   BootstrapAdminProperties bootstrapAdminProperties) {
        String[] activeProfiles = environment.getActiveProfiles();
        boolean hasStrict = Arrays.stream(activeProfiles)
                .anyMatch(profile -> STRICT_PROFILES.contains(profile.toLowerCase(java.util.Locale.ROOT)));
        boolean hasAllowed = Arrays.stream(activeProfiles)
                .anyMatch(profile -> ALLOWED_PROFILES.contains(profile.toLowerCase(java.util.Locale.ROOT)));
        if (hasStrict || !hasAllowed) {
            throw new IllegalStateException("桌面一次性免密登录仅允许在 local/test 非生产 profile 启用");
        }
        if (!bootstrapAdminProperties.isBootstrapAdminEnabled()) {
            throw new IllegalStateException("启用桌面一次性免密登录时必须同时启用 bootstrap admin");
        }
    }

    private static String digestOf(String ticket) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(ticket.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("当前 JVM 缺少 SHA-256 算法", impossible);
        }
    }
}
