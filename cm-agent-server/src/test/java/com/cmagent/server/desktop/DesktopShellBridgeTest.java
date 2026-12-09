package com.cmagent.server.desktop;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class DesktopShellBridgeTest {

    @Test
    void 输出标准前缀的转义JSON事件行() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DesktopShellBridge bridge = new DesktopShellBridge(new PrintStream(buffer, true, StandardCharsets.UTF_8));

        bridge.emitStage("POSTGRES", "正在启动 \"内嵌\" 数据库\n阶段 1");
        bridge.emitError("PILOT_POSTGRES_MISSING", "err-1", "未找到路径 C:\\pg");

        String text = buffer.toString(StandardCharsets.UTF_8);
        assertThat(text).contains(
                DesktopShellBridge.EVENT_PREFIX + "{\"type\":\"STAGE\",\"stage\":\"POSTGRES\",\"message\":\"正在启动 \\\"内嵌\\\" 数据库\\n阶段 1\"}",
                DesktopShellBridge.EVENT_PREFIX + "{\"type\":\"ERROR\",\"errorCode\":\"PILOT_POSTGRES_MISSING\",\"errorId\":\"err-1\",\"message\":\"未找到路径 C:\\\\pg\"}"
        );
    }

    @Test
    void 监听指令并支持签发登录链接与复制密码以及EOF自动触发优雅停机() throws Exception {
        String commands = String.join("\n",
                DesktopShellBridge.CMD_ISSUE_LOGIN_URL + " /console/v3/settings.html",
                DesktopShellBridge.CMD_COPY_ADMIN_PASSWORD,
                DesktopShellBridge.CMD_SHUTDOWN
        ) + "\n";

        List<String> targets = new ArrayList<>();
        AtomicInteger copyCount = new AtomicInteger();
        CountDownLatch shutdownLatch = new CountDownLatch(1);

        DesktopShellBridge.startCommandListener(
                new ByteArrayInputStream(commands.getBytes(StandardCharsets.UTF_8)),
                shutdownLatch::countDown,
                targets::add,
                copyCount::incrementAndGet
        );

        assertThat(shutdownLatch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(targets).containsExactly("/console/v3/settings.html");
        assertThat(copyCount.get()).isEqualTo(1);

        // 模拟父进程崩溃直接关闭管道（EOF），必须自动触发停机回调防止孤儿进程。
        CountDownLatch eofLatch = new CountDownLatch(1);
        DesktopShellBridge.startCommandListener(
                new ByteArrayInputStream(new byte[0]),
                eofLatch::countDown,
                null,
                null
        );
        assertThat(eofLatch.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
