package com.cmagent.server.desktop;

import com.cmagent.server.config.ModelCredentialProperties;
import com.cmagent.server.desktop.DesktopBootstrapState.DesktopBootstrapException;
import com.cmagent.server.desktop.DesktopBootstrapState.DesktopSecrets;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DesktopBootstrapStateTest {
    @TempDir
    Path home;

    @Test
    void 首次初始化生成合规密钥且元数据文件不含任何明文秘密() throws Exception {
        InMemoryCredentialStore store = new InMemoryCredentialStore();

        DesktopSecrets created = DesktopBootstrapState.loadOrInitialize(home, store);

        assertThat(created.nodeId()).matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}");
        assertThat(created.adminUsername()).isEqualTo("admin");
        assertThat(created.dbPassword()).isNotBlank();
        assertThat(created.adminPassword()).isNotBlank();
        assertThat(Keys.hmacShaKeyFor(created.jwtSecret().getBytes(StandardCharsets.UTF_8))).isNotNull();

        ModelCredentialProperties modelProps = new ModelCredentialProperties();
        modelProps.setEncryptionKey(created.modelEncryptionKey());
        assertThat(modelProps.resolveSecretKey().getEncoded()).hasSize(32);

        String metaContent = Files.readString(home.resolve(DesktopBootstrapState.META_FILE_NAME));
        assertThat(metaContent)
                .contains("schemaVersion=1", "nodeId=" + created.nodeId(), WindowsDesktopCredentialStore.PREFIX)
                .doesNotContain(created.dbPassword(), created.jwtSecret(),
                        created.modelEncryptionKey(), created.adminPassword());

        assertThat(created.toString())
                .doesNotContain(created.dbPassword(), created.jwtSecret(),
                        created.modelEncryptionKey(), created.adminPassword());

        // 二次加载必须还原完全一致的节点标识和秘密，避免加密数据无法解密。
        DesktopSecrets reloaded = DesktopBootstrapState.loadOrInitialize(home, store);
        assertThat(reloaded).isEqualTo(created);
    }

    @Test
    void 系统凭据缺失时拒绝启动且不静默覆盖既有元数据() throws Exception {
        InMemoryCredentialStore store = new InMemoryCredentialStore();
        DesktopBootstrapState.loadOrInitialize(home, store);
        String originalMeta = Files.readString(home.resolve(DesktopBootstrapState.META_FILE_NAME));

        // 模拟模型主密钥在系统凭据管理器中被误删。
        String firstRef = store.entries.keySet().iterator().next();
        store.delete(firstRef);

        assertThatThrownBy(() -> DesktopBootstrapState.loadOrInitialize(home, store))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_CREDENTIAL_UNAVAILABLE"));
        assertThat(Files.readString(home.resolve(DesktopBootstrapState.META_FILE_NAME))).isEqualTo(originalMeta);
    }

    @Test
    void 凭据写入中途失败时回滚已创建条目并不生成元数据文件() {
        InMemoryCredentialStore store = new InMemoryCredentialStore();
        store.failOnCreateCount = 3;

        assertThatThrownBy(() -> DesktopBootstrapState.loadOrInitialize(home, store))
                .isInstanceOf(DesktopBootstrapException.class)
                .satisfies(ex -> assertThat(((DesktopBootstrapException) ex).errorCode())
                        .isEqualTo("PILOT_CREDENTIAL_UNAVAILABLE"));

        assertThat(store.entries).isEmpty();
        assertThat(home.resolve(DesktopBootstrapState.META_FILE_NAME)).doesNotExist();
    }

    @Test
    void 校验Windows凭据引用必须带固定前缀和标准UUID() {
        String valid = WindowsDesktopCredentialStore.PREFIX + UUID.randomUUID();
        WindowsDesktopCredentialStore.validateReference(valid);

        assertThatThrownBy(() -> WindowsDesktopCredentialStore.validateReference("CM-Agent/LocalDevice/" + UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WindowsDesktopCredentialStore.validateReference(WindowsDesktopCredentialStore.PREFIX + "not-a-uuid"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static final class InMemoryCredentialStore implements DesktopCredentialStore {
        private final Map<String, byte[]> entries = new LinkedHashMap<>();
        private int createCount;
        private int failOnCreateCount = -1;

        @Override
        public String create(byte[] secret) throws IOException {
            createCount++;
            if (createCount == failOnCreateCount) {
                throw new IOException("模拟凭据库写入失败");
            }
            String ref = WindowsDesktopCredentialStore.PREFIX + UUID.randomUUID();
            entries.put(ref, secret.clone());
            return ref;
        }

        @Override
        public Optional<byte[]> read(String reference) {
            byte[] value = entries.get(reference);
            return value == null ? Optional.empty() : Optional.of(value.clone());
        }

        @Override
        public boolean delete(String reference) {
            return entries.remove(reference) != null;
        }
    }
}
