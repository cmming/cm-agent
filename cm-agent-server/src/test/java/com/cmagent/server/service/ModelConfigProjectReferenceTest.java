package com.cmagent.server.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.runtime.ModelCredentialCipher;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ModelConfigProjectReferenceTest {
    @Test
    void 项目引用模型时拒绝删除并指出处理方向() {
        var repository = mock(ModelConfigRepository.class);
        var service = new ModelConfigCommandService(repository, mock(AuditAppender.class),
                mock(ModelCredentialCipher.class), null);
        var tenant = UUID.randomUUID();
        var model = UUID.randomUUID();
        var principal = new PrincipalRef(tenant, "owner", "用户", Set.of());
        when(repository.findByTenantAndId(tenant, model)).thenReturn(Optional.of(mock(ModelConfig.class)));
        when(repository.isReferencedByProject(tenant, model)).thenReturn(true);
        assertThatThrownBy(() -> service.delete(principal, model)).isInstanceOfSatisfying(
                ResponseStatusException.class, failure -> {
                    assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(failure.getReason()).contains("项目");
                });
        verify(repository, never()).delete(any(), any());
    }
}
