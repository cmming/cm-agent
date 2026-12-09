package com.cmagent.server.desktop;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Windows 当前登录用户的通用凭据管理器实现，仅用于离线单机桌面版。
 *
 * <p>使用专属前缀 {@code CM-Agent/Desktop/} 与随机 UUID，与本地设备客户端的
 * {@code CM-Agent/LocalDevice/} 凭据完全隔离，避免误读或覆盖其他组件条目。
 * 秘密通过 JNA 原生内存直接交给 Win32 {@code Advapi32}，写入后立即清零缓冲区，
 * 读取后通过 {@code CredFree} 释放系统内存。</p>
 *
 * <p>安全边界：Windows 通用凭据按当前登录用户隔离，但无法阻止同用户权限下的其他进程访问。</p>
 */
public final class WindowsDesktopCredentialStore implements DesktopCredentialStore {
    static final String PREFIX = "CM-Agent/Desktop/";
    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final int ERROR_NOT_FOUND = 1168;
    /** Microsoft CREDENTIALW 文档规定通用凭据 CredentialBlob 上限为 5 * 512 字节。 */
    private static final int MAX_SECRET_BYTES = 2560;

    private final CredentialApi api;

    /**
     * 创建 Windows 凭据存储；非 Windows 平台拒绝加载系统 DLL。
     *
     * @throws IllegalStateException 在非 Windows 操作系统上构造时抛出
     */
    public WindowsDesktopCredentialStore() {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            throw new IllegalStateException("Windows 桌面凭据存储仅支持 Windows 平台");
        }
        this.api = Native.load("Advapi32", CredentialApi.class);
    }

    WindowsDesktopCredentialStore(CredentialApi api) {
        this.api = Objects.requireNonNull(api, "凭据原生接口不能为空");
    }

    @Override
    public String create(byte[] secret) throws IOException {
        Objects.requireNonNull(secret, "凭据内容不能为空");
        if (secret.length < 1 || secret.length > MAX_SECRET_BYTES) {
            throw new IllegalArgumentException("凭据内容长度超出系统允许范围");
        }
        String reference = PREFIX + UUID.randomUUID();
        // 仅允许由本实现生成的随机引用，不接受外部自定义目标名，防止误覆盖同用户其他软件凭据。
        try (Memory bytes = new Memory(secret.length)) {
            try {
                bytes.write(0, secret, 0, secret.length);
                NativeCredential credential = new NativeCredential();
                credential.Type = CRED_TYPE_GENERIC;
                credential.TargetName = new WString(reference);
                credential.CredentialBlobSize = secret.length;
                credential.CredentialBlob = bytes;
                credential.Persist = CRED_PERSIST_LOCAL_MACHINE;
                credential.UserName = new WString("CM Agent Desktop");
                credential.write();
                if (!api.CredWriteW(credential, 0)) {
                    throw failure("保存", Native.getLastError());
                }
                return reference;
            } finally {
                bytes.clear();
            }
        }
    }

    @Override
    public Optional<byte[]> read(String reference) throws IOException {
        validateReference(reference);
        PointerByReference pointer = new PointerByReference();
        if (!api.CredReadW(new WString(reference), CRED_TYPE_GENERIC, 0, pointer)) {
            int error = Native.getLastError();
            if (error == ERROR_NOT_FOUND) {
                return Optional.empty();
            }
            throw failure("读取", error);
        }
        Pointer nativeValue = pointer.getValue();
        if (nativeValue == null) {
            throw new IOException("系统凭据存储返回空指针");
        }
        try {
            NativeCredential credential = new NativeCredential(nativeValue);
            if (credential.CredentialBlob == null
                    || credential.CredentialBlobSize < 1
                    || credential.CredentialBlobSize > MAX_SECRET_BYTES) {
                throw new IOException("系统凭据内容长度无效");
            }
            return Optional.of(credential.CredentialBlob.getByteArray(0, credential.CredentialBlobSize));
        } finally {
            // CredReadW 返回缓冲区由 Windows 分配，必须交由 CredFree 释放，避免原生内存泄漏。
            api.CredFree(nativeValue);
        }
    }

    @Override
    public boolean delete(String reference) throws IOException {
        validateReference(reference);
        if (api.CredDeleteW(new WString(reference), CRED_TYPE_GENERIC, 0)) {
            return true;
        }
        int error = Native.getLastError();
        if (error == ERROR_NOT_FOUND) {
            return false;
        }
        throw failure("删除", error);
    }

    static void validateReference(String reference) {
        if (reference == null || !reference.startsWith(PREFIX)) {
            throw new IllegalArgumentException("桌面凭据引用前缀无效");
        }
        try {
            String suffix = reference.substring(PREFIX.length());
            if (!UUID.fromString(suffix).toString().equals(suffix)) {
                throw new IllegalArgumentException("桌面凭据引用格式无效");
            }
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("桌面凭据引用格式无效", invalid);
        }
    }

    private static IOException failure(String operation, int errorCode) {
        return new IOException("Windows 桌面凭据" + operation + "失败，系统错误码：" + errorCode);
    }

    /** 仅声明实际使用的 Win32 凭据管理接口，避免暴露无关原生函数。 */
    interface CredentialApi extends StdCallLibrary {
        boolean CredWriteW(NativeCredential credential, int flags);

        boolean CredReadW(WString target, int type, int flags, PointerByReference credential);

        boolean CredDeleteW(WString target, int type, int flags);

        void CredFree(Pointer credential);
    }

    /**
     * Win32 {@code CREDENTIALW} 内存布局，字段顺序严格对应 Microsoft Win32 API 文档。
     */
    @Structure.FieldOrder({
            "Flags", "Type", "TargetName", "Comment", "LastWrittenLow", "LastWrittenHigh",
            "CredentialBlobSize", "CredentialBlob", "Persist", "AttributeCount", "Attributes",
            "TargetAlias", "UserName"
    })
    public static class NativeCredential extends Structure {
        /** 原生标志。 */
        public int Flags;
        /** 凭据类型（通用凭据为 1）。 */
        public int Type;
        /** 凭据唯一目标名称（固定前缀加 UUID）。 */
        public WString TargetName;
        /** 可选备注，本实现不填写。 */
        public Pointer Comment;
        /** FILETIME 低 32 位。 */
        public int LastWrittenLow;
        /** FILETIME 高 32 位。 */
        public int LastWrittenHigh;
        /** 秘密数据字节长度。 */
        public int CredentialBlobSize;
        /** 指向秘密数据的原生缓冲区指针。 */
        public Pointer CredentialBlob;
        /** 持久化范围（当前用户在本机跨会话保存）。 */
        public int Persist;
        /** 扩展属性数量，固定为 0。 */
        public int AttributeCount;
        /** 扩展属性指针，本实现不填写。 */
        public Pointer Attributes;
        /** 目标别名，本实现不填写。 */
        public Pointer TargetAlias;
        /** 便于用户在凭据管理器中识别的用户名标识。 */
        public WString UserName;

        NativeCredential() {
        }

        NativeCredential(Pointer memory) {
            super(memory);
            read();
        }
    }
}
