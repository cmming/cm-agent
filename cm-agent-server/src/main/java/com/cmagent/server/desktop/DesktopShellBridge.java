package com.cmagent.server.desktop;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * 离线桌面外壳（Electron）与本机 Java 后端之间的进程内标准输入/输出握手协议。
 *
 * <p>协议设计遵循最小暴露原则：
 * <ul>
 *   <li>后端向 stdout 仅写出带 {@value #EVENT_PREFIX} 前缀的单行脱敏 JSON 事件，绝不输出数据库密码、
 *       JWT 密钥、模型加密主密钥或管理员密码。</li>
 *   <li>父进程通过 stdin 发送受控单行指令（{@code SHUTDOWN}、{@code ISSUE_LOGIN_URL}、
 *       {@code COPY_ADMIN_PASSWORD}）；当父进程异常崩溃导致 stdin 触发 EOF 时，监听线程会自动
 *       触发优雅停机回调，避免残留孤儿 Java 或 PostgreSQL 进程。</li>
 * </ul></p>
 */
public final class DesktopShellBridge {
    /** 结构化事件行的固定前缀，用于将外壳协议消息与 Spring Boot 普通日志区分开。 */
    public static final String EVENT_PREFIX = "CM_AGENT_SHELL_EVENT ";
    /** 请求后端优雅停止 Spring 与内嵌 PostgreSQL 16 的控制指令。 */
    public static final String CMD_SHUTDOWN = "SHUTDOWN";
    /** 请求后端签发一张新的一次性回环免密登录地址（可选附带白名单目标路径）。 */
    public static final String CMD_ISSUE_LOGIN_URL = "ISSUE_LOGIN_URL";
    /** 请求后端在 JVM 内部把管理员密码直接写入系统剪贴板，避免密码经管道传递。 */
    public static final String CMD_COPY_ADMIN_PASSWORD = "COPY_ADMIN_PASSWORD";

    private final PrintStream out;

    /**
     * 使用指定输出流创建外壳事件桥接器。
     *
     * @param out 承载协议事件的标准输出流，不能为 {@code null}
     */
    public DesktopShellBridge(PrintStream out) {
        this.out = Objects.requireNonNull(out, "输出流不能为空");
    }

    /** 发送阶段进度事件，驱动桌面启动加载页实时更新。 */
    public void emitStage(String stage, String message) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "STAGE");
        payload.put("stage", stage);
        payload.put("message", message);
        emit(payload);
    }

    /** 发送服务就绪事件，包含一次性登录地址、无票据兜底地址与数据目录路径。 */
    public void emitReady(String origin, String loginUrl, String fallbackUrl, String adminUsername, String dataDir) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "READY");
        payload.put("origin", origin);
        payload.put("loginUrl", loginUrl);
        payload.put("fallbackUrl", fallbackUrl);
        payload.put("adminUsername", adminUsername);
        payload.put("dataDir", dataDir);
        emit(payload);
    }

    /** 发送新签发的一次性登录地址事件。 */
    public void emitLoginUrl(String loginUrl) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "LOGIN_URL");
        payload.put("loginUrl", loginUrl);
        emit(payload);
    }

    /** 发送管理员密码已复制到剪贴板的反馈事件（不含密码原文）。 */
    public void emitPasswordCopied(String adminUsername) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "PASSWORD_COPIED");
        payload.put("username", adminUsername);
        emit(payload);
    }

    /** 发送结构化失败事件，与 {@code launcher.log} 共享同一错误码和诊断编号。 */
    public void emitError(String errorCode, String errorId, String message) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "ERROR");
        payload.put("errorCode", errorCode);
        payload.put("errorId", errorId);
        payload.put("message", message);
        emit(payload);
    }

    /** 发送正在停止事件。 */
    public void emitStopping(String message) {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "STOPPING");
        payload.put("message", message);
        emit(payload);
    }

    /** 发送已完成停机事件。 */
    public void emitStopped() {
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("type", "STOPPED");
        emit(payload);
    }

    /**
     * 启动守护线程监听父进程 stdin 控制指令。
     *
     * <p>一旦读取到 {@value #CMD_SHUTDOWN} 或输入流 EOF（例如 Electron 进程意外崩溃），
     * 立即执行 {@code onShutdown} 回调以触发优雅停机。</p>
     *
     * @param input            父进程标准输入流
     * @param onShutdown       收到关机指令或 EOF 时触发的回调
     * @param onIssueLoginUrl  收到签发登录链接指令时的回调，参数为可选目标路径（可能为空串）
     * @param onCopyPassword   收到复制管理员密码指令时的回调
     * @return 已启动的守护线程句柄
     */
    public static Thread startCommandListener(InputStream input,
                                              Runnable onShutdown,
                                              Consumer<String> onIssueLoginUrl,
                                              Runnable onCopyPassword) {
        Objects.requireNonNull(input, "输入流不能为空");
        Objects.requireNonNull(onShutdown, "停机回调不能为空");
        Thread listener = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    if (CMD_SHUTDOWN.equals(trimmed)) {
                        onShutdown.run();
                        return;
                    }
                    if (CMD_COPY_ADMIN_PASSWORD.equals(trimmed)) {
                        if (onCopyPassword != null) {
                            onCopyPassword.run();
                        }
                        continue;
                    }
                    if (CMD_ISSUE_LOGIN_URL.equals(trimmed) || trimmed.startsWith(CMD_ISSUE_LOGIN_URL + " ")) {
                        if (onIssueLoginUrl != null) {
                            String target = trimmed.length() > CMD_ISSUE_LOGIN_URL.length()
                                    ? trimmed.substring(CMD_ISSUE_LOGIN_URL.length()).trim()
                                    : "";
                            onIssueLoginUrl.accept(target);
                        }
                    }
                }
                // 父进程关闭管道或意外崩溃导致 EOF，触发优雅关闭防止残留孤儿服务和数据库进程。
                onShutdown.run();
            } catch (IOException failure) {
                onShutdown.run();
            }
        }, "cm-agent-shell-stdin-listener");
        listener.setDaemon(true);
        listener.start();
        return listener;
    }

    private synchronized void emit(Map<String, String> fields) {
        out.println(formatEventLine(fields));
        out.flush();
    }

    static String formatEventLine(Map<String, String> fields) {
        StringBuilder builder = new StringBuilder(EVENT_PREFIX).append('{');
        boolean first = true;
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append('"').append(escapeJson(entry.getKey())).append("\":");
            if (entry.getValue() == null) {
                builder.append("null");
            } else {
                builder.append('"').append(escapeJson(entry.getValue())).append('"');
            }
        }
        return builder.append('}').toString();
    }

    private static String escapeJson(String value) {
        StringBuilder escaped = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\b' -> escaped.append("\\b");
                case '\f' -> escaped.append("\\f");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        escaped.append(String.format("\\u%04x", (int) ch));
                    } else {
                        escaped.append(ch);
                    }
                }
            }
        }
        return escaped.toString();
    }
}
