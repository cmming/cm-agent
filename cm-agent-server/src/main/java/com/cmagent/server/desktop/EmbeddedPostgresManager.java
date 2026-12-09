package com.cmagent.server.desktop;

import com.cmagent.server.desktop.DesktopBootstrapState.DesktopBootstrapException;
import org.springframework.boot.system.ApplicationHome;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 离线单机桌面版的内嵌 PostgreSQL 16 进程管理器。
 *
 * <p>封装数据目录初始化（{@code initdb}）、动态回环端口启动（{@code pg_ctl start}）、
 * 业务库自动创建（{@code cm_agent}）与优雅停库（{@code pg_ctl stop -m fast}）。
 * 所有子进程均剥离宿主可能污染的 {@code PG*} 及区域环境变量，仅监听 {@code 127.0.0.1}，
 * 密码绝不出现在命令行参数、环境变量或日志中。</p>
 */
public final class EmbeddedPostgresManager implements AutoCloseable {
    /** 允许开发者或打包调试时覆盖内嵌 PostgreSQL 16 目录的环境变量名。 */
    public static final String POSTGRES_DIR_ENV = "CM_AGENT_PILOT_POSTGRES_DIR";
    /** 单机模式默认数据库超级用户，仅限回环连接且强制 scram-sha-256 认证。 */
    public static final String DATABASE_USER = "cmagent";
    /** 单机模式业务库名，启动后自动创建并由 Flyway 接管 29 个 PostgreSQL 迁移。 */
    public static final String DATABASE_NAME = "cm_agent";
    static final String SUPPORTED_MAJOR_VERSION = "16";
    private static final String LOOPBACK_HOST = "127.0.0.1";
    private static final int PORT_START_ATTEMPTS = 3;
    private static final long INITDB_TIMEOUT_SECONDS = 60L;
    private static final long START_TIMEOUT_SECONDS = 45L;
    private static final long STOP_TIMEOUT_SECONDS = 20L;
    private static final long VERSION_TIMEOUT_SECONDS = 15L;
    private static final int MAX_CAPTURED_OUTPUT_BYTES = 8192;
    private static final Pattern VERSION_16_PATTERN =
            Pattern.compile("(?i)PostgreSQL\\)\\s+16(?:\\.\\d+|\\b)");
    /** 启动子进程前清理可能干扰内嵌实例的 PostgreSQL 与区域环境变量。 */
    static final Set<String> STRIPPED_ENV_KEYS = Set.of(
            "PGDATA", "PGHOST", "PGHOSTADDR", "PGPORT", "PGUSER", "PGPASSWORD",
            "PGDATABASE", "PGPASSFILE", "PGSERVICE", "PGSERVICEFILE", "PGOPTIONS",
            "PGSSLMODE", "LC_ALL", "LC_CTYPE", "LANG"
    );

    private final Path pgCtlBinary;
    private final Path dataDir;
    private final CommandRunner commandRunner;
    private final JdbcConnectionInfo connectionInfo;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Thread shutdownHook;

    private EmbeddedPostgresManager(Path pgCtlBinary,
                                    Path dataDir,
                                    CommandRunner commandRunner,
                                    JdbcConnectionInfo connectionInfo) {
        this.pgCtlBinary = pgCtlBinary;
        this.dataDir = dataDir;
        this.commandRunner = commandRunner;
        this.connectionInfo = connectionInfo;
        this.shutdownHook = new Thread(this::stopQuietly, "cm-agent-embedded-pg-shutdown");
        Runtime.getRuntime().addShutdownHook(this.shutdownHook);
    }

