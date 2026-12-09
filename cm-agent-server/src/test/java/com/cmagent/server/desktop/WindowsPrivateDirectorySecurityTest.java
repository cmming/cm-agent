package com.cmagent.server.desktop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WindowsPrivateDirectorySecurityTest {
    @TempDir
    Path tempDir;

    @Test
    void 生成带受保护DACL与可信主体的SDDL并拒绝非法SID() throws Exception {
        String sddl = WindowsPrivateDirectorySecurity.buildPrivateDirectorySddl("S-1-5-21-100-200-300-1001");
        assertThat(sddl).isEqualTo("D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;FA;;;S-1-5-21-100-200-300-1001)");

        assertThatThrownBy(() -> WindowsPrivateDirectorySecurity.buildPrivateDirectorySddl("invalid-sid"))
                .isInstanceOf(IOException.class);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void 在Windows上能够收紧新建目录权限且不影响当前用户读写() throws Exception {
        Path target = Files.createDirectories(tempDir.resolve("private-state"));

        WindowsPrivateDirectorySecurity.hardenPrivateDirectory(target);

        Path probe = target.resolve("probe.txt");
        Files.writeString(probe, "ok");
        assertThat(Files.readString(probe)).isEqualTo("ok");
    }
}
