package com.cmagent.server;

import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import com.cmagent.server.desktop.DesktopBootstrapState;
import com.cmagent.server.desktop.DesktopBootstrapState.DesktopBootstrapException;
import com.cmagent.server.desktop.DesktopBootstrapState.DesktopSecrets;
import com.cmagent.server.desktop.DesktopShellBridge;
import com.cmagent.server.desktop.DesktopSingleUseLoginService;
import com.cmagent.server.desktop.EmbeddedPostgresManager;
import com.cmagent.server.desktop.EmbeddedPostgresManager.JdbcConnectionInfo;
import com.cmagent.server.desktop.WindowsDesktopCredentialStore;
import com.cmagent.server.desktop.WindowsPrivateDirectorySecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.embedded.tomcat.ConnectorStartFailedException;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;

/**
 * Windows 桌面版交互入口，支持“离线单机（内嵌 PostgreSQL 16）”与“外部 JDBC 配置”双模式。
 *
 * <p>模式选择规则：安装包内存在随包内嵌的 PostgreSQL 16 运行时（或配置了 {@code CM_AGENT_PILOT_POSTGRES_DIR}），
 * 且未显式设置 {@code CM_AGENT_PILOT_MODE=external} 时，默认进入离线单机模式并使用独立数据目录
 * {@code %LOCALAPPDATA%\CM Agent Desktop Data}，避免被旧外部试装版遗留的 {@code pilot.properties}
 * 劫持；未内置 PostgreSQL 或显式指定 {@code external} 时沿用外部 {@code pilot.properties} 模式与
 * {@code %LOCALAPPDATA%\CM Agent Pilot Data} 目录。</p>
 */
public final class WindowsPilotLauncher {
    private static final int DEFAULT_PORT = 18180;
    /** 首选端口被占用后，最多再尝试的系统分配端口数量。 */
    private static final int FALLBACK_PORT_ATTEMPTS = 3;
    private static final String LOOPBACK_HOST = "127.0.0.1";
    private static final String CHAT_PATH = "/console/v2/chat.html";
    private static final String SHELL_DEFAULT_PATH = "/console/v3/chat.html";
    private static final String DESKTOP_LOGIN_PATH = "/api/auth/desktop-login?ticket=";
    private static final String DESKTOP_OVERRIDE_FILE = "desktop-override.properties";
    static final String SHELL_MODE_ARG = "--desktop-shell";
    static final String SHELL_MODE_PROPERTY = "cm-agent.desktop.shell";
    static final String STANDALONE_DATA_DIR_NAME = "CM Agent Desktop Data";
    static final String EXTERNAL_DATA_DIR_NAME = "CM Agent Pilot Data";
    static final String STANDALONE_PROPERTY_SOURCE = "cmAgentDesktopSecrets";

    private WindowsPilotLauncher() {
    }

    /**
     * 从当前 Windows 用户的外部配置启动本机项目服务。
     *
     * <p>直接在安装包进程中启动 Spring，既让原生选择器使用交互桌面，也让正常退出
     * 通过 Spring 生命周期关闭服务和项目资源。桌面启动器没有后台子进程。</p>
     *
     * @param args 桌面启动器参数，部署参数只从该用户的试装配置读取
     */
    public static void main(String[] args) throws Exception {
        boolean shellMode = isShellMode(args, System.getProperty(SHELL_MODE_PROPERTY));
        DesktopShellBridge bridge = shellMode ? new DesktopShellBridge(System.out) : null;
        Path home = null;
        int exitCode = 0;
        try {
            Optional<Path> embeddedPostgres = EmbeddedPostgresManager.tryLocatePostgresHome(WindowsPilotLauncher.class);
            LaunchMode mode = resolveLaunchMode(System.getenv("CM_AGENT_PILOT_MODE"), embeddedPostgres.isPresent());
            home = resolveHome(System.getenv("CM_AGENT_PILOT_HOME"), System.getenv("LOCALAPPDATA"), mode);
            launch(home, portPreference(), mode, embeddedPostgres.orElse(null), bridge);
            if (bridge != null) {
                bridge.emitStopped();
            }
        } catch (LaunchFailure failure) {
            exitCode = 1;
            reportFailure(home, failure.code, failure.getMessage(), bridge);
        } catch (DesktopBootstrapException failure) {
            exitCode = 1;
            reportFailure(home, failure.errorCode(), failure.getMessage(), bridge);
        } catch (Exception failure) {
            exitCode = 1;
            reportFailure(home, "PILOT_START_FAILED", "桌面版启动失败。请检查配置和数据目录权限。", bridge);
        } finally {
            // 文件锁、Spring 与内嵌数据库均已退出，显式结束事件线程，不留驻进程。
            System.exit(exitCode);
        }
    }