    /**
     * 按优先级定位内嵌 PostgreSQL 16 二进制目录。
     *
     * <p>优先级：1. 环境变量 {@value #POSTGRES_DIR_ENV}；2. {@code jpackage.app-path} 同级的
     * {@code app/postgres}；3. 启动 JAR 同级的 {@code postgres}。若环境变量已显式设置但无效，
     * 直接失败而不静默回退到其他目录。</p>
     *
     * @param anchorClass 用于通过 {@link ApplicationHome} 定位可执行 JAR 所在目录的锚点类
     * @return 校验通过的内嵌 PostgreSQL 16 根目录
     * @throws DesktopBootstrapException 未找到有效运行时目录或路径非法时抛出
     */
    public static Path locatePostgresHome(Class<?> anchorClass) throws DesktopBootstrapException {
        return locatePostgresHome(
                System.getenv(POSTGRES_DIR_ENV),
                System.getProperty("jpackage.app-path"),
                resolveApplicationDirectory(anchorClass),
                isWindowsOs()
        );
    }

    /**
     * 尝试按优先级定位内嵌 PostgreSQL 16 目录；未内置且未配置环境变量时返回空，不抛出异常。
     *
     * <p>若调用方显式设置了 {@value #POSTGRES_DIR_ENV} 但目录无效，或内置 {@code postgres} 目录存在
     * 但缺少核心可执行文件，仍会立即抛出 {@link DesktopBootstrapException}，避免把损坏的安装包静默降级
     * 为外部配置模式。</p>
     *
     * @param anchorClass 用于通过 {@link ApplicationHome} 定位可执行 JAR 所在目录的锚点类
     * @return 校验通过的内嵌 PostgreSQL 16 目录；安装包未内置 PostgreSQL 时返回空
     * @throws DesktopBootstrapException 显式环境变量指向无效目录或内置目录不完整时抛出
     */
    public static Optional<Path> tryLocatePostgresHome(Class<?> anchorClass) throws DesktopBootstrapException {
        return tryLocatePostgresHome(
                System.getenv(POSTGRES_DIR_ENV),
                System.getProperty("jpackage.app-path"),
                resolveApplicationDirectory(anchorClass),
                isWindowsOs()
        );
    }

    static Optional<Path> tryLocatePostgresHome(String envOverride,
                                                String jpackageAppPath,
                                                Path applicationDirectory,
                                                boolean windows) throws DesktopBootstrapException {
        if (envOverride != null && !envOverride.isBlank()) {
            Path configured = parseLocalAbsolutePath(envOverride, "PILOT_POSTGRES_MISSING",
                    "CM_AGENT_PILOT_POSTGRES_DIR 必须是本机绝对路径。");
            return Optional.of(validatePostgresHome(configured, windows));
        }
        List<Path> candidates = new ArrayList<>();
        if (jpackageAppPath != null && !jpackageAppPath.isBlank()) {
            try {
                Path appParent = Path.of(jpackageAppPath).toAbsolutePath().normalize().getParent();
                if (appParent != null) {
                    candidates.add(appParent.resolve("app").resolve("postgres"));
                    candidates.add(appParent.resolve("postgres"));
                }
            } catch (InvalidPathException ignored) {
                // 系统属性格式异常时回退到 ApplicationHome 继续查找。
            }
        }
        if (applicationDirectory != null) {
            candidates.add(applicationDirectory.resolve("postgres"));
        }
        for (Path candidate : candidates) {
            if (Files.isDirectory(candidate, LinkOption.NOFOLLOW_LINKS)) {
                return Optional.of(validatePostgresHome(candidate, windows));
            }
        }
        return Optional.empty();
    }

    static Path locatePostgresHome(String envOverride,
                                   String jpackageAppPath,
                                   Path applicationDirectory,
                                   boolean windows) throws DesktopBootstrapException {
        return tryLocatePostgresHome(envOverride, jpackageAppPath, applicationDirectory, windows)
                .orElseThrow(() -> new DesktopBootstrapException("PILOT_POSTGRES_MISSING",
                        "未找到内嵌 PostgreSQL 16 运行时，且未配置外部 pilot.properties。请使用包含内嵌数据库的离线桌面安装包，或设置 CM_AGENT_PILOT_POSTGRES_DIR。"));
    }

