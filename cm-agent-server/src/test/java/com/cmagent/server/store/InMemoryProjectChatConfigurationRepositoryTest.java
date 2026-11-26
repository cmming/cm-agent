package com.cmagent.server.store;

import static org.junit.jupiter.api.Assertions.*;

import com.cmagent.core.domain.ProjectChatConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InMemoryProjectChatConfigurationRepositoryTest {
    @Test
    void 按租户来源和精确主体隔离并使用版本防止覆盖() {
        var repository = new InMemoryProjectChatConfigurationRepository();
        var tenant = UUID.randomUUID();
        var project = UUID.randomUUID();
        var kind = ProjectChatConfiguration.ProjectKind.LOCAL;
        var initial = new ProjectChatConfiguration(tenant, "Owner", kind, project, UUID.randomUUID(), 1);
        repository.insert(initial);

        assertTrue(repository.isReferencedByModel(tenant, initial.modelConfigId()));
        assertFalse(repository.isReferencedByModel(UUID.randomUUID(), initial.modelConfigId()));
        assertEquals(initial, repository.find(tenant, "Owner", kind, project).orElseThrow());
        assertTrue(repository.find(tenant, "owner", kind, project).isEmpty());
        assertTrue(repository.find(UUID.randomUUID(), "Owner", kind, project).isEmpty());
        assertTrue(repository.find(tenant, "Owner", ProjectChatConfiguration.ProjectKind.CLIENT, project).isEmpty());
        var changed = new ProjectChatConfiguration(tenant, "Owner", kind, project, UUID.randomUUID(), 2);
        assertTrue(repository.update(changed, 1));
        assertFalse(repository.update(changed, 1));
        assertEquals(changed, repository.find(tenant, "Owner", kind, project).orElseThrow());
        assertThrows(IllegalStateException.class, () -> repository.insert(initial));
    }
}
