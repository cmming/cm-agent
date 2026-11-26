package com.cmagent.persistence;

import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.domain.ProjectChatConfiguration.ProjectKind;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class JdbcProjectChatConfigurationRepositoryTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test void postgresql按租户所有者和版本隔离() {
        verify(new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @Test void mysql按租户所有者和版本隔离() {
        verify(new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
    }

    private void verify(DataSource dataSource) {
        CmAgentFlyway.configure(dataSource).load().migrate();
        JdbcClient jdbc = JdbcClient.create(dataSource);
        UUID tenant = UUID.randomUUID();
        UUID otherTenant = UUID.randomUUID();
        UUID model = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        for (UUID id : new UUID[]{tenant, otherTenant}) {
            jdbc.sql("INSERT INTO tenants(id,code,name,enabled,created_at) VALUES (:id,:code,'租户',true,CURRENT_TIMESTAMP)")
                    .param("id", id.toString()).param("code", id.toString()).update();
        }
        jdbc.sql("INSERT INTO model_configs(id,tenant_id,provider_type,display_name,base_url,model_name,encrypted_api_key,enabled,created_at)"
                        + " VALUES (:id,:tenant,'OPENAI_COMPATIBLE','测试','https://example.invalid','test','placeholder',true,CURRENT_TIMESTAMP)")
                .param("id", model.toString()).param("tenant", tenant.toString()).update();
        var repository = new JdbcProjectChatConfigurationRepository(jdbc);
        var initial = new ProjectChatConfiguration(tenant, "Owner", ProjectKind.LOCAL, project, model, 1);
        repository.insert(initial);
        assertThat(repository.find(tenant, "Owner", ProjectKind.LOCAL, project)).contains(initial);
        assertThat(repository.isReferencedByModel(tenant, model)).isTrue();
        assertThat(repository.isReferencedByModel(otherTenant, model)).isFalse();
        assertThat(repository.isReferencedByModel(tenant, UUID.randomUUID())).isFalse();
        assertThat(repository.find(tenant, "owner", ProjectKind.LOCAL, project)).isEmpty();
        assertThat(repository.find(otherTenant, "Owner", ProjectKind.LOCAL, project)).isEmpty();
        assertThat(repository.find(tenant, "Owner", ProjectKind.CLIENT, project)).isEmpty();
        var changed = new ProjectChatConfiguration(tenant, "Owner", ProjectKind.LOCAL, project, model, 2);
        assertThat(repository.update(changed, 1)).isTrue();
        assertThat(repository.update(changed, 1)).isFalse();
        assertThatThrownBy(() -> repository.insert(new ProjectChatConfiguration(otherTenant, "Owner",
                ProjectKind.LOCAL, UUID.randomUUID(), model, 1))).isInstanceOf(DataIntegrityViolationException.class);
    }
}