    /**
     * 启动（必要时首次初始化）内嵌 PostgreSQL 16 并确保业务库存在。
     *
     * @param postgresHome 已校验的内嵌 PostgreSQL 16 根目录
     * @param home         当前用户的桌面数据根目录（用于存放 {@code pgdata} 与 {@code postgres.log}）
     * @param dbPassword   来自 Windows 凭据库的数据库密码
     * @return 已启动的管理器句柄，调用方必须在关闭 Spring 上下文后再调用 {@link #close()}
     * @throws DesktopBootstrapException 初始化、版本校验、启动或建库失败时抛出
     */
    public static EmbeddedPostgresManager start(Path postgresHome, Path home, String dbPassword)
            throws DesktopBootstrapException {
        return start(
                postgresHome,
                home,
                dbPassword,
                isWindowsOs(),
                EmbeddedPostgresManager::runProcess,
                EmbeddedPostgresManager::allocateLoopbackPort,
                EmbeddedPostgresManager::ensureDatabaseViaJdbc
        );
    }

    static EmbeddedPostgresManager start(Path postgresHome,
                                         Path home,
                                         String dbPassword,
                                         boolean windows,
                                         CommandRunner commandRunner,
                                         IntSupplier portAllocator,
                                         DatabaseBootstrapper databaseBootstrapper)
            throws DesktopBootstrapException {
        Objects.requireNonNull(postgresHome, "PostgreSQL 目录不能为空");
        Objects.requireNonNull(home, "桌面数据目录不能为空");
        if (dbPassword == null || dbPassword.isBlank()) {
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE", "内嵌数据库密码缺失。");
        }
        Path validatedHome = validatePostgresHome(postgresHome, windows);
        PostgresBinaries binaries = binariesOf(validatedHome, windows);
        verifyMajorVersion16(binaries.postgres(), commandRunner);

        Path dataDir = home.resolve("pgdata").toAbsolutePath().normalize();
        Path logFile = home.resolve("postgres.log").toAbsolutePath().normalize();
        ensureInitialized(binaries.initdb(), home, dataDir, dbPassword, commandRunner);
        stopStaleInstanceIfRunning(binaries.pgCtl(), dataDir, commandRunner);

        int startedPort = startOnAvailablePort(binaries.pgCtl(), dataDir, logFile, commandRunner, portAllocator);
        JdbcConnectionInfo connectionInfo = new JdbcConnectionInfo(
                "jdbc:postgresql://" + LOOPBACK_HOST + ":" + startedPort + "/" + DATABASE_NAME,
                DATABASE_USER,
                dbPassword,
                startedPort
        );
        EmbeddedPostgresManager manager = new EmbeddedPostgresManager(
                binaries.pgCtl(), dataDir, commandRunner, connectionInfo);
        try {
            databaseBootstrapper.ensureDatabase(LOOPBACK_HOST, startedPort, DATABASE_USER, dbPassword, DATABASE_NAME);
            return manager;
        } catch (Exception failure) {
            manager.close();
            if (failure instanceof DesktopBootstrapException bootstrapFailure) {
                throw bootstrapFailure;
            }
            throw new DesktopBootstrapException("PILOT_POSTGRES_START_FAILED",
                    "内嵌 PostgreSQL 16 已启动，但创建业务数据库失败。请查看数据目录下的 postgres.log。", failure);
        }
    }

    /**
     * @return 当前已启动内嵌实例的 JDBC 连接信息
     */
    public JdbcConnectionInfo connectionInfo() {
        return connectionInfo;
    }

