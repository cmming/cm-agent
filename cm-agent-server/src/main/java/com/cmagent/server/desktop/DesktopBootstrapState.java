package com.cmagent.server.desktop;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Properties;

/**
 * 离线单机桌面版的初始化元数据与凭据加载器。
 *
 * <p>负责把本机节点标识和 4 项凭据引用（非秘密本身）持久化到 {@code desktop-meta.properties}，
 * 并通过 {@link DesktopCredentialStore} 保存与还原真正的数据库密码、JWT 密钥、模型加密主密钥
 * 和初始管理员密码。一旦元数据已存在，若系统凭据库中任意密钥缺失，本类直接失败而不自动重新生成，
 * 防止静默覆盖旧主密钥导致数据库中已加密的模型 API Key 永久无法解密。</p>
 */
public final class DesktopBootstrapState {
    static final String META_FILE_NAME = "desktop-meta.properties";
    static final String DEFAULT_ADMIN_USERNAME = "admin";
    private static final String SCHEMA_VERSION = "1";
    private static final String KEY_SCHEMA_VERSION = "schemaVersion";
    private static final String KEY_NODE_ID = "nodeId";
    private static final String KEY_ADMIN_USERNAME = "adminUsername";
    private static final String KEY_DB_PASSWORD_REF = "dbPasswordRef";
    private static final String KEY_JWT_SECRET_REF = "jwtSecretRef";
    private static final String KEY_MODEL_KEY_REF = "modelEncryptionKeyRef";
    private static final String KEY_ADMIN_PASSWORD_REF = "adminPasswordRef";

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private DesktopBootstrapState() {
    }

    /**
     * 加载现有桌面版元数据与凭据；若尚未初始化则生成全套随机秘密并原子落盘引用文件。
     *
     * @param home  当前用户的桌面数据目录，必须为已创建的本机真实目录
     * @param store 系统凭据存储实现
     * @return 仅驻留内存的完整桌面运行秘密与元数据
     * @throws DesktopBootstrapException 元数据损坏、凭据缺失或凭据存储不可用时抛出
     */
    public static DesktopSecrets loadOrInitialize(Path home, DesktopCredentialStore store)
            throws DesktopBootstrapException {
        Objects.requireNonNull(home, "桌面数据目录不能为空");
        Objects.requireNonNull(store, "凭据存储不能为空");
        Path metaFile = home.resolve(META_FILE_NAME);
        if (Files.exists(metaFile, LinkOption.NOFOLLOW_LINKS)) {
            return loadExisting(metaFile, store);
        }
        return initializeNew(home, metaFile, store);
    }

