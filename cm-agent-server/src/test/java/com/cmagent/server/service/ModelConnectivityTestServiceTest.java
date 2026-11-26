package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.runtime.ModelCredential;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.ModelCatalogDiscoveryProperties;
import com.cmagent.server.runtime.http.HttpToolUrlPolicy;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModelConnectivityTestServiceTest {

    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID CONFIG_ID = UUID.fromString("00000000-0000-0000-0000-000000000412");
    private static final PrincipalRef PRINCIPAL = new PrincipalRef(
            TENANT_ID, "model-admin", "模型管理员", Set.of("model:write"));

    @Test
    void 草稿连通性测试覆盖成功命中未列出模型未开放目录认证失败与SSRF拒绝且不泄露密钥() {
        ModelConfigRepository repository = mock(ModelConfigRepository.class);
        AuditAppender auditAppender = mock(AuditAppender.class);
        ModelCatalogDiscoveryService service = createService(repository, auditAppender,
                (uri, apiKey, timeout, maxBytes) -> httpResponse(200, """
                        {"data":[{"id":"qwen-plus"},{"id":"qwen-max"}]}
                        """), allowedPolicy());

        ModelCatalogDiscoveryService.ModelConnectivityResult connected = service.testDraft(
                PRINCIPAL, ModelProviderType.OPENAI_COMPATIBLE, "https://models.example.test/v1",
                "qwen-plus", "sk-secret-draft-key", "probe-001");
        assertThat(connected.reachable()).isTrue();
        assertThat(connected.status()).isEqualTo("CONNECTED");
        assertThat(connected.modelCount()).isEqualTo(2);
        assertThat(connected.targetModelFound()).isTrue();
        assertThat(connected.errorId()).isNull();
        assertThat(connected.message()).doesNotContain("sk-secret-draft-key");

        ModelCatalogDiscoveryService.ModelConnectivityResult missingModel = service.testDraft(
                PRINCIPAL, ModelProviderType.OPENAI_COMPATIBLE, "https://models.example.test/v1",
                "qwen-missing", "sk-secret-draft-key", "probe-002");
        assertThat(missingModel.reachable()).isTrue();
        assertThat(missingModel.status()).isEqualTo("MODEL_NOT_IN_CATALOG");
        assertThat(missingModel.targetModelFound()).isFalse();

        ModelCatalogDiscoveryService unsupportedService = createService(repository, auditAppender,
                (uri, apiKey, timeout, maxBytes) -> httpResponse(404, "upstream secret detail"), allowedPolicy());
        ModelCatalogDiscoveryService.ModelConnectivityResult unsupported = unsupportedService.testDraft(
                PRINCIPAL, ModelProviderType.OPENAI_COMPATIBLE, "https://models.example.test/v1",
                "qwen-plus", "sk-secret-draft-key", "probe-003");
        assertThat(unsupported.reachable()).isTrue();
        assertThat(unsupported.status()).isEqualTo("UNSUPPORTED_CATALOG");
        assertThat(unsupported.message()).doesNotContain("upstream secret detail");

        ModelCatalogDiscoveryService authFailService = createService(repository, auditAppender,
                (uri, apiKey, timeout, maxBytes) -> httpResponse(401, "invalid key sk-secret-draft-key"), allowedPolicy());
        ModelCatalogDiscoveryService.ModelConnectivityResult authFailed = authFailService.testDraft(
                PRINCIPAL, ModelProviderType.OPENAI_COMPATIBLE, "https://models.example.test/v1",
                "qwen-plus", "sk-secret-draft-key", "probe-004");
        assertThat(authFailed.reachable()).isFalse();
        assertThat(authFailed.status()).isEqualTo("AUTH_FAILED");
        assertThat(authFailed.errorCode()).isEqualTo(ApiErrorCode.MODEL_DISCOVERY_AUTH_FAILED.name());
        assertThat(authFailed.errorId()).isEqualTo("probe-004");
        assertThat(authFailed.message()).doesNotContain("sk-secret-draft-key", "invalid key");

        HttpToolUrlPolicy rejectingPolicy = mock(HttpToolUrlPolicy.class);
        when(rejectingPolicy.validate(any())).thenThrow(new IllegalArgumentException("禁止访问环回地址"));
        ModelCatalogDiscoveryService.CatalogTransport transport = mock(ModelCatalogDiscoveryService.CatalogTransport.class);
        ModelCatalogDiscoveryService ssrfService = createService(repository, auditAppender, transport, rejectingPolicy);
        ModelCatalogDiscoveryService.ModelConnectivityResult rejected = ssrfService.testDraft(
                PRINCIPAL, ModelProviderType.OPENAI_COMPATIBLE, "http://127.0.0.1:8080/v1",
                "qwen-plus", "sk-secret-draft-key", "probe-005");
        assertThat(rejected.reachable()).isFalse();
        assertThat(rejected.status()).isEqualTo("TARGET_REJECTED");
        assertThat(rejected.errorId()).isEqualTo("probe-005");
        verify(transport, never()).get(any(), anyString(), any(), anyInt());
    }

    @Test
    void 已保存模型连通性测试仅使用持久化地址与密文并隔离跨租户配置() {
        ModelConfigRepository repository = mock(ModelConfigRepository.class);
        AuditAppender auditAppender = mock(AuditAppender.class);
        ModelConfig config = new ModelConfig(CONFIG_ID, TENANT_ID, ModelProviderType.DASHSCOPE_NATIVE,
                "DashScope", "https://models.example.test/api/v1", "qwen-plus", true);
        when(repository.findByTenantAndId(TENANT_ID, CONFIG_ID)).thenReturn(Optional.of(config));

        ModelCatalogDiscoveryService service = new ModelCatalogDiscoveryService(
                repository,
                (tenantId, modelConfigId) -> {
                    assertThat(tenantId).isEqualTo(TENANT_ID);
                    assertThat(modelConfigId).isEqualTo(CONFIG_ID);
                    return new ModelCredential("saved-real-key");
                },
                auditAppender,
                new ModelCatalogDiscoveryProperties(),
                new ObjectMapper(),
                allowedPolicy(),
                (uri, apiKey, timeout, maxBytes) -> {
                    assertThat(uri).isEqualTo(URI.create("https://models.example.test/api/v1/models"));
                    assertThat(apiKey).isEqualTo("saved-real-key");
                    return httpResponse(200, "{\"data\":[{\"id\":\"qwen-plus\"}]}");
                }
        );

        ModelCatalogDiscoveryService.ModelConnectivityResult saved = service.testSaved(PRINCIPAL, CONFIG_ID, "probe-006");
        assertThat(saved.reachable()).isTrue();
        assertThat(saved.status()).isEqualTo("CONNECTED");
        assertThat(saved.targetModelFound()).isTrue();

        UUID otherId = UUID.randomUUID();
        when(repository.findByTenantAndId(TENANT_ID, otherId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.testSaved(PRINCIPAL, otherId, "probe-007"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    private static ModelCatalogDiscoveryService createService(
            ModelConfigRepository repository,
            AuditAppender auditAppender,
            ModelCatalogDiscoveryService.CatalogTransport transport,
            HttpToolUrlPolicy urlPolicy
    ) {
        return new ModelCatalogDiscoveryService(
                repository,
                (tenantId, modelConfigId) -> new ModelCredential("unused"),
                auditAppender,
                new ModelCatalogDiscoveryProperties(),
                new ObjectMapper(),
                urlPolicy,
                transport
        );
    }

    private static HttpToolUrlPolicy allowedPolicy() {
        HttpToolUrlPolicy policy = mock(HttpToolUrlPolicy.class);
        when(policy.validate(any())).thenAnswer(invocation -> invocation.getArgument(0));
        return policy;
    }

    private static ModelCatalogDiscoveryService.CatalogHttpResponse httpResponse(int status, String body) {
        return new ModelCatalogDiscoveryService.CatalogHttpResponse(status, body.getBytes(StandardCharsets.UTF_8));
    }
}