    /**
     * 优雅停止内嵌 PostgreSQL 16；幂等执行，可在正常关闭和异常回滚路径安全重复调用。
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignored) {
            // JVM 已处于关闭阶段时无需再移除钩子。
        }
        stopPostgres();
    }

    private void stopQuietly() {
        if (closed.compareAndSet(false, true)) {
            stopPostgres();
        }
    }

    private void stopPostgres() {
        try {
            commandRunner.run(List.of(
                    pgCtlBinary.toString(),
                    "-D", dataDir.toString(),
                    "-m", "fast",
                    "-w",
                    "-t", "15",
                    "stop"
            ), STOP_TIMEOUT_SECONDS);
        } catch (Exception ignored) {
            // 停库发生在退出或异常收尾阶段，忽略次生异常以保证进程正常退出。
        }
    }

    private static Path validatePostgresHome(Path directory, boolean windows) throws DesktopBootstrapException {
        try {
            Path normalized = directory.toAbsolutePath().normalize();
            if (!Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)
                    || !normalized.equals(normalized.toRealPath())) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_MISSING",
                        "内嵌 PostgreSQL 16 目录不存在或包含符号链接。");
            }
            PostgresBinaries binaries = binariesOf(normalized, windows);
            for (Path binary : List.of(binaries.initdb(), binaries.pgCtl(), binaries.postgres())) {
                if (!Files.isRegularFile(binary, LinkOption.NOFOLLOW_LINKS)
                        || !binary.equals(binary.toRealPath())) {
                    throw new DesktopBootstrapException("PILOT_POSTGRES_MISSING",
                            "内嵌 PostgreSQL 16 缺少必需的可执行文件（initdb / pg_ctl / postgres）。");
                }
            }
            return normalized;
        } catch (DesktopBootstrapException failure) {
            throw failure;
        } catch (IOException failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_MISSING",
                    "无法校验内嵌 PostgreSQL 16 目录。", failure);
        }
    }

    private static void verifyMajorVersion16(Path postgresBinary, CommandRunner commandRunner)
            throws DesktopBootstrapException {
        CommandResult result;
        try {
            result = commandRunner.run(List.of(postgresBinary.toString(), "--version"), VERSION_TIMEOUT_SECONDS);
        } catch (Exception failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_START_FAILED",
                    "无法执行内嵌 PostgreSQL 版本检查，请确认安装包完整性。", failure);
        }
        if (result.exitCode() != 0 || !VERSION_16_PATTERN.matcher(result.output()).find()) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_VERSION_UNSUPPORTED",
                    "内嵌数据库必须是 PostgreSQL 16，当前运行时版本不受支持。");
        }
    }

    private static void ensureInitialized(Path initdbBinary,
                                          Path home,
                                          Path dataDir,
                                          String dbPassword,
                                          CommandRunner commandRunner) throws DesktopBootstrapException {
        Path versionFile = dataDir.resolve("PG_VERSION");
        if (Files.exists(versionFile, LinkOption.NOFOLLOW_LINKS)) {
            verifyExistingDataVersion(versionFile);
            return;
        }
        if (Files.exists(dataDir, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(dataDir, LinkOption.NOFOLLOW_LINKS) || !isDirectoryEmpty(dataDir)) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_DATA_CORRUPT",
                        "桌面数据目录中的 pgdata 缺少 PG_VERSION 且非空，已拒绝覆盖以保护现有文件。");
            }
        }
        Path passwordFile = null;
        try {
            passwordFile = Files.createTempFile(home, "pg-init-", ".pw");
            // 仅通过临时密码文件向 initdb 传递口令，避免口令出现在进程命令行或环境变量中。
            Files.writeString(passwordFile, dbPassword, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);
            // 中文 Windows 默认代码页（CP936/GBK）会导致 initdb UTF8 校验失败，因此固定 --locale=C。
            CommandResult result = commandRunner.run(List.of(
                    initdbBinary.toString(),
                    "-D", dataDir.toString(),
                    "-U", DATABASE_USER,
                    "-A", "scram-sha-256",
                    "-E", "UTF8",
                    "--locale=C",
                    "--pwfile=" + passwordFile
            ), INITDB_TIMEOUT_SECONDS);
            if (result.exitCode() != 0) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_INIT_FAILED",
                        "初始化内嵌 PostgreSQL 16 数据目录失败。请检查目录权限与磁盘空间。");
            }
        } catch (DesktopBootstrapException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_INIT_FAILED",
                    "初始化内嵌 PostgreSQL 16 数据目录失败。请检查目录权限与磁盘空间。", failure);
        } finally {
            wipeAndDelete(passwordFile);
        }
    }

    private static void verifyExistingDataVersion(Path versionFile) throws DesktopBootstrapException {
        try {
            if (!Files.isRegularFile(versionFile, LinkOption.NOFOLLOW_LINKS)
                    || !versionFile.equals(versionFile.toRealPath())) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_DATA_CORRUPT",
                        "内嵌数据库版本标记文件无效。");
            }
            String major = Files.readString(versionFile, StandardCharsets.UTF_8).trim();
            if (!SUPPORTED_MAJOR_VERSION.equals(major)) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_VERSION_UNSUPPORTED",
                        "数据目录中的 PostgreSQL 主版本不是 16，已拒绝启动以防数据不兼容。");
            }
        } catch (DesktopBootstrapException failure) {
            throw failure;
        } catch (IOException failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_DATA_CORRUPT",
                    "无法读取内嵌数据库数据目录版本标记。", failure);
        }
    }

    /**
     * 在已持有外层 {@code launcher.lock} 单实例锁的前提下，回收上次进程被强杀或崩溃遗留的孤儿数据库实例。
     *
     * <p>由于当前数据目录为本桌面实例独占且由本进程持有 {@code launcher.lock}，若 {@code pg_ctl status}
     * 仍返回运行中，通常是上一次任务管理器强制结束外壳导致 {@code java.exe} 未及执行停库所致。
     * 先尝试优雅 {@code pg_ctl -m fast stop} 回收，回收失败再明确报错拒绝启动。</p>
     */
    private static void stopStaleInstanceIfRunning(Path pgCtlBinary, Path dataDir, CommandRunner commandRunner)
            throws DesktopBootstrapException {
        try {
            CommandResult status = commandRunner.run(
                    List.of(pgCtlBinary.toString(), "-D", dataDir.toString(), "status"),
                    VERSION_TIMEOUT_SECONDS);
            if (status.exitCode() != 0) {
                return;
            }
            CommandResult stopResult = commandRunner.run(List.of(
                    pgCtlBinary.toString(),
                    "-D", dataDir.toString(),
                    "-m", "fast",
                    "-w",
                    "-t", "15",
                    "stop"
            ), STOP_TIMEOUT_SECONDS);
            if (stopResult.exitCode() != 0) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_ALREADY_RUNNING",
                        "数据目录被遗留的 PostgreSQL 实例占用且无法自动停止，请先关闭原实例后重试。");
            }
        } catch (DesktopBootstrapException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_START_FAILED",
                    "无法检查或回收内嵌 PostgreSQL 16 运行状态。", failure);
        }
    }

    private static int startOnAvailablePort(Path pgCtlBinary,
                                            Path dataDir,
                                            Path logFile,
                                            CommandRunner commandRunner,
                                            IntSupplier portAllocator) throws DesktopBootstrapException {
        for (int attempt = 0; attempt < PORT_START_ATTEMPTS; attempt++) {
            int port = portAllocator.getAsInt();
            if (port < 1024 || port > 65535) {
                continue;
            }
            // 使用标准短选项 -h/-p 和简单键值对 -c，避开 Windows 上 pg_ctl -o 传递空值或引号的解析歧义。
            String postgresOptions = "-h " + LOOPBACK_HOST + " -p " + port
                    + " -c shared_buffers=64MB -c max_connections=32";
            try {
                CommandResult result = commandRunner.run(List.of(
                        pgCtlBinary.toString(),
                        "-D", dataDir.toString(),
                        "-l", logFile.toString(),
                        "-w",
                        "-t", "30",
                        "-o", postgresOptions,
                        "start"
                ), START_TIMEOUT_SECONDS);
                if (result.exitCode() == 0) {
                    return port;
                }
            } catch (Exception failure) {
                throw new DesktopBootstrapException("PILOT_POSTGRES_START_FAILED",
                        "启动内嵌 PostgreSQL 16 失败，请查看数据目录下的 postgres.log。", failure);
            }
        }
        throw new DesktopBootstrapException("PILOT_POSTGRES_START_FAILED",
                "内嵌 PostgreSQL 16 在可用回环端口上启动失败，请查看数据目录下的 postgres.log。");
    }

    static void ensureDatabaseViaJdbc(String host, int port, String username, String password, String databaseName)
            throws SQLException {
        String adminUrl = "jdbc:postgresql://" + host + ":" + port + "/postgres";
        try (Connection connection = DriverManager.getConnection(adminUrl, username, password)) {
            try (PreparedStatement check = connection.prepareStatement(
                    "SELECT 1 FROM pg_database WHERE datname = ?")) {
                check.setString(1, databaseName);
                try (ResultSet rs = check.executeQuery()) {
                    if (rs.next()) {
                        return;
                    }
                }
            }
            // databaseName 仅来自类常量 DATABASE_NAME，显式校验标识符避免 SQL 拼接风险。
            if (!databaseName.matches("[a-z][a-z0-9_]{0,62}")) {
                throw new IllegalArgumentException("数据库名称不符合安全标识符规则");
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE " + databaseName + " ENCODING 'UTF8'");
            }
        }
    }

    static CommandResult runProcess(List<String> command, long timeoutSeconds) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command);
        sanitizeEnvironment(builder.environment());
        boolean detachedStart = !command.isEmpty() && "start".equals(command.get(command.size() - 1));
        if (detachedStart) {
            // Windows 上 pg_ctl start 派生的后台常驻 postgres.exe 会继承父进程的 stdout/stderr 管道句柄；
            // 若在 Java 中阻塞读取管道，即使 pg_ctl 已退出也会因永不 EOF 而死锁。
            // 启动日志已通过 -l <logFile> 写入 postgres.log，此处丢弃标准输出避免句柄继承阻塞。
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            process.getOutputStream().close();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("内嵌数据库启动命令执行超时");
            }
            return new CommandResult(process.exitValue(), "");
        }

        builder.redirectErrorStream(true);
        Process process = builder.start();
        process.getOutputStream().close();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            try (InputStream stream = process.getInputStream()) {
                byte[] chunk = new byte[1024];
                int read;
                while ((read = stream.read(chunk)) != -1) {
                    int remaining = MAX_CAPTURED_OUTPUT_BYTES - captured.size();
                    if (remaining > 0) {
                        captured.write(chunk, 0, Math.min(read, remaining));
                    }
                }
            } catch (IOException ignored) {
                // 进程超时被强杀时读取中断属于预期收尾行为。
            }
        }, "cm-agent-pg-cmd-reader");
        reader.setDaemon(true);
        reader.start();
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            reader.join(2000);
            throw new IOException("内嵌数据库命令执行超时");
        }
        reader.join(2000);
        return new CommandResult(process.exitValue(), captured.toString(StandardCharsets.UTF_8));
    }

    static void sanitizeEnvironment(Map<String, String> environment) {
        for (String key : STRIPPED_ENV_KEYS) {
            environment.keySet().removeIf(existing -> existing.equalsIgnoreCase(key));
        }
    }

    private static boolean isDirectoryEmpty(Path directory) throws DesktopBootstrapException {
        try (Stream<Path> entries = Files.list(directory)) {
            return entries.findAny().isEmpty();
        } catch (IOException failure) {
            throw new DesktopBootstrapException("PILOT_POSTGRES_DATA_CORRUPT",
                    "无法检查 pgdata 目录内容。", failure);
        }
    }

    private static void wipeAndDelete(Path file) {
        if (file == null) {
            return;
        }
        try {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                long size = Files.size(file);
                if (size > 0 && size <= 65536) {
                    byte[] zeros = new byte[(int) size];
                    Arrays.fill(zeros, (byte) 0);
                    Files.write(file, zeros, StandardOpenOption.TRUNCATE_EXISTING);
                }
            }
        } catch (IOException ignored) {
            // 尽力覆写密码文件，无论成功与否都继续删除文件。
        } finally {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // 不覆盖主异常。
            }
        }
    }

    private static int allocateLoopbackPort() {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress(LOOPBACK_HOST, 0), 1);
            return socket.getLocalPort();
        } catch (IOException failure) {
            return -1;
        }
    }

    private static Path resolveApplicationDirectory(Class<?> anchorClass) {
        try {
            return Optional.ofNullable(new ApplicationHome(anchorClass).getDir())
                    .map(file -> file.toPath().toAbsolutePath().normalize())
                    .orElse(null);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static Path parseLocalAbsolutePath(String raw, String errorCode, String message)
            throws DesktopBootstrapException {
        try {
            Path path = Path.of(raw);
            if (!path.isAbsolute() || path.toString().startsWith("\\\\")) {
                throw new DesktopBootstrapException(errorCode, message);
            }
            return path.normalize();
        } catch (InvalidPathException failure) {
            throw new DesktopBootstrapException(errorCode, message, failure);
        }
    }

    private static PostgresBinaries binariesOf(Path postgresHome, boolean windows) {
        String ext = windows ? ".exe" : "";
        Path bin = postgresHome.resolve("bin");
        return new PostgresBinaries(
                bin.resolve("initdb" + ext),
                bin.resolve("pg_ctl" + ext),
                bin.resolve("postgres" + ext)
        );
    }

    private static boolean isWindowsOs() {
        return System.getProperty("os.name", "").startsWith("Windows");
    }

    /**
     * 内嵌 PostgreSQL 16 核心可执行文件路径集合。
     *
     * @param initdb   数据目录初始化程序路径
     * @param pgCtl    数据库启停控制程序路径
     * @param postgres 数据库主进程路径（用于版本核验）
     */
    private record PostgresBinaries(Path initdb, Path pgCtl, Path postgres) {
    }

    /**
     * 内嵌 PostgreSQL 16 的 JDBC 连接信息；覆写 {@link #toString()} 防止密码进入日志。
     *
     * @param jdbcUrl  指向回环地址和业务库的 JDBC URL
     * @param username 内嵌数据库账户名
     * @param password 内嵌数据库密码
     * @param port     实际监听的回环端口
     */
    public record JdbcConnectionInfo(String jdbcUrl, String username, String password, int port) {
        @Override
        public String toString() {
            return "JdbcConnectionInfo[port=" + port + ", username=" + username + ", password=<已脱敏>]";
        }
    }

    /**
     * 命令执行结果快照，输出长度受上限保护。
     *
     * @param exitCode 子进程退出码
     * @param output   截取上限内的标准输出与错误输出合并文本
     */
    record CommandResult(int exitCode, String output) {
    }

    /** 便于在无真实 PostgreSQL 二进制环境下做单元测试的子进程执行抽象。 */
    @FunctionalInterface
    interface CommandRunner {
        CommandResult run(List<String> command, long timeoutSeconds) throws IOException, InterruptedException;
    }

    /** 便于在无真实 PostgreSQL 进程下验证建库顺序的回调抽象。 */
    @FunctionalInterface
    interface DatabaseBootstrapper {
        void ensureDatabase(String host, int port, String username, String password, String databaseName)
                throws SQLException;
    }
}
