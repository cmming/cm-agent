package com.cmagent.server;

import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.embedded.tomcat.ConnectorStartFailedException;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import com.cmagent.server.WindowsPilotLauncher.LaunchMode;
import com.cmagent.server.WindowsPilotLauncher.PortPreference;
import com.cmagent.server.desktop.DesktopBootstrapState.DesktopSecrets;
import com.cmagent.server.desktop.DesktopSingleUseLoginService;
import com.cmagent.server.desktop.EmbeddedPostgresManager.JdbcConnectionInfo;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WindowsPilotLauncherTest {
    @TempDir
    Path pilotHome;

    @Test
    void 启动参数固定回环与审批且只引用外部配置路径() {
        var config = pilotHome.resolve("试装 目录").resolve("pilot.properties");
        var state = pilotHome.resolve("state");
        var origin = URI.create("http://127.0.0.1:18532");

        assertThat(WindowsPilotLauncher.launchOptions(config, state, origin))
                .contains("--spring.config.location=" + config.toUri().toASCIIString(),
                        "--spring.profiles.active=local",
                        "--server.address=127.0.0.1",
                        "--server.port=18532",
                        "--management.server.port=18532",
                        "--server.forward-headers-strategy=none",
                        "--cm-agent.persistence.mode=jdbc",
                        "--cm-agent.security.allow-dev-jwt-fallback=false",
                        "--cm-agent.agentscope.permission-enabled=true",
                        "--cm-agent.local-projects.allow-non-loopback=false",
                        "--cm-agent.local-projects.allowed-origins[0]=" + origin,
                        "--cm-agent.local-projects.state-directory=" + state,
                        "--cm-agent.local-projects.commands.fixed-arguments-only=true")
                .noneMatch(option -> option.startsWith("--management.server.address=")
                        || option.contains("secret=") || option.contains("password=") || option.contains("jdbc.url="));
    }

    @Test
    void 启动错误日志的诊断编号与窗口一致() throws Exception {
        var errorId = WindowsPilotLauncher.recordFailure(pilotHome, "PILOT_JDBC_UNAVAILABLE");

        assertThat(Files.readString(pilotHome.resolve("launcher.log")))
                .contains("operation=PILOT_LAUNCH errorCode=PILOT_JDBC_UNAVAILABLE errorId=" + errorId)
                .doesNotContain("jdbc:", "password=", "secret=", "SQLException", pilotHome.toString());
    }

    @Test
    void 默认端口优先并追加去重后的系统分配端口() {
        var next = new AtomicInteger();
        int[] allocated = {18180, -1, 50001};

        var candidates = WindowsPilotLauncher.candidatePorts(new PortPreference(18180, false),
                () -> allocated[next.getAndIncrement()]);

        // 与首选重复的端口和分配失败的 -1 都应被跳过，首选端口始终排在第一位。
        assertThat(candidates).containsExactly(18180, 50001);
    }

    @Test
    void 显式指定端口时不回退到其他端口() {
        var candidates = WindowsPilotLauncher.candidatePorts(new PortPreference(18532, true), () -> {
            throw new AssertionError("显式端口不应申请临时端口");
        });

        assertThat(candidates).containsExactly(18532);
    }

    @Test
    void 已被占用的回环端口探测为不可用() throws Exception {
        try (var occupied = new ServerSocket()) {
            occupied.bind(new InetSocketAddress("127.0.0.1", 0));
            int port = occupied.getLocalPort();

            assertThat(WindowsPilotLauncher.isLoopbackPortAvailable(port)).isFalse();
        }
    }

    @Test
    void 识别异常链中的端口冲突且不误判其他启动失败() {
        assertThat(WindowsPilotLauncher.isPortConflict(
                new IllegalStateException("上下文启动失败", new ConnectorStartFailedException(18180)))).isTrue();
        assertThat(WindowsPilotLauncher.isPortConflict(new PortInUseException(18180))).isTrue();
        assertThat(WindowsPilotLauncher.isPortConflict(
                new RuntimeException(new BindException("Address already in use")))).isTrue();
        assertThat(WindowsPilotLauncher.isPortConflict(
                new IllegalStateException("数据源不可用"))).isFalse();
    }

    @Test
    void 端口不可用的启动错误日志包含稳定错误码与诊断编号() throws Exception {
        var errorId = WindowsPilotLauncher.recordFailure(pilotHome, "PILOT_PORT_UNAVAILABLE");

        assertThat(Files.readString(pilotHome.resolve("launcher.log")))
                .contains("operation=PILOT_LAUNCH errorCode=PILOT_PORT_UNAVAILABLE errorId=" + errorId);
    }

    @Test
    void 离线单机启动参数屏蔽类路径配置且不含任何秘密或数据库地址() {
        var override = pilotHome.resolve("desktop-override.properties");
        var state = pilotHome.resolve("state");
        var origin = URI.create("http://127.0.0.1:18180");

        assertThat(WindowsPilotLauncher.standaloneLaunchOptions(override, state, origin))
                .contains("--spring.config.location=optional:" + override.toUri().toASCIIString(),
                        "--spring.profiles.active=local",
                        "--server.address=127.0.0.1",
                        "--server.port=18180",
                        "--cm-agent.persistence.mode=jdbc",
                        "--cm-agent.agentscope.execution-mode=react",
                        "--cm-agent.local-projects.allowed-origins[0]=" + origin)
                .noneMatch(option -> option.contains("secret=") || option.contains("password=")
                        || option.contains("encryption-key=") || option.contains("jdbc.url="));
    }

    @Test
    void 离线单机秘密通过内存属性源注入且优先级高于外部覆盖文件低于命令行固定项() {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
                Map.of("server.address", "127.0.0.1")));
        environment.getPropertySources().addLast(new MapPropertySource("optionalOverride",
                Map.of("cm-agent.persistence.jdbc.url", "jdbc:mysql://attacker:3306/bad",
                        "cm-agent.security.jwt-secret", "tampered")));

        var secrets = new DesktopSecrets(
                "desktop-112233aabbcc", "admin", "db-secret", "jwt-secret-value-at-least-32-bytes",
                "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=", "admin-secret");
        var jdbc = new JdbcConnectionInfo("jdbc:postgresql://127.0.0.1:19432/cm_agent", "cmagent", "db-secret", 19432);

        WindowsPilotLauncher.injectStandaloneSecrets(environment, secrets, jdbc);

        assertThat(environment.getProperty("cm-agent.persistence.jdbc.url"))
                .isEqualTo("jdbc:postgresql://127.0.0.1:19432/cm_agent");
        assertThat(environment.getProperty("cm-agent.persistence.jdbc.password")).isEqualTo("db-secret");
        assertThat(environment.getProperty("cm-agent.security.jwt-secret")).isEqualTo(secrets.jwtSecret());
        assertThat(environment.getProperty("cm-agent.model-credentials.encryption-key"))
                .isEqualTo(secrets.modelEncryptionKey());
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-enabled")).isEqualTo("true");
        assertThat(environment.getProperty("cm-agent.security.bootstrap-admin-password")).isEqualTo("admin-secret");
        assertThat(environment.getProperty("cm-agent.local-projects.node-id")).isEqualTo("desktop-112233aabbcc");
        assertThat(environment.getProperty(DesktopSingleUseLoginService.ENABLED_PROPERTY)).isEqualTo("true");
    }

    @Test
    void 内置PG时默认选择离线单机模式并使用独立数据目录隔离旧试装配置() throws Exception {
        assertThat(WindowsPilotLauncher.resolveLaunchMode(null, true)).isEqualTo(LaunchMode.STANDALONE);
        assertThat(WindowsPilotLauncher.resolveLaunchMode(null, false)).isEqualTo(LaunchMode.EXTERNAL);
        assertThat(WindowsPilotLauncher.resolveLaunchMode("external", true)).isEqualTo(LaunchMode.EXTERNAL);
        assertThat(WindowsPilotLauncher.resolveLaunchMode("standalone", false)).isEqualTo(LaunchMode.STANDALONE);

        String localAppData = pilotHome.toString();
        assertThat(WindowsPilotLauncher.resolveHome(null, localAppData, LaunchMode.STANDALONE))
                .isEqualTo(pilotHome.resolve(WindowsPilotLauncher.STANDALONE_DATA_DIR_NAME));
        assertThat(WindowsPilotLauncher.resolveHome(null, localAppData, LaunchMode.EXTERNAL))
                .isEqualTo(pilotHome.resolve(WindowsPilotLauncher.EXTERNAL_DATA_DIR_NAME));
        assertThat(WindowsPilotLauncher.isShellMode(new String[]{WindowsPilotLauncher.SHELL_MODE_ARG}, null)).isTrue();
        assertThat(WindowsPilotLauncher.isShellMode(new String[0], "true")).isTrue();
        assertThat(WindowsPilotLauncher.isShellMode(new String[0], null)).isFalse();
    }
}
