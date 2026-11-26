package com.cmagent.persistence;

import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditPageRequest;
import com.cmagent.core.audit.AuditQueryFilter;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 在 PostgreSQL 16 与 MySQL 8.4 双库上验证 P1 会话软删除/检索、审计筛选、运行筛选及 Token 持久化。 */
@Testcontainers
class JdbcP1CapabilitiesTest {

    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000051");
    private static final UUID TENANT_B = UUID.fromString("00000000-0000-0000-0000-000000000052");
    private static final UUID AGENT_A = UUID.fromString("10000000-0000-0000-0000-000000000051");
    private static final UUID AGENT_B = UUID.fromString("10000000-0000-0000-0000-000000000052");

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test
    void postgresql支持P1会话软删除检索与审计运行筛选及Token持久化() {
        verifyP1Capabilities(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @Test
    void mysql支持P1会话软删除检索与审计运行筛选及Token持久化() {
        verifyP1Capabilities(new DriverManagerDataSource(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
    }

    private static void verifyP1Capabilities(DataSource dataSource) {
        CmAgentFlyway.configure(dataSource).cleanDisabled(false).load().clean();
        CmAgentFlyway.configure(dataSource).load().migrate();
        seedTenantsAndAgents(dataSource);

        JdbcClient jdbc = JdbcClient.create(dataSource);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JdbcConversationRepository conversations = new JdbcConversationRepository(jdbc);
        JdbcConversationMessageRepository messages = new JdbcConversationMessageRepository(jdbc, new ObjectMapper(), tx);
        JdbcAuditEventRepository audits = new JdbcAuditEventRepository(jdbc, tx);
        JdbcRunRepository runs = new JdbcRunRepository(jdbc);

        Instant base = Instant.parse("2026-11-25T08:00:00Z");

        // 1. 会话搜索（含特殊通配符 % / _ 转义）+ 软删除 + 跨租户隔离
        Conversation c1 = conversations.save(TENANT_A, new Conversation(
                UUID.randomUUID(), TENANT_A, AGENT_A, "100%_覆盖率巡检", "alice", base, base));
        Conversation c2 = conversations.save(TENANT_A, new Conversation(
                UUID.randomUUID(), TENANT_A, AGENT_A, "普通日常沟通", "alice", base.plusSeconds(10), base.plusSeconds(10)));
        Conversation cOther = conversations.save(TENANT_B, new Conversation(
                UUID.randomUUID(), TENANT_B, AGENT_B, "100%_覆盖率巡检", "alice", base.plusSeconds(20), base.plusSeconds(20)));

        messages.append(TENANT_A, new ConversationMessageDraft(
                UUID.randomUUID(), TENANT_A, c2.id(), MessageRole.USER, "Alice",
                List.of(MessageContentBlock.text("帮我排查 RedisCluster 超时告警")), null, base.plusSeconds(15)));

        // % 与 _ 按字面匹配，不能把 c2 当作通配命中
        assertThat(conversations.searchStandalone(TENANT_A, "alice", "100%_", 20))
                .extracting(Conversation::id)
                .containsExactly(c1.id());
        // 命中消息正文且跨租户不可见
        assertThat(conversations.searchStandalone(TENANT_A, "alice", "rediscluster", 20))
                .extracting(Conversation::id)
                .containsExactly(c2.id());
        assertThat(conversations.searchStandalone(TENANT_B, "alice", "rediscluster", 20)).isEmpty();
        assertThat(conversations.searchStandalone(TENANT_B, "alice", "100%_", 20))
                .extracting(Conversation::id)
                .containsExactly(cOther.id());

        // 软删除 c1 后从查询/列表/搜索消失，但外键关联保持完好
        assertThat(conversations.softDelete(TENANT_A, c1.id(), base.plusSeconds(30))).isTrue();
        assertThat(conversations.softDelete(TENANT_A, c1.id(), base.plusSeconds(31))).isFalse();
        assertThat(conversations.findByTenantAndId(TENANT_A, c1.id())).isEmpty();
        assertThat(conversations.listStandalone(TENANT_A, "alice", new ConversationPageRequest(20, null, null)))
                .extracting(Conversation::id)
                .containsExactly(c2.id());
        assertThat(conversations.searchStandalone(TENANT_A, "alice", "100%_", 20)).isEmpty();

        // 2. 审计多条件筛选与租户隔离
        audits.append(new AuditEvent(UUID.randomUUID(), TENANT_A, "alice", "MODEL_CONFIG_TEST_CONNECTION",
                "MODEL_CONFIG", "cfg-1", "FAILED", "模型服务认证失败 errorId=err-p1-001", base));
        audits.append(new AuditEvent(UUID.randomUUID(), TENANT_A, "bob", "AGENT_RUN",
                "RUN", "run-1", "SUCCEEDED", "Agent 运行完成", base.plusSeconds(60)));
        audits.append(new AuditEvent(UUID.randomUUID(), TENANT_B, "alice", "MODEL_CONFIG_TEST_CONNECTION",
                "MODEL_CONFIG", "cfg-b", "FAILED", "跨租户失败 errorId=err-p1-001", base));

        assertThat(audits.supportsFiltering()).isTrue();
        List<AuditEvent> filteredAudits = audits.listByTenant(
                TENANT_A,
                new AuditPageRequest(20, null, null),
                new AuditQueryFilter("FAILED", "MODEL_CONFIG_TEST_CONNECTION", "alice", "ERR-P1-001",
                        base.minusSeconds(10), base.plusSeconds(10)));
        assertThat(filteredAudits).hasSize(1);
        assertThat(filteredAudits.getFirst().resourceId()).isEqualTo("cfg-1");

        // 3. 运行 Token 用量持久化与条件筛选
        UUID runOkId = UUID.randomUUID();
        UUID runFailId = UUID.randomUUID();
        runs.save(TENANT_A, RunRecord.create(runOkId, TENANT_A, AGENT_A, "alice", "汇总报表", base));
        RunRecord completedOk = runs.complete(TENANT_A, runOkId, RunStatus.SUCCEEDED, "报表已完成", "",
                base.plusSeconds(3), 410, 190, 600);
        assertThat(completedOk.totalTokens()).isEqualTo(600);

        runs.save(TENANT_A, RunRecord.create(runFailId, TENANT_A, AGENT_A, "alice", "调用外部接口", base.plusSeconds(5)));
        runs.complete(TENANT_A, runFailId, RunStatus.FAILED, "", "上游网关超时", base.plusSeconds(8), 95, 0, 95);

        RunRecord reloadedOk = runs.findByTenantAndAgentAndId(TENANT_A, AGENT_A, runOkId).orElseThrow();
        assertThat(reloadedOk.promptTokens()).isEqualTo(410);
        assertThat(reloadedOk.completionTokens()).isEqualTo(190);
        assertThat(reloadedOk.totalTokens()).isEqualTo(600);
        assertThat(reloadedOk.getDurationMillis()).isEqualTo(3000L);

        List<RunRecord> filteredRuns = runs.listVisible(
                TENANT_A, AGENT_A, "alice", new RunPageRequest(20, null, null),
                new RunQueryFilter(RunStatus.FAILED, "网关超时", base, base.plusSeconds(10)));
        assertThat(filteredRuns).extracting(RunRecord::id).containsExactly(runFailId);
    }

    private static void seedTenantsAndAgents(DataSource dataSource) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        Timestamp now = Timestamp.from(Instant.parse("2026-11-25T00:00:00Z"));
        for (UUID[] ids : List.of(new UUID[]{TENANT_A, AGENT_A}, new UUID[]{TENANT_B, AGENT_B})) {
            UUID tenantId = ids[0];
            UUID agentId = ids[1];
            UUID modelId = UUID.randomUUID();
            jdbc.sql("INSERT INTO tenants (id, code, name, enabled, created_at) VALUES (:id, :code, :name, true, :now)")
                    .param("id", tenantId.toString()).param("code", "t-" + tenantId.toString().substring(30))
                    .param("name", "Tenant").param("now", now).update();
            jdbc.sql("""
                    INSERT INTO model_configs (id, tenant_id, provider_type, display_name, base_url, model_name,
                        encrypted_api_key, enabled, created_at)
                    VALUES (:id, :tenantId, 'OPENAI_COMPATIBLE', 'm', 'https://example.invalid', 'm', 'enc', true, :now)
                    """).param("id", modelId.toString()).param("tenantId", tenantId.toString()).param("now", now).update();
            jdbc.sql("""
                    INSERT INTO agent_definitions (id, tenant_id, name, description, system_prompt, model_provider_id,
                        model_name, temperature, max_iterations, enabled, tool_ids_json, created_by, updated_by,
                        created_at, updated_at)
                    VALUES (:id, :tenantId, 'agent', '', 'sys', :modelId, 'm', 0.2, 6, true, '[]', 'alice', 'alice', :now, :now)
                    """).param("id", agentId.toString()).param("tenantId", tenantId.toString())
                    .param("modelId", modelId.toString()).param("now", now).update();
        }
    }
}
