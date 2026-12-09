package com.cmagent.server.desktop;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;

/**
 * 离线单机桌面版私有目录的 Windows 原生 ACL 收紧器。
 *
 * <p>部分 Windows 用户的 {@code %LOCALAPPDATA%} 会从父目录继承第三方或沙箱用户组权限（如
 * {@code CodexSandboxUsers} 或 {@code Users}），导致后端 {@code LocalProjectStateLock} 拒绝
 * 使用新建的状态目录。本类在不放宽后端安全校验、也不调用外部 shell/icacls 的前提下，通过 Win32
 * {@code Advapi32} 原生 SDDL 接口将离线单机专属目录（{@code state} 与 {@code pgdata}）收紧为
 * 受保护 DACL：仅允许当前目录所有者、{@code NT AUTHORITY\SYSTEM}（{@code S-1-5-18}）和
 * {@code BUILTIN\Administrators}（{@code S-1-5-32-544}）完全控制，清除所有继承自父目录的
 * 不可信主体权限。</p>
 */
public final class WindowsPrivateDirectorySecurity {
    private static final int SE_FILE_OBJECT = 1;
    private static final int OWNER_SECURITY_INFORMATION = 0x00000001;
    private static final int DACL_SECURITY_INFORMATION = 0x00000004;
    /** 标记受保护 DACL，阻止父目录重新继承不可信权限。 */
    private static final int PROTECTED_DACL_SECURITY_INFORMATION = 0x80000000;
    private static final int SDDL_REVISION_1 = 1;

    private WindowsPrivateDirectorySecurity() {
    }

    /**
     * 将本机真实目录收紧为仅允许当前所有者、SYSTEM 和 Administrators 访问的受保护私有目录。
     *
     * <p>调用方仅应对桌面应用专属内部目录（{@code state}、{@code pgdata}）调用，不得修改用户项目目录权限。</p>
     *
     * @param directory 已存在的本机真实目录，不能为符号链接或 UNC 路径
     * @throws IOException 路径非法或 Win32 安全接口调用失败时抛出
     */
    public static void hardenPrivateDirectory(Path directory) throws IOException {
        Objects.requireNonNull(directory, "目标目录不能为空");
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            return;
        }
        Path normalized = directory.toAbsolutePath().normalize();
        if (normalized.toString().startsWith("\\\\")
                || !Files.isDirectory(normalized, LinkOption.NOFOLLOW_LINKS)
                || !normalized.equals(normalized.toRealPath())) {
            throw new IOException("只能收紧已存在的本机真实私有目录权限");
        }
        String ownerSid = readOwnerSid(normalized);
        String sddl = buildPrivateDirectorySddl(ownerSid);
        applyProtectedDacl(normalized, sddl);
    }

    static String buildPrivateDirectorySddl(String ownerSid) throws IOException {
        if (ownerSid == null || !ownerSid.matches("S-1-[0-9-]+")) {
            throw new IOException("无法识别目录所有者 SID");
        }
        // D:P 表示受保护 DACL（断开父目录继承）；SY=SYSTEM、BA=BUILTIN\Administrators、ownerSid=当前所有者；
        // OICI 确保子文件与子目录自动继承相同的受控私有权限，FA 表示完全控制。
        return "D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;BA)(A;OICI;FA;;;" + ownerSid + ")";
    }

    private static String readOwnerSid(Path directory) throws IOException {
        PointerByReference ownerRef = new PointerByReference();
        PointerByReference descriptorRef = new PointerByReference();
        int status = NativeApi.ADVAPI.GetNamedSecurityInfoW(
                new WString(directory.toString()),
                SE_FILE_OBJECT,
                OWNER_SECURITY_INFORMATION,
                ownerRef,
                null,
                null,
                null,
                descriptorRef
        );
        Pointer descriptor = descriptorRef.getValue();
        try {
            if (status != 0 || ownerRef.getValue() == null) {
                throw new IOException("读取私有目录所有者失败，错误码：" + status);
            }
            PointerByReference sidTextRef = new PointerByReference();
            boolean converted = NativeApi.ADVAPI.ConvertSidToStringSidW(ownerRef.getValue(), sidTextRef);
            Pointer sidText = sidTextRef.getValue();
            try {
                if (!converted || sidText == null) {
                    throw new IOException("转换私有目录所有者 SID 失败");
                }
                return sidText.getWideString(0);
            } finally {
                if (sidText != null) {
                    NativeApi.KERNEL.LocalFree(sidText);
                }
            }
        } finally {
            if (descriptor != null) {
                NativeApi.KERNEL.LocalFree(descriptor);
            }
        }
    }

    private static void applyProtectedDacl(Path directory, String sddl) throws IOException {
        PointerByReference sdRef = new PointerByReference();
        if (!NativeApi.ADVAPI.ConvertStringSecurityDescriptorToSecurityDescriptorW(
                new WString(sddl), SDDL_REVISION_1, sdRef, null)) {
            throw new IOException("构建私有目录安全描述符失败，错误码：" + Native.getLastError());
        }
        Pointer sd = sdRef.getValue();
        if (sd == null) {
            throw new IOException("构建私有目录安全描述符返回空指针");
        }
        try {
            IntByReference present = new IntByReference();
            PointerByReference daclRef = new PointerByReference();
            IntByReference defaulted = new IntByReference();
            if (!NativeApi.ADVAPI.GetSecurityDescriptorDacl(sd, present, daclRef, defaulted)
                    || present.getValue() == 0
                    || daclRef.getValue() == null) {
                throw new IOException("解析私有目录 DACL 失败");
            }
            int result = NativeApi.ADVAPI.SetNamedSecurityInfoW(
                    new WString(directory.toString()),
                    SE_FILE_OBJECT,
                    DACL_SECURITY_INFORMATION | PROTECTED_DACL_SECURITY_INFORMATION,
                    null,
                    null,
                    daclRef.getValue(),
                    null
            );
            if (result != 0) {
                throw new IOException("收紧私有目录权限失败，错误码：" + result);
            }
        } finally {
            // ConvertStringSecurityDescriptorToSecurityDescriptorW 分配的内存必须由 LocalFree 释放。
            NativeApi.KERNEL.LocalFree(sd);
        }
    }

    /** 仅在 Windows 调用时延迟加载原生库，避免非 Windows 平台初始化失败。 */
    private static final class NativeApi {
        private static final Advapi ADVAPI = Native.load("Advapi32", Advapi.class);
        private static final Kernel KERNEL = Native.load("Kernel32", Kernel.class);
    }

    interface Advapi extends StdCallLibrary {
        int GetNamedSecurityInfoW(WString objectName, int objectType, int securityInfo,
                                  PointerByReference owner, PointerByReference group,
                                  PointerByReference dacl, PointerByReference sacl,
                                  PointerByReference securityDescriptor);

        int SetNamedSecurityInfoW(WString objectName, int objectType, int securityInfo,
                                  Pointer owner, Pointer group, Pointer dacl, Pointer sacl);

        boolean ConvertSidToStringSidW(Pointer sid, PointerByReference stringSid);

        boolean ConvertStringSecurityDescriptorToSecurityDescriptorW(
                WString stringSecurityDescriptor, int revision,
                PointerByReference securityDescriptor, IntByReference securityDescriptorSize);

        boolean GetSecurityDescriptorDacl(Pointer securityDescriptor, IntByReference daclPresent,
                                          PointerByReference dacl, IntByReference daclDefaulted);
    }

    interface Kernel extends StdCallLibrary {
        Pointer LocalFree(Pointer pointer);
    }
}