    private static DesktopSecrets loadExisting(Path metaFile, DesktopCredentialStore store)
            throws DesktopBootstrapException {
        try {
            if (!Files.isRegularFile(metaFile, LinkOption.NOFOLLOW_LINKS)
                    || !metaFile.equals(metaFile.toRealPath())) {
                throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                        "桌面版元数据文件不是受控普通文件，拒绝加载。");
            }
            Properties properties = new Properties();
            try (InputStream input = Files.newInputStream(metaFile)) {
                properties.load(input);
            }
            String version = properties.getProperty(KEY_SCHEMA_VERSION, "").trim();
            if (!SCHEMA_VERSION.equals(version)) {
                throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                        "桌面版元数据版本不受支持，请检查数据目录是否损坏。");
            }
            String nodeId = requireProperty(properties, KEY_NODE_ID);
            if (!nodeId.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) {
                throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                        "桌面版节点标识格式无效，请检查数据目录。");
            }
            String adminUsername = requireProperty(properties, KEY_ADMIN_USERNAME);
            String dbPassword = readSecret(store, requireProperty(properties, KEY_DB_PASSWORD_REF));
            String jwtSecret = readSecret(store, requireProperty(properties, KEY_JWT_SECRET_REF));
            String modelEncryptionKey = readSecret(store, requireProperty(properties, KEY_MODEL_KEY_REF));
            String adminPassword = readSecret(store, requireProperty(properties, KEY_ADMIN_PASSWORD_REF));
            validateLoadedSecrets(dbPassword, jwtSecret, modelEncryptionKey, adminPassword);
            return new DesktopSecrets(nodeId, adminUsername, dbPassword, jwtSecret, modelEncryptionKey, adminPassword);
        } catch (DesktopBootstrapException failure) {
            throw failure;
        } catch (IOException | RuntimeException failure) {
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                    "无法读取桌面版系统凭据。请确认当前登录的 Windows 用户与首次初始化时一致。", failure);
        }
    }

    private static DesktopSecrets initializeNew(Path home, Path metaFile, DesktopCredentialStore store)
            throws DesktopBootstrapException {
        String nodeId = generateNodeId();
        String dbPassword = randomBase64Url(32);
        // 48 字节随机字节经 Base64URL 编码为 64 字节 ASCII，同时满足 HS256/HS384/HS512 最小密钥长度要求。
        String jwtSecret = randomBase64Url(48);
        // ModelCredentialProperties 强制要求标准 Base64 编码的 32 字节（256 位）AES 主密钥。
        String modelEncryptionKey = randomStandardBase64(32);
        String adminPassword = randomBase64Url(24);

        List<String> createdRefs = new ArrayList<>(4);
        Path tempFile = null;
        try {
            String dbRef = saveSecret(store, dbPassword, createdRefs);
            String jwtRef = saveSecret(store, jwtSecret, createdRefs);
            String modelRef = saveSecret(store, modelEncryptionKey, createdRefs);
            String adminRef = saveSecret(store, adminPassword, createdRefs);

            Properties properties = new Properties();
            properties.setProperty(KEY_SCHEMA_VERSION, SCHEMA_VERSION);
            properties.setProperty(KEY_NODE_ID, nodeId);
            properties.setProperty(KEY_ADMIN_USERNAME, DEFAULT_ADMIN_USERNAME);
            properties.setProperty(KEY_DB_PASSWORD_REF, dbRef);
            properties.setProperty(KEY_JWT_SECRET_REF, jwtRef);
            properties.setProperty(KEY_MODEL_KEY_REF, modelRef);
            properties.setProperty(KEY_ADMIN_PASSWORD_REF, adminRef);

            tempFile = Files.createTempFile(home, "desktop-meta-", ".tmp");
            try (OutputStream output = Files.newOutputStream(tempFile)) {
                properties.store(output, "CM Agent Desktop Metadata (contains credential references only)");
            }
            moveAtomically(tempFile, metaFile);
            tempFile = null;
            return new DesktopSecrets(nodeId, DEFAULT_ADMIN_USERNAME, dbPassword, jwtSecret,
                    modelEncryptionKey, adminPassword);
        } catch (IOException | RuntimeException failure) {
            // 任一步骤失败时回滚已写入系统凭据库的条目和临时文件，避免留下孤儿凭据。
            rollbackCredentials(store, createdRefs);
            deleteQuietly(tempFile);
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                    "初始化桌面版系统凭据失败。请检查数据目录权限和 Windows 凭据管理器服务。", failure);
        }
    }

    private static String saveSecret(DesktopCredentialStore store, String secret, List<String> createdRefs)
            throws IOException {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        try {
            String ref = store.create(bytes);
            createdRefs.add(ref);
            return ref;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private static String readSecret(DesktopCredentialStore store, String reference)
            throws IOException, DesktopBootstrapException {
        byte[] bytes = store.read(reference).orElseThrow(() -> new DesktopBootstrapException(
                "PILOT_CREDENTIAL_UNAVAILABLE",
                "Windows 凭据管理器中缺少桌面版密钥，已拒绝启动以防覆盖既有加密数据。"));
        try {
            return new String(bytes, StandardCharsets.UTF_8);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private static void validateLoadedSecrets(String dbPassword, String jwtSecret,
                                              String modelEncryptionKey, String adminPassword)
            throws DesktopBootstrapException {
        if (dbPassword.isBlank()
                || jwtSecret.getBytes(StandardCharsets.UTF_8).length < 32
                || adminPassword.isBlank()) {
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                    "桌面版凭据内容不完整或已损坏。");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(modelEncryptionKey);
            if (decoded.length != 32) {
                throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                        "桌面版模型加密主密钥长度无效。");
            }
            Arrays.fill(decoded, (byte) 0);
        } catch (IllegalArgumentException invalid) {
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                    "桌面版模型加密主密钥格式无效。", invalid);
        }
    }

    private static String requireProperty(Properties properties, String key) throws DesktopBootstrapException {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new DesktopBootstrapException("PILOT_CREDENTIAL_UNAVAILABLE",
                    "桌面版元数据缺少必需字段，请检查数据目录是否完整。");
        }
        return value.trim();
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException fallback) {
            // 部分文件系统或跨挂载场景不支持 ATOMIC_MOVE，回退为普通移动且不覆盖已有文件。
            Files.move(source, target);
        }
    }

    private static void rollbackCredentials(DesktopCredentialStore store, List<String> references) {
        for (String ref : references) {
            try {
                store.delete(ref);
            } catch (IOException | RuntimeException ignored) {
                // 回滚尽最大努力清理，保留原始初始化异常供上层诊断。
            }
        }
    }

    private static void deleteQuietly(Path file) {
        if (file != null) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException ignored) {
                // 保留原始初始化异常，不覆盖失败原因。
            }
        }
    }

    private static String generateNodeId() {
        byte[] bytes = new byte[6];
        SECURE_RANDOM.nextBytes(bytes);
        return "desktop-" + HexFormat.of().formatHex(bytes);
    }

    private static String randomBase64Url(int numBytes) {
        byte[] bytes = new byte[numBytes];
        SECURE_RANDOM.nextBytes(bytes);
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private static String randomStandardBase64(int numBytes) {
        byte[] bytes = new byte[numBytes];
        SECURE_RANDOM.nextBytes(bytes);
        try {
            return Base64.getEncoder().encodeToString(bytes);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * 仅驻留内存的离线单机版运行秘密与元数据；覆写 {@link #toString()} 防止任何日志泄露凭据。
     *
     * @param nodeId             本机项目持久节点标识，符合 {@code LocalProjectProperties} 校验规范
     * @param adminUsername      初始管理员用户名，默认 {@code admin}
     * @param dbPassword         内嵌 PostgreSQL 16 数据库连接密码
     * @param jwtSecret          JWT 签名密钥
     * @param modelEncryptionKey Base64 编码的 256 位 AES 模型凭据加密主密钥
     * @param adminPassword      初始管理员登录密码
     */
    public record DesktopSecrets(
            String nodeId,
            String adminUsername,
            String dbPassword,
            String jwtSecret,
            String modelEncryptionKey,
            String adminPassword
    ) {
        @Override
        public String toString() {
            return "DesktopSecrets[nodeId=" + nodeId + ", adminUsername=" + adminUsername + ", secrets=<已脱敏>]";
        }
    }

    /**
     * 桌面离线版引导或运行初始化异常，携带可与前端对话框及日志文件关联的稳定错误码。
     */
    public static final class DesktopBootstrapException extends Exception {
        private final String errorCode;

        /**
         * 构造包含稳定错误码和可读中文提示的引导异常。
         *
         * @param errorCode 稳定错误码，用于写入 {@code launcher.log}
         * @param message   面向用户的脱敏中文原因
         */
        public DesktopBootstrapException(String errorCode, String message) {
            super(message);
            this.errorCode = Objects.requireNonNull(errorCode, "错误码不能为空");
        }

        /**
         * 构造包含根因的引导异常。
         *
         * @param errorCode 稳定错误码，用于写入 {@code launcher.log}
         * @param message   面向用户的脱敏中文原因
         * @param cause     底层异常（仅用于内存诊断，不得展示给用户）
         */
        public DesktopBootstrapException(String errorCode, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = Objects.requireNonNull(errorCode, "错误码不能为空");
        }

        /**
         * @return 稳定错误码
         */
        public String errorCode() {
            return errorCode;
        }
    }
}
