package com.cmagent.server.runtime;

import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.runtime.ModelCredential;
import com.cmagent.core.runtime.ModelCredentialProvider;
import com.cmagent.core.runtime.ModelCredentialUnavailableException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/** 从租户隔离的模型配置仓储读取密文，并仅在模型调用期间解密 API Key。 */
public final class DatabaseModelCredentialProvider implements ModelCredentialProvider {
    private final ModelConfigRepository repository;
    private final ModelCredentialCipher cipher;

    /**
     * @param repository 模型配置仓储
     * @param cipher      模型凭据编解码器
     */
    public DatabaseModelCredentialProvider(ModelConfigRepository repository, ModelCredentialCipher cipher) {
        this.repository = Objects.requireNonNull(repository, "repository 不能为空");
        this.cipher = Objects.requireNonNull(cipher, "cipher 不能为空");
    }

    @Override
    public ModelCredential resolve(UUID tenantId, UUID modelConfigId) {
        return resolve(tenantId, modelConfigId, null);
    }

    @Override
    public ModelCredential resolve(UUID tenantId, UUID modelConfigId, String expectedFingerprint) {
        try {
            String encryptedApiKey = repository.findEncryptedApiKeyByTenantAndId(tenantId, modelConfigId)
                    .orElseThrow(ModelCredentialUnavailableException::new);
            // 验证后解密同一次查询读出的密文，避免模型快照校验后恰好轮换密钥时使用新凭据。
            if (expectedFingerprint != null && !expectedFingerprint.equals(fingerprint(encryptedApiKey))) {
                throw new ModelCredentialUnavailableException();
            }
            return new ModelCredential(cipher.decrypt(encryptedApiKey));
        } catch (ModelCredentialUnavailableException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ModelCredentialUnavailableException(exception);
        }
    }

    /** 快照与凭据解析共用密文摘要算法，摘要不包含明文密钥。 */
    static String fingerprint(String encryptedApiKey) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(encryptedApiKey.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("模型快照摘要不可用", failure);
        }
    }

    @Override
    public String toString() {
        return "DatabaseModelCredentialProvider";
    }
}
