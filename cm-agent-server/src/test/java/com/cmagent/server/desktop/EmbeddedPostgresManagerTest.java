package com.cmagent.server.desktop;

import com.cmagent.server.desktop.DesktopBootstrapState.DesktopBootstrapException;
import com.cmagent.server.desktop.EmbeddedPostgresManager.CommandResult;
import com.cmagent.server.desktop.EmbeddedPostgresManager.JdbcConnectionInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmbeddedPostgresManagerTest {
    @TempDir
    Path tempDir;

    @Test
    void 按环境变量和打包目录优先级定位内嵌PostgreSQL目录() throws Exception {
        Path envPg = createFakePostgresBinaries(tempDir.resolve("env-pg"), true);
        Path appImageRoot = tempDir.resolve("app-image");
        Path appExe = appImageRoot.resolve("CM Agent Pilot.exe");
        Files.createDirectories(appImageRoot);
        Files.writeString(appExe, "stub");
        Path bundledPg = createFakePostgresBinaries(appImageRoot.resolve("app").resolve("postgres"), true);

        assertThat(EmbeddedPostgresManager.locatePostgresHome(
                envPg.toString(), appExe.toString(), tempDir, true)).isEqualTo(envPg.toRealPath());
        assertThat(EmbeddedPostgresManager.locatePostgresHome(
                null, appExe.toString(), tempDir, true)).isEqualTo(bundledPg.toRealPath());

        // 显式指定无效环境变量时应直接失败，不静默回退到打包目录。
        Path missingEnv = tempDir.resolve("not-exist");
        assertThatThrownBy(() -> EmbeddedPostgresManager.locatePostgresHome(
                missingEnv.toString(), appExe.toString(), tempDir, true))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_POSTGRES_MISSING"));
    }

    @Test
    void 首次启动执行UTF8与scram认证初始化并清理临时密码文件后优雅停库() throws Exception {
        Path pgHome = createFakePostgresBinaries(tempDir.resolve("pg16"), true);
        Path home = Files.createDirectories(tempDir.resolve("pilot-home"));
        List<List<String>> executed = new ArrayList<>();
        List<Path> observedPasswordFiles = new ArrayList<>();
        AtomicInteger portIndex = new AtomicInteger();
        int[] ports = {19432, 19433};
        List<String> createdDbs = new ArrayList<>();

        EmbeddedPostgresManager.CommandRunner runner = (command, timeout) -> {
            executed.add(command);
            String joined = String.join(" ", command);
            if (joined.contains("--version")) {
                return new CommandResult(0, "postgres (PostgreSQL) 16.4");
            }
            if (joined.contains("initdb")) {
                String pwArg = command.stream().filter(arg -> arg.startsWith("--pwfile=")).findFirst().orElseThrow();
                Path pwFile = Path.of(pwArg.substring("--pwfile=".length()));
                observedPasswordFiles.add(pwFile);
                assertThat(Files.readString(pwFile)).isEqualTo("secret-db-pass-123");
                Files.createDirectories(home.resolve("pgdata"));
                Files.writeString(home.resolve("pgdata").resolve("PG_VERSION"), "16\n");
                return new CommandResult(0, "ok");
            }
            if (joined.contains("status")) {
                return new CommandResult(3, "pg_ctl: no server running");
            }
            if (joined.contains("start")) {
                // 第一次端口冲突失败，第二次换端口成功。
                if (joined.contains("-p 19432")) {
                    return new CommandResult(1, "port busy");
                }
                return new CommandResult(0, "server started");
            }
            if (joined.contains("stop")) {
                return new CommandResult(0, "server stopped");
            }
            return new CommandResult(1, "unexpected");
        };

        try (EmbeddedPostgresManager manager = EmbeddedPostgresManager.start(
                pgHome,
                home,
                "secret-db-pass-123",
                true,
                runner,
                () -> ports[portIndex.getAndIncrement()],
                (host, port, user, pass, db) -> createdDbs.add(host + ":" + port + "/" + db + "@" + user))) {
            JdbcConnectionInfo info = manager.connectionInfo();
            assertThat(info.port()).isEqualTo(19433);
            assertThat(info.jdbcUrl()).isEqualTo("jdbc:postgresql://127.0.0.1:19433/cm_agent");
            assertThat(info.username()).isEqualTo("cmagent");
            assertThat(info.toString()).doesNotContain("secret-db-pass-123");
            assertThat(createdDbs).containsExactly("127.0.0.1:19433/cm_agent@cmagent");
            // 重复关闭应保持幂等，只发一次 stop 命令。
            manager.close();
        }

        assertThat(observedPasswordFiles).hasSize(1);
        assertThat(observedPasswordFiles.get(0)).doesNotExist();
        assertThat(executed).noneMatch(cmd -> String.join(" ", cmd).contains("secret-db-pass-123"));
        assertThat(executed.stream().filter(cmd -> cmd.contains("initdb.exe") || cmd.get(0).endsWith("initdb.exe"))
                .findFirst().orElseThrow())
                .contains("-A", "scram-sha-256", "-E", "UTF8", "--locale=C");
        assertThat(executed.stream().filter(cmd -> cmd.contains("stop")).count()).isEqualTo(1);
    }

    @Test
    void 拒绝非16主版本和损坏的数据目录() throws Exception {
        Path pgHome = createFakePostgresBinaries(tempDir.resolve("pg-bad"), true);
        Path home = Files.createDirectories(tempDir.resolve("home-bad"));

        assertThatThrownBy(() -> EmbeddedPostgresManager.start(
                pgHome, home, "pass", true,
                (cmd, t) -> new CommandResult(0, "postgres (PostgreSQL) 15.8"),
                () -> 19500,
                (h, p, u, pw, db) -> {
                }))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_POSTGRES_VERSION_UNSUPPORTED"));

        Path nonEmptyPgdata = Files.createDirectories(home.resolve("pgdata"));
        Files.writeString(nonEmptyPgdata.resolve("unknown.txt"), "data");
        assertThatThrownBy(() -> EmbeddedPostgresManager.start(
                pgHome, home, "pass", true,
                (cmd, t) -> new CommandResult(0, "postgres (PostgreSQL) 16.6"),
                () -> 19500,
                (h, p, u, pw, db) -> {
                }))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_POSTGRES_DATA_CORRUPT"));
    }

    @Test
    void 建库失败时立即优雅停止已启动的内嵌数据库() throws Exception {
        Path pgHome = createFakePostgresBinaries(tempDir.resolve("pg16-stop"), true);
        Path home = Files.createDirectories(tempDir.resolve("home-stop"));
        Files.createDirectories(home.resolve("pgdata"));
        Files.writeString(home.resolve("pgdata").resolve("PG_VERSION"), "16");
        List<String> actions = new ArrayList<>();

        assertThatThrownBy(() -> EmbeddedPostgresManager.start(
                pgHome, home, "pass", true,
                (cmd, t) -> {
                    if (cmd.contains("--version")) return new CommandResult(0, "postgres (PostgreSQL) 16.4");
                    if (cmd.contains("status")) return new CommandResult(3, "stopped");
                    if (cmd.contains("start")) {
                        actions.add("start");
                        return new CommandResult(0, "started");
                    }
                    if (cmd.contains("stop")) {
                        actions.add("stop");
                        return new CommandResult(0, "stopped");
                    }
                    return new CommandResult(1, "unexpected");
                },
                () -> 19600,
                (h, p, u, pw, db) -> {
                    throw new SQLException("simulated create db failure");
                }))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_POSTGRES_START_FAILED"));

        assertThat(actions).containsExactly("start", "stop");
    }

    @Test
    void 剥离可能污染内嵌实例的宿主PostgreSQL环境变量() {
        Map<String, String> env = new LinkedHashMap<>();
        env.put("PGHOST", "10.0.0.9");
        env.put("pgport", "5432");
        env.put("PGPASSWORD", "leaked");
        env.put("LC_ALL", "zh_CN.GBK");
        env.put("SystemRoot", "C:\\Windows");

        EmbeddedPostgresManager.sanitizeEnvironment(env);

        assertThat(env).containsOnlyKeys("SystemRoot");
    }

    @Test
    void 检测到上次强杀遗留的孤儿数据库进程时自动优雅回收后再启动() throws Exception {
        Path pgHome = createFakePostgresBinaries(tempDir.resolve("pg16-stale"), true);
        Path home = Files.createDirectories(tempDir.resolve("home-stale"));
        Files.createDirectories(home.resolve("pgdata"));
        Files.writeString(home.resolve("pgdata").resolve("PG_VERSION"), "16");
        List<String> actions = new ArrayList<>();

        try (EmbeddedPostgresManager manager = EmbeddedPostgresManager.start(
                pgHome, home, "pass", true,
                (cmd, t) -> {
                    if (cmd.contains("--version")) return new CommandResult(0, "postgres (PostgreSQL) 16.16");
                    if (cmd.contains("status")) {
                        actions.add("status");
                        return new CommandResult(0, "pg_ctl: server is running");
                    }
                    if (cmd.contains("stop")) {
                        actions.add("stop");
                        return new CommandResult(0, "server stopped");
                    }
                    if (cmd.contains("start")) {
                        actions.add("start");
                        return new CommandResult(0, "server started");
                    }
                    return new CommandResult(1, "unexpected");
                },
                () -> 19700,
                (h, p, u, pw, db) -> {
                })) {
            assertThat(manager.connectionInfo().port()).isEqualTo(19700);
        }

        // 先检测 status=0 -> 自动 stop 回收孤儿 -> 再 start 启动 -> 退出 close() 时再次 stop。
        assertThat(actions).containsExactly("status", "stop", "start", "stop");
    }

    private static Path createFakePostgresBinaries(Path root, boolean windows) throws IOException {
        Path bin = Files.createDirectories(root.resolve("bin"));
        String ext = windows ? ".exe" : "";
        for (String name : List.of("initdb", "pg_ctl", "postgres")) {
            Files.writeString(bin.resolve(name + ext), "stub");
        }
        return root;
    }
}