    /**
     * 判断当前是否运行在独立桌面外壳（Electron）托管模式。
     *
     * @param args         启动命令行参数
     * @param propertyVal  系统属性 {@value #SHELL_MODE_PROPERTY} 的值
     * @return 为 {@code true} 时不弹出 Swing 控制窗，改由标准输入/输出与桌面外壳握手
     */
    static boolean isShellMode(String[] args, String propertyVal) {
        if ("true".equalsIgnoreCase(propertyVal == null ? "" : propertyVal.trim())) {
            return true;
        }
        if (args != null) {
            for (String arg : args) {
                if (SHELL_MODE_ARG.equals(arg)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 根据显式模式环境变量与是否内置 PostgreSQL 16 决定运行模式。
     *
     * <p>离线单机安装包自带 {@code app/postgres}，默认优先以单机模式运行，避免同机历史遗留的
     * {@code CM Agent Pilot Data\pilot.properties} 意外接管启动流程。</p>
     *
     * @param configuredMode          环境变量 {@code CM_AGENT_PILOT_MODE}，留空按是否内置 PG 自动决定
     * @param embeddedPostgresPresent 当前安装包或环境变量中是否检测到有效的内嵌 PostgreSQL 16
     * @return 解析后的运行模式
     * @throws LaunchFailure 显式指定了无法识别的模式名称时抛出
     */
    static LaunchMode resolveLaunchMode(String configuredMode, boolean embeddedPostgresPresent) throws LaunchFailure {
        if (configuredMode == null || configuredMode.isBlank()) {
            return embeddedPostgresPresent ? LaunchMode.STANDALONE : LaunchMode.EXTERNAL;
        }
        String normalized = configuredMode.trim().toLowerCase(Locale.ROOT);
        if ("standalone".equals(normalized)) {
            return LaunchMode.STANDALONE;
        }
        if ("external".equals(normalized)) {
            return LaunchMode.EXTERNAL;
        }
        throw new LaunchFailure("PILOT_CONFIG_INVALID",
                "CM_AGENT_PILOT_MODE 仅支持 standalone 或 external。");
    }

    /**
     * 解析当前运行模式的数据根目录。
     *
     * <p>未显式设置 {@code CM_AGENT_PILOT_HOME} 时，离线单机版使用 {@code CM Agent Desktop Data}，
     * 与外部 JDBC 试装版的 {@code CM Agent Pilot Data} 物理隔离。</p>
     */
    static Path resolveHome(String override, String localAppData, LaunchMode mode) throws LaunchFailure {
        if ((override == null || override.isBlank()) && (localAppData == null || localAppData.isBlank())) {
            throw new LaunchFailure("PILOT_CONFIG_MISSING", "无法确定 Windows 用户的桌面数据目录。");
        }
        try {
            String defaultDir = mode == LaunchMode.STANDALONE ? STANDALONE_DATA_DIR_NAME : EXTERNAL_DATA_DIR_NAME;
            Path home = override == null || override.isBlank()
                    ? Path.of(localAppData, defaultDir)
                    : Path.of(override);
            if (!home.isAbsolute() || home.toString().startsWith("\\\\")) {
                throw new LaunchFailure("PILOT_CONFIG_INVALID", "桌面数据目录必须是本机绝对路径。");
            }
            return home.normalize();
        } catch (InvalidPathException failure) {
            // 路径配置可来自部署输入，启动对话框不复述原始值。
            throw new LaunchFailure("PILOT_CONFIG_INVALID", "桌面数据目录格式无效。");
        }
    }

    private static PortPreference portPreference() throws LaunchFailure {
        String configuredPort = System.getenv("CM_AGENT_PILOT_PORT");
        if (configuredPort == null || configuredPort.isBlank()) {
            return new PortPreference(DEFAULT_PORT, false);
        }
        try {
            int port = Integer.parseInt(configuredPort);
            if (port >= 1024 && port <= 65535) {
                return new PortPreference(port, true);
            }
        } catch (NumberFormatException failure) {
            // 与越界端口返回相同的稳定错误，避免泄露环境变量内容。
        }
        throw new LaunchFailure("PILOT_PORT_INVALID", "试装端口必须是 1024 到 65535 的整数。");
    }

    private static void launch(Path home,
                               PortPreference ports,
                               LaunchMode mode,
                               Path embeddedPostgresHome,
                               DesktopShellBridge bridge)
            throws Exception {
        if (bridge == null && GraphicsEnvironment.isHeadless()) {
            throw new LaunchFailure("PILOT_DESKTOP_REQUIRED", "请从当前用户的 Windows 桌面启动试装版。");
        }
        Path config = home.resolve("pilot.properties");
        if (mode == LaunchMode.EXTERNAL) {
            if (!Files.isDirectory(home, LinkOption.NOFOLLOW_LINKS)
                    || !home.equals(home.toRealPath())
                    || !Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS)
                    || !config.equals(config.toRealPath())) {
                throw new LaunchFailure("PILOT_CONFIG_MISSING", "请由试装管理员在当前用户的试装目录配置 pilot.properties。");
            }
        } else {
            if (embeddedPostgresHome == null) {
                // 显式要求 standalone 但未检测到内置 PG 时，复用标准错误码 PILOT_POSTGRES_MISSING。
                embeddedPostgresHome = EmbeddedPostgresManager.locatePostgresHome(WindowsPilotLauncher.class);
            }
            ensureRealLocalDirectory(home);
        }
        Path state = home.resolve("state");
        Files.createDirectories(state);
        // 启动器自己的锁防止同一份数据目录打开第二个实例，后端还独立校验项目状态目录的 ACL 和锁。
        try (FileChannel channel = FileChannel.open(home.resolve("launcher.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                FileLock lock = tryLock(channel)) {
            if (lock == null) {
                throw new LaunchFailure("PILOT_ALREADY_RUNNING", "桌面版已在运行，请切换到已打开的窗口。");
            }
            if (mode == LaunchMode.EXTERNAL) {
                launchExternalConfigServer(home, config, state, ports, bridge);
            } else {
                hardenStandaloneDirectories(home, state);
                launchStandaloneServer(home, state, ports, embeddedPostgresHome, bridge);
            }
        }
    }

    /**
     * 收紧离线单机专属私有目录（状态目录与内嵌数据库目录）的 Windows ACL。
     *
     * <p>部分机器的 {@code %LOCALAPPDATA%} 会继承额外用户组权限；收紧后既防止同机其他低权限组
     * 读取数据库与状态文件，又满足后端 {@code LocalProjectStateLock} 的私有目录校验。</p>
     */
    private static void hardenStandaloneDirectories(Path home, Path state) throws LaunchFailure {
        try {
            WindowsPrivateDirectorySecurity.hardenPrivateDirectory(state);
            Path pgdata = home.resolve("pgdata");
            if (!Files.exists(pgdata, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectories(pgdata);
            }
            if (Files.isDirectory(pgdata, LinkOption.NOFOLLOW_LINKS)) {
                WindowsPrivateDirectorySecurity.hardenPrivateDirectory(pgdata);
            }
        } catch (IOException failure) {
            throw new LaunchFailure("PILOT_CONFIG_INVALID", "无法设置离线单机私有数据目录权限，请检查目录归属。");
        }
    }

    private static void ensureRealLocalDirectory(Path directory) throws LaunchFailure, IOException {
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(directory);
        }
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.equals(directory.toRealPath())) {
            throw new LaunchFailure("PILOT_CONFIG_INVALID", "桌面数据目录不是受控本机目录，已拒绝启动。");
        }
    }

    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException failure) {
            // 同一 JVM 的锁冲突与不同进程的锁冲突统一视为已有实例。
            return null;
        }
    }

    /**
     * 外部 {@code pilot.properties} 试装模式：依次在候选端口上启动本机后端。
     *
     * <p>端口必须在 Spring 启动前确定：本机项目的 {@code allowed-origins} 等来源白名单
     * 在属性绑定阶段就要包含实际端口，无法使用 {@code server.port=0} 后再回填。
     * 预探测与 Tomcat 实际绑定之间存在竞态，因此启动阶段的端口冲突仍会换下一个候选端口重试；
     * 其他启动失败不重试，避免重复执行 Flyway 迁移或掩盖配置错误。</p>
     */
    private static void launchExternalConfigServer(Path home,
                                                   Path config,
                                                   Path state,
                                                   PortPreference ports,
                                                   DesktopShellBridge bridge) throws Exception {
        LauncherHost host = createHost(false, bridge, home);
        host.start();
        try {
            host.setStage("SERVER", "正在启动本机服务…");
            runSpringOnCandidatePorts(
                    ports,
                    host,
                    origin -> launchOptions(config, state, origin),
                    application -> {
                    },
                    (context, origin) -> {
                        URI chat = origin.resolve(bridge == null ? CHAT_PATH : SHELL_DEFAULT_PATH);
                        host.ready(origin, chat, next -> chat, null, null);
                    },
                    "无法连接或初始化已配置的 JDBC 数据源，请联系试装管理员。"
            );
        } finally {
            host.close();
        }
    }

    /**
     * 离线单机模式：自动准备系统凭据、拉起内嵌 PostgreSQL 16，再启动本机后端。
     *
     * <p>资源释放顺序严格为：先关闭 Spring 上下文（释放 HikariCP 连接池），再退出
     * {@code try-with-resources} 停止内嵌 PostgreSQL 16，避免停库时中断活跃连接或事务。</p>
     */
    private static void launchStandaloneServer(Path home,
                                               Path state,
                                               PortPreference ports,
                                               Path postgresHome,
                                               DesktopShellBridge bridge)
            throws Exception {
        DesktopSecrets secrets = DesktopBootstrapState.loadOrInitialize(home, new WindowsDesktopCredentialStore());
        LauncherHost host = createHost(true, bridge, home);
        host.start();
        try {
            host.setStage("POSTGRES", "正在启动内嵌 PostgreSQL 16…");
            if (host.isStopping()) {
                return;
            }
            try (EmbeddedPostgresManager postgres = EmbeddedPostgresManager.start(
                    postgresHome, home, secrets.dbPassword())) {
                if (host.isStopping()) {
                    return;
                }
                host.setStage("SERVER", "正在启动 CM Agent 服务…");
                Path overrideConfig = home.resolve(DESKTOP_OVERRIDE_FILE);
                JdbcConnectionInfo connectionInfo = postgres.connectionInfo();
                runSpringOnCandidatePorts(
                        ports,
                        host,
                        origin -> standaloneLaunchOptions(overrideConfig, state, origin),
                        application -> application.addInitializers(
                                context -> injectStandaloneSecrets(context.getEnvironment(), secrets, connectionInfo)),
                        (context, origin) -> {
                            DesktopSingleUseLoginService loginService =
                                    context.getBean(DesktopSingleUseLoginService.class);
                            String defaultPath = bridge == null ? CHAT_PATH : SHELL_DEFAULT_PATH;
                            URI fallbackChat = origin.resolve(defaultPath);
                            java.util.function.Function<String, URI> authenticatedTarget = nextPath -> {
                                String target = (nextPath == null || nextPath.isBlank()) ? defaultPath : nextPath;
                                return origin.resolve(DESKTOP_LOGIN_PATH + loginService.issueTicket()
                                        + "&next=" + target);
                            };
                            host.ready(origin, fallbackChat, authenticatedTarget,
                                    secrets.adminUsername(), secrets::adminPassword);
                        },
                        "无法连接或初始化内嵌 PostgreSQL 16 数据库，请查看数据目录下的 postgres.log。"
                );
            }
        } finally {
            host.close();
        }
    }

    private static LauncherHost createHost(boolean standalone, DesktopShellBridge bridge, Path home) {
        return bridge == null ? new PilotWindow(standalone) : new ShellBridgeHost(bridge, home);
    }

    private static void runSpringOnCandidatePorts(PortPreference ports,
                                                  LauncherHost host,
                                                  java.util.function.Function<URI, String[]> optionsFactory,
                                                  java.util.function.Consumer<SpringApplication> customizer,
                                                  java.util.function.BiConsumer<org.springframework.context.ConfigurableApplicationContext, URI> onReady,
                                                  String databaseFailureMessage) throws Exception {
        try {
            for (int port : candidatePorts(ports, WindowsPilotLauncher::allocateLoopbackPort)) {
                if (host.isStopping()) {
                    return;
                }
                if (!isLoopbackPortAvailable(port)) {
                    continue;
                }
                URI origin = URI.create("http://" + LOOPBACK_HOST + ":" + port);
                SpringApplication application = new SpringApplication(CmAgentServerApplication.class);
                application.setHeadless(false);
                customizer.accept(application);
                // run() 在 Spring 和内嵌 Web 服务完成启动后返回，打开界面不会误连占用端口的其他服务。
                // 启动失败时 SpringApplication 会自行关闭已部分创建的上下文，同一 JVM 内可安全重试。
                try (var context = application.run(optionsFactory.apply(origin))) {
                    onReady.accept(context, origin);
                    host.awaitStop();
                    return;
                } catch (RuntimeException failure) {
                    if (!isPortConflict(failure)) {
                        throw failure;
                    }
                    // 端口在预探测后被其他进程抢占，继续尝试下一个候选端口。
                }
            }
            throw new LaunchFailure("PILOT_PORT_UNAVAILABLE", ports.fixed()
                    ? "指定的试装端口已被占用。请关闭占用程序，或调整 CM_AGENT_PILOT_PORT。"
                    : "没有可用的本机端口。请关闭占用端口的程序后重试。");
        } catch (RuntimeException failure) {
            // JDBC 驱动和第三方组件异常可能含配置、路径或凭据。启动器只记录稳定的分类。
            if (hasDatabaseCause(failure)) {
                throw new LaunchFailure("PILOT_JDBC_UNAVAILABLE", databaseFailureMessage);
            }
            throw new LaunchFailure("PILOT_SERVER_START_FAILED",
                    "本机后端启动失败。请核对端口占用、试装配置和状态目录权限。");
        }
    }

    /**
     * 计算本次启动依次尝试的端口。
     *
     * <p>默认优先使用固定端口 {@value #DEFAULT_PORT}：浏览器的 localStorage 按
     * “协议 + 主机 + 端口”隔离，端口每次变化会丢失控制台本地状态，所以只在首选端口
     * 被占用时才追加系统分配的临时端口。管理员通过 {@code CM_AGENT_PILOT_PORT}
     * 显式指定的端口不做回退，因为外部配置（例如 MCP Host 白名单）可能依赖该端口，
     * 静默换端口会让这些配置失效且难以排查。</p>
     *
     * @param ports 端口偏好
     * @param allocator 系统临时端口分配器，返回非正数表示分配失败并被跳过
     * @return 去重后的有序候选端口，至少包含首选端口
     */
    static List<Integer> candidatePorts(PortPreference ports, IntSupplier allocator) {
        if (ports.fixed()) {
            return List.of(ports.port());
        }
        Set<Integer> candidates = new LinkedHashSet<>();
        candidates.add(ports.port());
        for (int attempt = 0; attempt < FALLBACK_PORT_ATTEMPTS; attempt++) {
            int allocated = allocator.getAsInt();
            if (allocated > 0) {
                candidates.add(allocated);
            }
        }
        return List.copyOf(candidates);
    }

    /**
     * 探测回环地址上的端口当前是否可绑定，用于在耗时的 Spring 启动前跳过明显被占用的端口。
     *
     * <p>结果只是提示：探测结束到 Tomcat 绑定之间端口仍可能被抢占，调用方必须继续处理启动期端口冲突。
     * Windows 上 JDK 默认使用独占绑定，其他进程监听 {@code 0.0.0.0} 同一端口时这里也会返回 {@code false}。</p>
     */
    static boolean isLoopbackPortAvailable(int port) {
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(LOOPBACK_HOST, port), 1);
            return true;
        } catch (IOException failure) {
            return false;
        }
    }

    /** 由操作系统在回环地址分配一个当前空闲的临时端口；失败时返回 {@code -1} 让候选列表跳过。 */
    private static int allocateLoopbackPort() {
        try (ServerSocket socket = new ServerSocket()) {
            socket.bind(new InetSocketAddress(LOOPBACK_HOST, 0), 1);
            return socket.getLocalPort();
        } catch (IOException failure) {
            return -1;
        }
    }

    /**
     * 判断启动失败是否由端口绑定冲突导致。
     *
     * <p>Spring Boot 3.5 的 Tomcat 在连接器启动失败时抛出不带原因的
     * {@link ConnectorStartFailedException}，其他路径可能抛出 {@link PortInUseException}
     * 或底层 {@link BindException}，因此需要沿异常链逐一识别。</p>
     */
    static boolean isPortConflict(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PortInUseException || cause instanceof ConnectorStartFailedException
                    || cause instanceof BindException) {
                return true;
            }
        }
        return false;
    }

    /**
     * 启动器的端口偏好。
     *
     * @param port 首选端口，范围 1024 到 65535
     * @param fixed 是否由管理员显式指定；显式指定时被占用直接失败，不回退到其他端口
     */
    record PortPreference(int port, boolean fixed) {
    }

    /** 桌面启动器支持的运行模式。 */
    enum LaunchMode {
        /** 离线单机模式：使用内嵌 PostgreSQL 16、Windows 凭据库自动密钥与独立桌面数据目录。 */
        STANDALONE,
        /** 外部试装模式：读取外部 {@code pilot.properties} 连接管理员预置的 JDBC 数据源。 */
        EXTERNAL
    }

    /**
     * 离线单机模式的命令行固定参数。
     *
     * <p>通过 {@code --spring.config.location=optional:...} 彻底屏蔽 classpath 内的开发期
     * {@code application*.yml}，即使在未剥离配置的开发环境中直接运行也不会误连开发数据库。
     * 所有敏感秘密与内嵌 JDBC 连接由 {@link #injectStandaloneSecrets} 经内存属性源注入，
     * 绝不出现在命令行参数中。</p>
     */
    static String[] standaloneLaunchOptions(Path optionalOverrideConfig, Path state, URI origin) {
        return new String[]{
                "--spring.config.location=optional:" + optionalOverrideConfig.toUri().toASCIIString(),
                "--spring.profiles.active=local",
                "--server.address=127.0.0.1",
                "--server.port=" + origin.getPort(),
                "--server.ssl.enabled=false",
                "--server.forward-headers-strategy=none",
                "--server.servlet.context-path=",
                // 健康检查与业务共用端口，沿用主服务的回环地址。Spring Boot 拒绝在同端口设置管理地址。
                "--management.server.port=" + origin.getPort(),
                "--management.endpoints.web.exposure.include=health",
                "--cm-agent.persistence.mode=jdbc",
                "--cm-agent.security.allow-dev-jwt-fallback=false",
                "--cm-agent.fake-runtime-enabled=false",
                "--cm-agent.agentscope.enabled=true",
                "--cm-agent.agentscope.execution-mode=react",
                "--cm-agent.agentscope.permission-enabled=true",
                "--cm-agent.agentscope.studio.enabled=false",
                "--cm-agent.local-projects.enabled=true",
                "--cm-agent.local-projects.allow-non-loopback=false",
                "--cm-agent.local-projects.allowed-origins[0]=" + origin,
                "--cm-agent.local-projects.state-directory=" + state,
                "--cm-agent.local-projects.commands.fixed-arguments-only=true",
                "--cm-agent.local-client.enabled=false",
                "--cm-agent.client-projects.enabled=false"
        };
    }

    /**
     * 将凭据库秘密与内嵌 PostgreSQL 16 连接以高优先级内存属性源注入 Spring 环境。
     *
     * <p>优先级置于 {@code commandLineArgs} 之后、外部覆盖文件之前，保证 CLI 固定安全项最高，
     * 同时外部 {@code desktop-override.properties} 无法篡改内嵌数据库连接、密钥或管理员凭据。</p>
     */
    static void injectStandaloneSecrets(ConfigurableEnvironment environment,
                                        DesktopSecrets secrets,
                                        JdbcConnectionInfo jdbc) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("cm-agent.persistence.jdbc.url", jdbc.jdbcUrl());
        properties.put("cm-agent.persistence.jdbc.username", jdbc.username());
        properties.put("cm-agent.persistence.jdbc.password", jdbc.password());
        properties.put("cm-agent.persistence.jdbc.driver-class-name", "org.postgresql.Driver");
        properties.put("cm-agent.security.jwt-secret", secrets.jwtSecret());
        properties.put("cm-agent.model-credentials.encryption-key", secrets.modelEncryptionKey());
        properties.put("cm-agent.security.bootstrap-admin-enabled", "true");
        properties.put("cm-agent.security.bootstrap-admin-username", secrets.adminUsername());
        properties.put("cm-agent.security.bootstrap-admin-password", secrets.adminPassword());
        properties.put("cm-agent.security.bootstrap-admin-display-name", "本机管理员");
        properties.put("cm-agent.security.bootstrap-admin-settings-permissions[0]", "settings:read");
        properties.put("cm-agent.security.bootstrap-admin-settings-permissions[1]", "settings:write");
        properties.put("cm-agent.local-projects.node-id", secrets.nodeId());
        properties.put("cm-agent.local-projects.bootstrap-permissions[0]", "project:read");
        properties.put("cm-agent.local-projects.bootstrap-permissions[1]", "project:write");
        properties.put("cm-agent.local-projects.bootstrap-permissions[2]", "project:execute");
        properties.put("cm-agent.local-projects.bootstrap-permissions[3]", "project:manage");
        properties.put(DesktopSingleUseLoginService.ENABLED_PROPERTY, "true");

        MapPropertySource source = new MapPropertySource(STANDALONE_PROPERTY_SOURCE, properties);
        MutablePropertySources sources = environment.getPropertySources();
        sources.remove(STANDALONE_PROPERTY_SOURCE);
        if (sources.contains("commandLineArgs")) {
            sources.addAfter("commandLineArgs", source);
        } else {
            sources.addFirst(source);
        }
    }

    /** CLI 固定设置优先于外部 JDBC 配置，防止意外切换非回环、模拟执行、无审批或任意命令参数。 */
    static String[] launchOptions(Path config, Path state, URI origin) {
        return new String[]{
                "--spring.config.location=" + config.toUri().toASCIIString(),
                "--spring.profiles.active=local",
                "--server.address=127.0.0.1",
                "--server.port=" + origin.getPort(),
                "--server.ssl.enabled=false",
                "--server.forward-headers-strategy=none",
                "--server.servlet.context-path=",
                // 健康检查与业务共用端口，沿用主服务的回环地址。Spring Boot 拒绝在同端口设置管理地址。
                "--management.server.port=" + origin.getPort(),
                "--management.endpoints.web.exposure.include=health",
                "--cm-agent.persistence.mode=jdbc",
                "--cm-agent.security.allow-dev-jwt-fallback=false",
                "--cm-agent.fake-runtime-enabled=false",
                "--cm-agent.agentscope.enabled=true",
                "--cm-agent.agentscope.permission-enabled=true",
                "--cm-agent.agentscope.studio.enabled=false",
                "--cm-agent.local-projects.enabled=true",
                "--cm-agent.local-projects.allow-non-loopback=false",
                "--cm-agent.local-projects.allowed-origins[0]=" + origin,
                "--cm-agent.local-projects.state-directory=" + state,
                "--cm-agent.local-projects.commands.fixed-arguments-only=true",
                "--cm-agent.local-client.enabled=false",
                "--cm-agent.client-projects.enabled=false"
        };
    }

    private static boolean hasDatabaseCause(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException || cause.getClass().getName().startsWith("org.flywaydb.")) {
                return true;
            }
        }
        return false;
    }

    private static void reportFailure(Path home, String code, String message, DesktopShellBridge bridge)
            throws Exception {
        UUID errorId = recordFailure(home, code);
        if (bridge != null) {
            bridge.emitError(code, errorId.toString(), message);
            return;
        }
        if (!GraphicsEnvironment.isHeadless()) {
            SwingUtilities.invokeAndWait(() -> JOptionPane.showMessageDialog(null,
                    message + "\n诊断编号 " + errorId, "CM Agent 桌面版", JOptionPane.ERROR_MESSAGE));
        } else {
            System.err.println(message + " 诊断编号 " + errorId);
        }
    }

    /** 记录与启动窗口一致的错误编号；边界只接收稳定错误码，从不接收异常或配置内容。 */
    static UUID recordFailure(Path home, String code) {
        UUID errorId = UUID.randomUUID();
        if (home != null && Files.isDirectory(home, LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.writeString(home.resolve("launcher.log"),
                        Instant.now() + " operation=PILOT_LAUNCH errorCode=" + code + " errorId=" + errorId
                                + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
            } catch (IOException failure) {
                // 日志不可写时，保留原失败文案和编号供用户报告。
            }
        }
        return errorId;
    }

    private static final class LaunchFailure extends Exception {
        private final String code;

        private LaunchFailure(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** 桌面交互宿主抽象：Swing 控制窗口与 Electron 外壳桥接共用同一启动与停机状态机。 */
    private interface LauncherHost {
        void start() throws Exception;

        void setStage(String stage, String message);

        void ready(URI origin,
                   URI fallbackChatUri,
                   java.util.function.Function<String, URI> authenticatedTargetFactory,
                   String adminUsername,
                   Supplier<String> passwordSupplier);

        boolean isStopping();

        void awaitStop() throws InterruptedException;

        void close() throws Exception;
    }

    /** 供 Electron 等桌面外壳托管的无窗桥接宿主，通过标准输入输出与父进程协作。 */
    private static final class ShellBridgeHost implements LauncherHost {
        private final CountDownLatch quit = new CountDownLatch(1);
        private final DesktopShellBridge bridge;
        private final Path home;
        private volatile java.util.function.Function<String, URI> targetFactory;
        private volatile String adminUsername;
        private volatile Supplier<String> passwordSupplier;

        private ShellBridgeHost(DesktopShellBridge bridge, Path home) {
            this.bridge = bridge;
            this.home = home;
        }

        @Override
        public void start() {
            DesktopShellBridge.startCommandListener(
                    System.in,
                    this::requestStop,
                    this::handleIssueLoginUrl,
                    this::handleCopyPassword
            );
            // Windows 多进程桌面外壳（如 Electron）下，子进程可能持有管道句柄导致 stdin EOF 延迟；
            // 额外监听直接父进程退出事件作为双保险，父进程意外崩溃时立即优雅停止 Spring 与 PostgreSQL 16。
            ProcessHandle.current().parent().ifPresent(parent -> parent.onExit().thenRun(this::requestStop));
        }

        @Override
        public void setStage(String stage, String message) {
            if (!isStopping()) {
                bridge.emitStage(stage, message);
            }
        }

        @Override
        public void ready(URI origin,
                          URI fallbackChatUri,
                          java.util.function.Function<String, URI> authenticatedTargetFactory,
                          String username,
                          Supplier<String> adminPasswordSupplier) {
            if (isStopping()) {
                return;
            }
            this.targetFactory = authenticatedTargetFactory;
            this.adminUsername = username;
            this.passwordSupplier = adminPasswordSupplier;
            URI loginUri = authenticatedTargetFactory.apply(SHELL_DEFAULT_PATH);
            bridge.emitReady(origin.toString(), loginUri.toString(), fallbackChatUri.toString(),
                    username == null ? "" : username, home.toString());
        }

        @Override
        public boolean isStopping() {
            return quit.getCount() == 0;
        }

        @Override
        public void awaitStop() throws InterruptedException {
            quit.await();
        }

        @Override
        public void close() {
            // 停机收尾状态由 main() 在 Spring 和 PostgreSQL 都完全退出后发出 STOPPED。
        }

        private void requestStop() {
            if (quit.getCount() > 0) {
                bridge.emitStopping("正在优雅停止本机服务与内嵌数据库…");
                quit.countDown();
            }
        }

        private void handleIssueLoginUrl(String targetPath) {
            var factory = this.targetFactory;
            if (factory == null || isStopping()) {
                return;
            }
            bridge.emitLoginUrl(factory.apply(targetPath).toString());
        }

        private void handleCopyPassword() {
            Supplier<String> supplier = this.passwordSupplier;
            if (supplier == null || isStopping()) {
                return;
            }
            try {
                // 在 JVM 内部直接写入系统剪贴板，避免管理员密码明文经由进程管道暴露。
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(supplier.get()), null);
                bridge.emitPasswordCopied(adminUsername == null ? "admin" : adminUsername);
            } catch (Exception ignored) {
                // 剪贴板临时被占用时静默忽略，用户可重试。
            }
        }
    }

    /** 界面与浏览器独立，用户可从同一窗口重复打开聊天、复制单机密码或正常关闭服务。 */
    private static final class PilotWindow implements LauncherHost {
        private final CountDownLatch quit = new CountDownLatch(1);
        private final boolean standalone;
        /** 不含一次性票据的兜底聊天地址，仅用于浏览器调起失败时展示，只在 Swing 事件线程读写。 */
        private URI fallbackChat;
        /** 每次打开浏览器时动态提供目标地址（单机模式签发新的一次性免密票据）。 */
        private Supplier<URI> targetSupplier;
        private Supplier<String> adminPasswordSupplier;
        private JFrame frame;
        private JLabel status;
        private JButton open;
        private JButton copyPassword;

        private PilotWindow(boolean standalone) {
            this.standalone = standalone;
        }

        @Override
        public void start() throws Exception {
            SwingUtilities.invokeAndWait(this::show);
        }

        @Override
        public void setStage(String stage, String message) {
            SwingUtilities.invokeLater(() -> setStatus(message));
        }

        @Override
        public void ready(URI origin,
                          URI fallbackChatUri,
                          java.util.function.Function<String, URI> authenticatedTargetFactory,
                          String adminUsername,
                          Supplier<String> passwordSupplier) {
            SwingUtilities.invokeLater(() -> readyOnEdt(
                    fallbackChatUri, () -> authenticatedTargetFactory.apply(CHAT_PATH), passwordSupplier));
        }

        @Override
        public boolean isStopping() {
            return quit.getCount() == 0;
        }

        @Override
        public void awaitStop() throws InterruptedException {
            quit.await();
        }

        @Override
        public void close() throws Exception {
            SwingUtilities.invokeAndWait(this::dispose);
        }

        private void show() {
            frame = new JFrame(standalone ? "CM Agent 桌面版（离线单机）" : "CM Agent 试装版");
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    stop();
                }
            });
            status = new JLabel("正在启动本机服务…");
            open = new JButton("打开聊天");
            open.setEnabled(false);
            open.addActionListener(event -> browse());
            JPanel panel = new JPanel();
            panel.add(status);
            panel.add(open);
            if (standalone) {
                copyPassword = new JButton("复制管理员密码");
                copyPassword.setEnabled(false);
                copyPassword.addActionListener(event -> copyAdminPassword());
                panel.add(copyPassword);
            }
            JButton close = new JButton("退出");
            close.addActionListener(event -> stop());
            panel.add(close);
            frame.setContentPane(panel);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        }

        private void setStatus(String text) {
            if (quit.getCount() == 0) {
                return;
            }
            status.setText(text);
            frame.pack();
        }

        private void readyOnEdt(URI fallbackChatUri,
                                Supplier<URI> browserTargetSupplier,
                                Supplier<String> passwordSupplier) {
            if (quit.getCount() == 0) {
                return;
            }
            fallbackChat = fallbackChatUri;
            targetSupplier = browserTargetSupplier;
            adminPasswordSupplier = passwordSupplier;
            status.setText(standalone ? "离线单机服务已启动" : "本机服务已启动");
            open.setEnabled(true);
            if (copyPassword != null && passwordSupplier != null) {
                copyPassword.setEnabled(true);
            }
            frame.pack();
            if (!"1".equals(System.getenv("CM_AGENT_PILOT_NO_BROWSER"))) {
                browse();
            }
        }

        private void browse() {
            try {
                Desktop.getDesktop().browse(targetSupplier.get());
                status.setText(standalone ? "离线单机服务已启动" : "本机服务已启动");
            } catch (Exception failure) {
                // 仅展示不含一次性票据的普通页面地址，避免票据暴露在窗口文本中。
                status.setText("请在浏览器打开 " + fallbackChat);
                frame.pack();
            }
        }

        private void copyAdminPassword() {
            if (adminPasswordSupplier == null) {
                return;
            }
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(adminPasswordSupplier.get()), null);
                status.setText("已复制账号 admin 的密码");
                frame.pack();
            } catch (Exception failure) {
                status.setText("无法写入剪贴板，请重试");
                frame.pack();
            }
        }

        private void stop() {
            open.setEnabled(false);
            if (copyPassword != null) {
                copyPassword.setEnabled(false);
            }
            status.setText(standalone ? "正在关闭服务和内嵌数据库…" : "正在关闭本机服务…");
            frame.pack();
            quit.countDown();
        }

        private void dispose() {
            frame.dispose();
        }
    }
}
