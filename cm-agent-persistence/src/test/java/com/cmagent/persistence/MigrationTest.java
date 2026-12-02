package com.cmagent.persistence;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class MigrationTest {

    private static final Set<String> REQUIRED_TABLES = Set.of(
            "tenants",
            "users",
            "roles",
            "permissions",
            "user_roles",
            "role_permissions",
            "api_keys",
            "model_configs",
            "agent_definitions",
            "tool_definitions",
            "tool_http_configs",
            "tool_mcp_publications",
            "tool_grants",
            "conversations",
            "messages",
            "runs",
            "tool_calls",
            "audit_events",
            "tool_approval_requests",
            "tool_approval_items",
            "runtime_checkpoints",
            "runtime_execution_modes", "conversation_workspace_bindings", "run_workspace_selections",
            "workspace_imports", "workspace_import_files", "workspace_import_leases",
            "local_project_roots", "local_projects", "local_project_conversations", "local_project_runs", "local_project_operations",
            "local_client_devices", "local_client_challenges", "local_client_run_grants",
            "local_client_pairing_sessions", "local_client_operations",
            "client_projects", "client_project_operations", "client_project_commands",
            "client_project_tasks",
            "client_project_conversations", "client_project_runs", "client_project_run_ownership", "client_project_task_fences",
            "client_project_run_fence_acknowledgements",
            "project_chat_configurations",
            "skill_definitions",
            "skill_versions",
            "skill_resources",
            "agent_skill_bindings",
            "run_skill_snapshots",
            "skill_load_records",
            "skill_dependencies",
            "skill_dependency_mappings",
            "skill_releases",
            "skill_preflight_checks",
            "skill_preflight_items",
            "skill_trials", "skill_sandbox_endpoints", "skill_sandbox_defaults", "skill_artifacts",
            "platform_settings_meta", "platform_setting_overrides"
    );

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test
    /**
     * 验证 {@code migratePostgreSQL} 所描述的业务行为。
     */
    void migratePostgreSQL() {
        verifyUpgradeAndSchema(new DriverManagerDataSource(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()),
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @Test
    /**
     * 验证 {@code migrateMySQL} 所描述的业务行为。
     */
    void migrateMySQL() {
        verifyUpgradeAndSchema(new DriverManagerDataSource(
                        mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()),
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
    }

    private static void verifyUpgradeAndSchema(
            DriverManagerDataSource dataSource, String jdbcUrl, String username, String password) {
        CmAgentFlyway.configure(dataSource).cleanDisabled(false).load().clean();
        int firstStage = CmAgentFlyway.configure(dataSource).target("12").load().migrate().migrationsExecuted;
        seedLegacyRun(dataSource);
        int secondStage = CmAgentFlyway.configure(dataSource).target("16").load().migrate().migrationsExecuted;
        // V16端点没有认证类型字段；升级必须保留原SSH私钥语义，不能隐式切换密码认证。
        JdbcClient.create(dataSource).sql("""
                INSERT INTO skill_sandbox_endpoints
                (id,tenant_id,display_name,backend,connection_mode,host,port,username,enabled,
                 encrypted_credential,credential_version,revision,probe_revision,probe_status,deleted,created_at,updated_at)
                VALUES ('90000000-0000-0000-0000-000000000020','90000000-0000-0000-0000-000000000001',
                '旧SSH端点','docker','SSH','example.invalid',22,'fixture',true,'',0,1,0,'NOT_TESTED',false,:now,:now)
                """).param("now", Timestamp.from(java.time.Instant.now())).update();
        int passwordStage = CmAgentFlyway.configure(dataSource).target("17").load().migrate().migrationsExecuted;

        JdbcClient jdbc = JdbcClient.create(dataSource);
        String existingDescription = jdbc.sql("SELECT description FROM skill_versions WHERE id='90000000-0000-0000-0000-000000000006'")
                .query(String.class).single();
        // 用 DOCX 包的实际描述长度复现旧 schema 的完整性错误；失败语句不会改变历史值。
        assertThatThrownBy(() -> updateLegacyDescription(jdbc, "d".repeat(835)))
                .isInstanceOf(DataIntegrityViolationException.class);
        int descriptionStage = CmAgentFlyway.configure(dataSource).target("19").load().migrate().migrationsExecuted;
        assertThat(descriptionStage).isEqualTo(2);
        assertThat(jdbc.sql("SELECT description FROM skill_versions WHERE id='90000000-0000-0000-0000-000000000006'")
                .query(String.class).single()).isEqualTo(existingDescription);
        String boundaryDescription = "中".repeat(1023) + "😀";
        updateLegacyDescription(jdbc, boundaryDescription);
        assertThat(jdbc.sql("SELECT description FROM skill_versions WHERE id='90000000-0000-0000-0000-000000000006'")
                .query(String.class).single()).isEqualTo(boundaryDescription);
        updateLegacyDescription(jdbc, existingDescription);
        int checkpointStage = CmAgentFlyway.configure(dataSource).target("22").load().migrate().migrationsExecuted;
        assertThat(checkpointStage).isEqualTo(3);
        // 从已发布 V22 无损升级，旧选择仍能读取；V23 不能通过修改旧脚本绕过真实升级。
        verifyWorkspaceSelectionContract(dataSource, jdbc);
        int importStage = CmAgentFlyway.configure(dataSource).target("23").load().migrate().migrationsExecuted;
        assertThat(importStage).isEqualTo(1);
        int requestStage = CmAgentFlyway.configure(dataSource).target("24").load().migrate().migrationsExecuted;
        assertThat(requestStage).isEqualTo(1);
        int witnessStage=CmAgentFlyway.configure(dataSource).target("25").load().migrate().migrationsExecuted;
        assertThat(witnessStage).isEqualTo(1);
        int projectStage=CmAgentFlyway.configure(dataSource).target("26").load().migrate().migrationsExecuted;
        assertThat(projectStage).isEqualTo(1);
        int localClientStage=CmAgentFlyway.configure(dataSource).target("27").load().migrate().migrationsExecuted;
        assertThat(localClientStage).isEqualTo(1);
        int clientProjectStage = CmAgentFlyway.configure(dataSource).target("31").load().migrate().migrationsExecuted;
        assertThat(clientProjectStage).isEqualTo(4);
        int projectChatStage = CmAgentFlyway.configure(dataSource).target("34").load().migrate().migrationsExecuted;
        assertThat(projectChatStage).isEqualTo(3);
        int p1Stage = CmAgentFlyway.configure(dataSource).target("35").load().migrate().migrationsExecuted;
        assertThat(p1Stage).isEqualTo(1);
        int settingsStage = CmAgentFlyway.configure(dataSource).target("36").load().migrate().migrationsExecuted;
        assertThat(settingsStage).isEqualTo(1);
        int workspaceImportLimitStage = CmAgentFlyway.configure(dataSource).load().migrate().migrationsExecuted;
        assertThat(workspaceImportLimitStage).isEqualTo(1);

        // 升级前的 Agent 运行保留历史身份，项目来源只用于升级后显式创建的会话与 Run。
        assertThat(jdbc.sql("SELECT agent_id, source_kind, project_id FROM runs WHERE id=:id")
                .param("id", "90000000-0000-0000-0000-000000000004")
                .query((row, index) -> java.util.Arrays.asList(
                        row.getString("agent_id"), row.getString("source_kind"), row.getString("project_id")))
                .single()).containsExactly("90000000-0000-0000-0000-000000000003", "AGENT", null);

        assertThat(firstStage).isEqualTo(12);
        assertThat(secondStage).isEqualTo(4);
        assertThat(passwordStage).isEqualTo(1);
        assertThat(JdbcClient.create(dataSource).sql("SELECT ssh_auth_type FROM skill_sandbox_endpoints WHERE id='90000000-0000-0000-0000-000000000020'")
                .query(String.class).single()).isEqualTo("KEY");
        assertSchemaContract(firstStage + secondStage + passwordStage + descriptionStage + checkpointStage + importStage + requestStage + witnessStage + projectStage + localClientStage + clientProjectStage + projectChatStage + p1Stage + settingsStage + workspaceImportLimitStage,
                jdbcUrl, username, password);
        assertThat(JdbcClient.create(dataSource).sql("""
                        SELECT skills_json FROM run_skill_snapshots
                        WHERE tenant_id = '90000000-0000-0000-0000-000000000001'
                          AND run_id = '90000000-0000-0000-0000-000000000004'
                        """).query(String.class).single())
                .contains("90000000-0000-0000-0000-000000000005");

        verifySkillReleaseMigration(JdbcClient.create(dataSource));
        verifyExecutionModeContract(dataSource, jdbc);
        verifyWorkspaceSelectionContract(dataSource, jdbc);
        verifyExpandedWorkspaceImportLimitConstraints(jdbc);
    }

    /** 双库验证 V37 将本机导入硬上限放宽至 16 文件（ordinal 0..15）、单文件 256 KiB、单批 512 KiB，超界仍由 CHECK 拒绝。 */
    private static void verifyExpandedWorkspaceImportLimitConstraints(JdbcClient jdbc) {
        String tenantId = "90000000-0000-0000-0000-000000000001";
        String agentId = "90000000-0000-0000-0000-000000000003";
        String importId = UUID.randomUUID().toString();
        Timestamp now = Timestamp.from(java.time.Instant.now());
        Timestamp expiresAt = Timestamp.from(java.time.Instant.now().plusSeconds(3600));

        // 512 KiB 累计字节与 ordinal=15、256 KiB 单文件应被 V37 CHECK 约束放行。
        jdbc.sql("""
                INSERT INTO workspace_imports (id, tenant_id, principal_id, agent_id, display_name, manifest_digest,
                    state, version, total_bytes, created_at, expires_at, reclaimed)
                VALUES (:id, :tenantId, 'tester', :agentId, '大文档批次', :digest, 'DRAFT', 1, 524288, :now, :expiresAt, false)
                """).param("id", importId).param("tenantId", tenantId).param("agentId", agentId)
                .param("digest", "b".repeat(64)).param("now", now).param("expiresAt", expiresAt).update();
        jdbc.sql("""
                INSERT INTO workspace_import_files (tenant_id, import_id, file_id, ordinal, relative_path, size_bytes, sha256, uploaded)
                VALUES (:tenantId, :importId, :fileId, 15, 'large.md', 262144, :sha256, false)
                """).param("tenantId", tenantId).param("importId", importId).param("fileId", UUID.randomUUID().toString())
                .param("sha256", "c".repeat(64)).update();

        // 超过新硬上限 1 字节或第 17 个文件（ordinal=16）必须触发 V37 命名 CHECK 约束失败；
        // PostgreSQL 返回 23514（DataIntegrityViolationException），MySQL 8.4 返回 HY000/3819（UncategorizedSQLException），均属 DataAccessException。
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO workspace_imports (id, tenant_id, principal_id, agent_id, display_name, manifest_digest,
                    state, version, total_bytes, created_at, expires_at, reclaimed)
                VALUES (:id, :tenantId, 'tester', :agentId, '超限批次', :digest, 'DRAFT', 1, 524289, :now, :expiresAt, false)
                """).param("id", UUID.randomUUID().toString()).param("tenantId", tenantId).param("agentId", agentId)
                .param("digest", "d".repeat(64)).param("now", now).param("expiresAt", expiresAt).update())
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasMessageContaining("chk_workspace_imports_version_total_bytes");
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO workspace_import_files (tenant_id, import_id, file_id, ordinal, relative_path, size_bytes, sha256, uploaded)
                VALUES (:tenantId, :importId, :fileId, 16, 'too-many.md', 1, :sha256, false)
                """).param("tenantId", tenantId).param("importId", importId).param("fileId", UUID.randomUUID().toString())
                .param("sha256", "e".repeat(64)).update())
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasMessageContaining("chk_workspace_import_files_ordinal_size_bytes");
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO workspace_import_files (tenant_id, import_id, file_id, ordinal, relative_path, size_bytes, sha256, uploaded)
                VALUES (:tenantId, :importId, :fileId, 1, 'too-big.md', 262145, :sha256, false)
                """).param("tenantId", tenantId).param("importId", importId).param("fileId", UUID.randomUUID().toString())
                .param("sha256", "f".repeat(64)).update())
                .isInstanceOf(org.springframework.dao.DataAccessException.class)
                .hasMessageContaining("chk_workspace_import_files_ordinal_size_bytes");

        jdbc.sql("DELETE FROM workspace_import_files WHERE tenant_id = :tenantId AND import_id = :importId")
                .param("tenantId", tenantId).param("importId", importId).update();
        jdbc.sql("DELETE FROM workspace_imports WHERE tenant_id = :tenantId AND id = :importId")
                .param("tenantId", tenantId).param("importId", importId).update();
    }

    /** 双库验证选择重建、跨租户/Agent 隔离、CAS 冲突以及运行选择不可覆盖。 */
    private static void verifyWorkspaceSelectionContract(DriverManagerDataSource dataSource, JdbcClient jdbc) {
        var rows = new JdbcWorkspaceSelectionRepository(jdbc);
        var tenant = UUID.randomUUID(); var agent = UUID.randomUUID(); var id = UUID.randomUUID(); var now = java.time.Instant.now();
        var selection = new com.cmagent.core.domain.WorkspaceSelection(com.cmagent.core.domain.WorkspaceSelection.Mode.SELECTED, UUID.randomUUID());
        var original = new com.cmagent.core.domain.WorkspaceBinding(tenant,agent,id,selection,"a".repeat(64),"甲目录","reference-a",1,"owner",now,now);
        assertThat(rows.saveConversation(original,0)).isTrue();
        // 重建仓储模拟无进程内缓存的新读取者，仍从数据库恢复版本和逻辑目录身份。
        var restarted = new JdbcWorkspaceSelectionRepository(JdbcClient.create(dataSource));
        assertThat(restarted.conversation(tenant,agent,id).orElseThrow().selection()).isEqualTo(selection);
        assertThat(rows.conversation(UUID.randomUUID(),agent,id)).isEmpty();
        assertThat(rows.conversation(tenant,UUID.randomUUID(),id)).isEmpty();
        assertThat(rows.saveConversation(original,0)).isFalse();
        var next = new com.cmagent.core.domain.WorkspaceBinding(tenant,agent,id,
                new com.cmagent.core.domain.WorkspaceSelection(com.cmagent.core.domain.WorkspaceSelection.Mode.NONE,null),
                "","不使用工作区","",2,"owner",now,now.plusSeconds(1));
        var transactions = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var results = pool.invokeAll(java.util.List.<java.util.concurrent.Callable<Boolean>>of(
                    () -> transactions.execute(status -> rows.saveConversation(next,1)),
                    () -> transactions.execute(status -> rows.saveConversation(next,1))));
            assertThat(results.stream().filter(result -> { try { return result.get(); } catch (Exception failure) { throw new IllegalStateException(failure); } }).count()).isEqualTo(1);
        } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new IllegalStateException(failure); }
        finally { pool.shutdownNow(); }
        rows.saveRun(original);
        assertThatThrownBy(() -> rows.saveRun(original)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(restarted.run(tenant,agent,id).orElseThrow().selection()).isEqualTo(selection);
        assertThat(rows.run(UUID.randomUUID(),agent,id)).isEmpty();
        rows.abandonConversation(original);
        assertThat(rows.conversation(tenant,agent,id).orElseThrow().version()).isEqualTo(2);
    }

    /** 两种数据库均验证系统模式、排空拒绝、同模式重启和行锁下的并发切换。 */
    private static void verifyExecutionModeContract(DriverManagerDataSource dataSource, JdbcClient jdbc) {
        var transactions = new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        var modes = new JdbcRuntimeExecutionModeRepository(jdbc, transactions);
        var restarted = new JdbcRuntimeExecutionModeRepository(jdbc, transactions);
        assertThat(modes.currentMode()).isEqualTo("react");
        modes.activate("react"); // 同模式重启必须允许恢复尚未完成的历史运行。
        assertThatThrownBy(() -> modes.activate("unknown")).isInstanceOf(IllegalArgumentException.class);
        for (String status : List.of("RUNNING", "WAITING_APPROVAL", "CANCELLING", "UNKNOWN")) {
            jdbc.sql("UPDATE runs SET status=:status WHERE id='90000000-0000-0000-0000-000000000004'")
                    .param("status", status).update();
            assertThatThrownBy(() -> modes.activate("harness")).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("必须排空");
            assertThat(modes.currentMode()).isEqualTo("react");
        }
        jdbc.sql("UPDATE runs SET status='SUCCEEDED' WHERE id='90000000-0000-0000-0000-000000000004'").update();
        jdbc.sql("""
                INSERT INTO skill_trials (run_id,tenant_id,skill_id,version_id,agent_id,mapping_revision,
                    status,qualifies_release,created_by,created_at,updated_at)
                VALUES ('90000000-0000-0000-0000-000000000004','90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000005','90000000-0000-0000-0000-000000000006',
                    '90000000-0000-0000-0000-000000000003',1,'WAITING_APPROVAL',false,'tester',:now,:now)
                """).param("now", Timestamp.from(java.time.Instant.now())).update();
        // 即使关联 Run 已终态，孤立的非终态 TEST 仍须阻塞，不能依赖联表遗漏它。
        assertThatThrownBy(() -> modes.activate("harness")).isInstanceOf(IllegalStateException.class);
        jdbc.sql("UPDATE skill_trials SET status='PASSED' WHERE run_id='90000000-0000-0000-0000-000000000004'").update();
        var checkpoints = new JdbcRuntimeCheckpointRepository(jdbc);
        var now = java.time.Instant.parse("2020-01-01T00:00:00Z");
        var checkpoint = new com.cmagent.core.domain.RuntimeCheckpoint(UUID.randomUUID(),
                UUID.fromString("90000000-0000-0000-0000-000000000001"), "tester", "orphan-session",
                "state", "fixture", false, "合成密文", now, now, now);
        checkpoints.save(checkpoint);
        // 过期和不关联活跃 Run 的检查点也不能被模式切换静默删除。
        assertThatThrownBy(() -> modes.activate("harness")).isInstanceOf(IllegalStateException.class);
        checkpoints.deleteSession(checkpoint.tenantId(), checkpoint.userId(), checkpoint.sessionId());
        modes.activate("harness");
        assertThat(restarted.currentMode()).isEqualTo("harness");
        assertThat(jdbc.sql("UPDATE runs SET status='WAITING_APPROVAL' WHERE id='90000000-0000-0000-0000-000000000004'")
                .update()).isEqualTo(1);
        restarted.activate("harness");
        assertThatThrownBy(() -> modes.activate("react")).isInstanceOf(IllegalStateException.class);
        jdbc.sql("UPDATE runs SET status='SUCCEEDED' WHERE id='90000000-0000-0000-0000-000000000004'").update();
        modes.activate("react");

        // 模拟另一个实例持有模式行锁并提交阻塞状态：等待者必须锁后重新读排空状态。
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var attempting = new java.util.concurrent.CountDownLatch(1);
            var future = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
            transactions.executeWithoutResult(tx -> {
                jdbc.sql("SELECT execution_mode FROM runtime_execution_modes WHERE id=1 FOR UPDATE").query(String.class).single();
                future.set(pool.submit(() -> { attempting.countDown(); restarted.activate("harness"); }));
                try {
                    assertThat(attempting.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
                assertThatThrownBy(() -> future.get().get(200, java.util.concurrent.TimeUnit.MILLISECONDS))
                        .isInstanceOf(java.util.concurrent.TimeoutException.class);
                checkpoints.save(checkpoint);
            });
            assertThatThrownBy(() -> future.get().get(10, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class).hasCauseInstanceOf(IllegalStateException.class);
            assertThat(modes.currentMode()).isEqualTo("react");
            checkpoints.deleteSession(checkpoint.tenantId(), checkpoint.userId(), checkpoint.sessionId());
        }
    }

    private static void updateLegacyDescription(JdbcClient jdbc, String description) {
        jdbc.sql("UPDATE skill_versions SET description=:description WHERE id='90000000-0000-0000-0000-000000000006'")
                .param("description", description).update();
    }

    @Test
    void legacySkillDependenciesMustBeExplicitAndValid() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        verifyInvalidLegacyDependencyColumns(dataSource);
    }

    private static void verifyInvalidLegacyDependencyColumns(DriverManagerDataSource dataSource) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        CmAgentFlyway.configure(dataSource).cleanDisabled(false).load().clean();
        CmAgentFlyway.configure(dataSource).target("12").load().migrate();
        seedLegacyRun(dataSource);
        jdbc.sql("""
                UPDATE skill_versions SET metadata_json = '{"dependencies":{"tools":[{"key":"Search!","last":true}]}}'
                WHERE id = '90000000-0000-0000-0000-000000000006'
                """).update();
        assertThatThrownBy(() -> CmAgentFlyway.configure(dataSource).load().migrate())
                .isInstanceOf(org.flywaydb.core.api.FlywayException.class);
        CmAgentFlyway.configure(dataSource).cleanDisabled(false).load().clean();
    }

    private static void verifySkillReleaseMigration(JdbcClient jdbc) {
        UUID tenantId = UUID.fromString("90000000-0000-0000-0000-000000000001");
        UUID skillId = UUID.fromString("90000000-0000-0000-0000-000000000005");
        UUID publishedVersion = UUID.fromString("90000000-0000-0000-0000-000000000006");
        UUID bindingId = UUID.fromString("90000000-0000-0000-0000-000000000008");
        UUID runId = UUID.fromString("90000000-0000-0000-0000-000000000004");
        UUID approvalId = UUID.fromString("90000000-0000-0000-0000-000000000011");

        assertThat(jdbc.sql("""
                SELECT published_version_id FROM skill_definitions WHERE id = ?
                """).param(skillId.toString()).query(String.class).single())
                .isEqualTo(publishedVersion.toString());
        assertThat(jdbc.sql("""
                SELECT resolution_mode FROM agent_skill_bindings WHERE id = ?
                """).param(bindingId.toString()).query(String.class).single())
                .isEqualTo("FOLLOW_PUBLISHED");
        assertThat(jdbc.sql("""
                SELECT run_kind FROM runs WHERE id = ?
                """).param(runId.toString()).query(String.class).single())
                .isEqualTo("NORMAL");
        assertThat(jdbc.sql("""
                SELECT approval_scope FROM tool_approval_requests WHERE id = ?
                """).param(approvalId.toString()).query(String.class).single())
                .isEqualTo("CONVERSATION");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM skill_releases
                WHERE tenant_id = ? AND skill_id = ? AND action = 'BASELINE'
                """).param(tenantId.toString()).param(skillId.toString())
                .query(Long.class).single()).isEqualTo(1L);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM skill_releases
                WHERE tenant_id = ? AND skill_id = ? AND id = ? AND release_no = 1
                """).param(tenantId.toString()).param(skillId.toString())
                .param(skillId.toString()).query(Long.class).single()).isEqualTo(1L);
    }

    private static void seedLegacyRun(DriverManagerDataSource dataSource) {
        JdbcClient jdbc = JdbcClient.create(dataSource);
        Timestamp now = Timestamp.from(java.time.Instant.parse("2026-09-21T00:00:00Z"));
        jdbc.sql("""
                INSERT INTO tenants (id, code, name, enabled, created_at)
                VALUES ('90000000-0000-0000-0000-000000000001', 'legacy-skill', 'legacy-skill', true, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO model_configs (id, tenant_id, provider_type, display_name, base_url, model_name,
                    encrypted_api_key, enabled, created_at)
                VALUES ('90000000-0000-0000-0000-000000000002',
                    '90000000-0000-0000-0000-000000000001', 'OPENAI_COMPATIBLE', 'legacy',
                    'https://example.invalid', 'legacy', 'not-configured', true, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO agent_definitions (id, tenant_id, name, description, system_prompt, model_provider_id,
                    model_name, temperature, max_iterations, enabled, tool_ids_json, created_by, updated_by,
                    created_at, updated_at)
                VALUES ('90000000-0000-0000-0000-000000000003',
                    '90000000-0000-0000-0000-000000000001', 'legacy-agent', '', 'test',
                    '90000000-0000-0000-0000-000000000002', 'legacy', 0.2, 6, true, '[]',
                    'tester', 'tester', :now, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO runs (id, tenant_id, agent_id, principal_id, status, input_text,
                    output_text, error_message, started_at, finished_at)
                VALUES ('90000000-0000-0000-0000-000000000004',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000003', 'tester', 'RUNNING', 'legacy',
                    NULL, NULL, :now, NULL)
                """).param("now", now).update();
        insertLegacySkillData(jdbc, now);
    }

    /**
     * 验证 {@code assertSchemaContract} 所描述的业务行为。
     *
     * @param migrationsExecuted 测试辅助方法使用的 migrationsExecuted 参数
     * @param jdbcUrl 测试辅助方法使用的 jdbcUrl 参数
     * @param username 测试辅助方法使用的 username 参数
     * @param password 测试辅助方法使用的 password 参数
     */
    private static void insertLegacySkillData(JdbcClient jdbc, Timestamp now) {
        jdbc.sql("""
                INSERT INTO tool_definitions (id, tenant_id, name, description, type, input_schema, risk_level,
                    enabled, endpoint, created_by, updated_by, created_at, updated_at)
                VALUES ('90000000-0000-0000-0000-000000000010',
                    '90000000-0000-0000-0000-000000000001', 'legacy_tool', '', 'LOCAL', '{}', 'HIGH',
                    true, '', 'tester', 'tester', :now, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO skill_definitions (id, tenant_id, name, current_version_id, enabled, access_epoch,
                    created_by, updated_by, created_at, updated_at)
                VALUES ('90000000-0000-0000-0000-000000000005',
                    '90000000-0000-0000-0000-000000000001', 'legacy-skill',
                    '90000000-0000-0000-0000-000000000006', true, 0,
                    'tester', 'tester', :now, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO skill_versions (id, tenant_id, skill_id, version_no, description, metadata_json,
                    skill_content, sha256, created_by, created_at)
                VALUES ('90000000-0000-0000-0000-000000000006',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000005', 1, '旧技能',
                    '{"description":"旧技能","dependencies":{"tools":[{"key":"legacy-tool","required":true}]}}',
                    '旧正文',
                    'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                    'tester', :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO skill_versions (id, tenant_id, skill_id, version_no, description, metadata_json,
                    skill_content, sha256, created_by, created_at)
                VALUES ('90000000-0000-0000-0000-000000000007',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000005', 2, '候选技能',
                    '{"description":"候选技能"}', '候选正文',
                    'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
                    'tester', :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO agent_skill_bindings (id, tenant_id, agent_id, skill_id, bound_by, created_at)
                VALUES ('90000000-0000-0000-0000-000000000008',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000003',
                    '90000000-0000-0000-0000-000000000005', 'tester', :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO conversations (id, tenant_id, agent_id, title, created_by, created_at, updated_at)
                VALUES ('90000000-0000-0000-0000-000000000009',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000003', '旧会话', 'tester', :now, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO tool_approval_requests (
                    id, tenant_id, agent_id, conversation_id, run_id, requested_by,
                    requested_by_display_name, status, expires_at, version_no, checkpoint_ref,
                    created_at, updated_at)
                VALUES ('90000000-0000-0000-0000-000000000011',
                    '90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000003',
                    '90000000-0000-0000-0000-000000000009',
                    '90000000-0000-0000-0000-000000000004', 'tester', '测试', 'PENDING',
                    :now, 0, 'checkpoint-legacy', :now, :now)
                """).param("now", now).update();
        jdbc.sql("""
                INSERT INTO run_skill_snapshots (tenant_id, run_id, agent_id, format_version, skills_json, created_at)
                VALUES ('90000000-0000-0000-0000-000000000001',
                    '90000000-0000-0000-0000-000000000004',
                    '90000000-0000-0000-0000-000000000003', 1,
                    '[{"skillId":"90000000-0000-0000-0000-000000000005","versionId":"90000000-0000-0000-0000-000000000006","bindingId":"90000000-0000-0000-0000-000000000008","accessEpoch":0}]',
                    :now)
                """).param("now", now).update();
    }

    private static void assertSchemaContract(int migrationsExecuted, String jdbcUrl, String username, String password) {
        assertThat(migrationsExecuted).isEqualTo(37);

        try (Connection connection = DriverManager.getConnection(jdbcUrl, username, password)) {
            assertThat(tableNames(connection)).containsAll(REQUIRED_TABLES);
            for (String tableName : REQUIRED_TABLES) {
                assertThat(tableComment(connection, tableName))
                        .as("表 %s 应具有数据库注释", tableName)
                        .isNotBlank();
                assertThat(columnComments(connection, tableName))
                        .as("表 %s 应包含字段", tableName)
                        .isNotEmpty()
                        .allSatisfy((columnName, comment) -> assertThat(comment)
                                .as("字段 %s.%s 应具有数据库注释", tableName, columnName)
                                .isNotBlank());
            }
            assertThat(indexNames(connection, "agent_definitions")).contains("idx_agent_definitions_tenant");
            try (ResultSet column = connection.getMetaData().getColumns(null, null, "skill_versions", "description")) {
                assertThat(column.next()).isTrue();
                assertThat(column.getInt("COLUMN_SIZE")).isEqualTo(1024);
                assertThat(column.getString("REMARKS")).contains("1024", "Unicode");
            }
            assertThat(columnComments(connection, "skill_load_records").get("status"))
                    .contains("沙箱资源准备", "不代表交付模型或脚本成功");
            assertThat(columnComments(connection, "runs").get("workspace_protocol"))
                    .contains("五", "已配对设备项目");
            assertThat(columnComments(connection, "conversations").get("workspace_protocol"))
                    .contains("五", "已配对设备项目");
            assertThat(columnComments(connection, "workspace_imports").get("total_bytes"))
                    .contains("512KiB");
            assertThat(columnComments(connection, "workspace_import_files").get("ordinal"))
                    .contains("0至15");
            assertThat(columnComments(connection, "workspace_import_files").get("size_bytes"))
                    .contains("256KiB");
            assertThat(indexNames(connection, "tool_definitions")).contains("idx_tool_definitions_tenant");
            assertThat(indexNames(connection, "tool_definitions")).contains("ux_tool_definitions_tenant_name");
            assertThat(indexNames(connection, "tool_definitions")).contains("idx_tool_definitions_tenant_deleted");
            assertThat(indexNames(connection, "tool_grants")).contains("idx_tool_grants_tenant_agent");
            assertThat(indexNames(connection, "runs")).contains("idx_runs_tenant_agent");
            assertThat(indexNames(connection, "runs")).contains("idx_runs_tenant_agent_started", "idx_runs_tenant_agent_status_started");
            assertThat(indexNames(connection, "tool_calls")).contains("idx_tool_calls_tenant_run");
            assertThat(indexNames(connection, "tool_calls")).contains("idx_tool_calls_tenant_run_created_at");
            assertThat(indexNames(connection, "audit_events")).contains("idx_audit_events_tenant_time");
            assertThat(indexNames(connection, "audit_events")).contains("idx_audit_events_tenant_time_id", "idx_audit_events_tenant_status_time");
            assertThat(indexNames(connection, "conversations")).contains("idx_conversations_tenant_agent_updated", "idx_conversations_tenant_deleted_updated");
            assertThat(indexNames(connection, "messages")).contains(
                    "ux_messages_tenant_conversation_sequence", "idx_messages_tenant_run");
            assertThat(indexNames(connection, "tool_approval_requests")).contains(
                    "idx_tool_approvals_pending", "idx_tool_approvals_run", "idx_approval_expiry_scan");
            assertThat(indexColumns(connection, "tool_approval_requests", "idx_approval_expiry_scan"))
                    .containsExactly("status", "expires_at", "id");
            assertThat(indexNames(connection, "tool_approval_items")).contains("ux_tool_approval_items_call");
            assertThat(indexNames(connection, "runtime_checkpoints")).contains(
                    "ux_runtime_checkpoints_slot", "idx_runtime_checkpoints_expiry");
            assertThat(indexNames(connection, "skill_definitions")).contains(
                    "ux_skill_definitions_tenant_name", "idx_skill_definitions_tenant_updated");
            assertThat(indexNames(connection, "skill_versions")).contains(
                    "ux_skill_versions_tenant_number", "ux_skill_versions_tenant_identity");
            assertThat(indexNames(connection, "skill_resources")).contains("ux_skill_resources_tenant_path");
            assertThat(indexNames(connection, "agent_skill_bindings")).contains(
                    "ux_agent_skill_bindings_tenant_agent_skill", "idx_agent_skill_bindings_tenant_skill");
            assertThat(indexNames(connection, "run_skill_snapshots")).contains("ux_run_skill_snapshots_tenant_run");
            assertThat(indexNames(connection, "skill_load_records")).contains(
                    "ux_skill_load_records_tenant_call", "idx_skill_load_records_tenant_run_time");
            assertThat(indexNames(connection, "skill_versions")).contains("ux_skill_versions_tenant_number");
            assertThat(indexNames(connection, "skill_dependencies")).contains("ux_skill_dependencies_version_key");
            assertThat(indexNames(connection, "skill_releases")).contains("ux_skill_releases_tenant_release_no");
            assertThat(indexNames(connection, "skill_preflight_checks")).contains("ux_skill_preflight_checks_tenant_id");
            assertThat(indexNames(connection, "skill_preflight_items")).contains("ux_skill_preflight_items_tenant_check");
            assertThat(indexNames(connection, "skill_trials")).contains("ux_skill_trials_tenant_run");
            assertThat(indexColumns(connection, "runs", "idx_runs_tenant_agent_started"))
                    .containsExactly("tenant_id", "agent_id", "started_at", "id");
            assertThat(indexColumns(connection, "tool_calls", "idx_tool_calls_tenant_run"))
                    .containsExactly("tenant_id", "run_id", "id");
            assertThat(indexColumns(connection, "tool_calls", "idx_tool_calls_tenant_run_created_at"))
                    .containsExactly("tenant_id", "run_id", "created_at", "id");
            assertThat(indexColumns(connection, "audit_events", "idx_audit_events_tenant_time_id"))
                    .containsExactly("tenant_id", "created_at", "id");
            assertThat(indexColumns(connection, "tool_definitions", "idx_tool_definitions_tenant_deleted"))
                    .containsExactly("tenant_id", "deleted_at");
            assertThat(isNullable(connection, "tool_definitions", "deleted_at")).isTrue();
            assertThat(isNullable(connection, "tool_definitions", "deleted_name")).isTrue();
            assertThat(isNullable(connection, "tool_grants", "role_code")).isTrue();
            assertThat(isNullable(connection, "tool_http_configs", "parameter_definitions")).isTrue();
            assertThat(isNullable(connection, "conversations", "updated_at")).isFalse();
            assertThat(isNullable(connection, "conversations", "deleted_at")).isTrue();
            assertThat(isNullable(connection, "conversations", "agent_id")).isTrue();
            assertThat(isNullable(connection, "conversations", "source_kind")).isFalse();
            assertThat(isNullable(connection, "runs", "agent_id")).isTrue();
            assertThat(isNullable(connection, "runs", "source_kind")).isFalse();
            assertThat(isNullable(connection, "runs", "prompt_tokens")).isTrue();
            assertThat(isNullable(connection, "runs", "completion_tokens")).isTrue();
            assertThat(isNullable(connection, "runs", "total_tokens")).isTrue();
            assertThat(isNullable(connection, "tool_approval_requests", "agent_id")).isTrue();
            assertThat(importedKeyTargets(connection, "project_chat_configurations")).contains("tenants", "model_configs");
            assertThat(isNullable(connection, "messages", "sequence_no")).isFalse();
            assertThat(isNullable(connection, "messages", "content_blocks_json")).isFalse();
            assertThat(isNullable(connection, "skill_definitions", "candidate_version_id")).isTrue();
            assertThat(isNullable(connection, "skill_definitions", "published_version_id")).isTrue();
            assertThat(isNullable(connection, "skill_definitions", "dependency_mapping_revision")).isFalse();
            assertThat(isNullable(connection, "skill_load_records", "skill_id")).isTrue();
            assertThat(isNullable(connection, "skill_load_records", "version_id")).isTrue();
            assertThat(columnExists(connection, "tool_http_configs", "input_schema")).isFalse();
            assertThat(columnExists(connection, "tool_http_configs", "parameter_mappings")).isFalse();
            assertThat(importedKeyTargets(connection, "tool_grants")).doesNotContain("roles");
            assertThat(uniqueIndexColumns(connection, "tool_grants")).contains(Set.of("tenant_id", "tool_id", "agent_id"));
            assertThat(uniqueIndexColumns(connection, "tool_definitions")).contains(Set.of("tenant_id", "name"));
            assertThat(importedKeyTargets(connection, "tool_http_configs")).contains("tool_definitions");
            assertThat(importedKeyTargets(connection, "tool_mcp_publications")).contains("tool_definitions");
            assertThat(importedKeyTargets(connection, "messages")).contains("conversations", "runs");
            assertThat(importedKeyTargets(connection, "tool_approval_requests")).contains(
                    "tenants", "agent_definitions", "conversations", "runs");
            assertThat(importedKeyTargets(connection, "tool_approval_items")).contains(
                    "tool_approval_requests", "tenants", "tool_definitions");
            assertThat(importedKeyTargets(connection, "runtime_checkpoints")).contains("tenants");
            assertThat(importedKeyTargets(connection, "skill_versions")).contains("skill_definitions");
            assertThat(importedKeyTargets(connection, "skill_resources")).contains("skill_versions");
            assertThat(importedKeyTargets(connection, "agent_skill_bindings")).contains(
                    "agent_definitions", "skill_definitions");
            assertThat(importedKeyTargets(connection, "run_skill_snapshots")).contains("runs");
            assertThat(importedKeyTargets(connection, "skill_load_records")).contains("runs");
            assertThat(indexNames(connection, "client_projects")).contains("idx_client_projects_owner");
            assertThat(indexNames(connection, "client_project_tasks"))
                    .contains("idx_client_project_tasks_pending");
            assertThat(indexNames(connection, "client_project_operations"))
                    .contains("idx_client_project_operations_project");
            assertThat(indexNames(connection, "client_project_commands")).contains(
                    "idx_client_project_commands_run", "idx_client_project_commands_project");
            assertThat(indexNames(connection, "client_project_tasks"))
                    .contains("idx_client_project_tasks_command");
            assertThat(indexNames(connection, "client_project_conversations"))
                    .contains("idx_client_project_conversations_project");
            assertThat(importedKeyTargets(connection, "client_projects"))
                    .contains("tenants", "local_client_devices");
            assertThat(importedKeyTargets(connection, "client_project_operations")).contains(
                    "client_projects", "conversations", "runs", "client_project_operations");
            assertThat(importedKeyTargets(connection, "client_project_tasks")).contains(
                    "local_client_devices", "client_projects", "runs", "conversations",
                    "client_project_operations", "client_project_commands");
            assertThat(importedKeyTargets(connection, "client_project_commands")).contains(
                    "client_projects", "conversations", "runs");
            assertThat(importedKeyTargets(connection, "client_project_conversations"))
                    .contains("client_projects", "local_client_devices");
            assertThat(importedKeyTargets(connection, "client_project_runs")).contains(
                    "client_project_conversations", "client_projects", "local_client_devices");
            assertThat(importedKeyTargets(connection, "client_project_run_ownership"))
                    .contains("client_project_runs");
            assertThat(importedKeyTargets(connection, "client_project_task_fences"))
                    .contains("client_project_tasks", "client_project_run_ownership");
            assertThat(importedKeyTargets(connection, "client_project_run_fence_acknowledgements"))
                    .contains("client_project_run_ownership", "local_client_devices");
            assertThat(indexNames(connection, "platform_setting_overrides"))
                    .contains("idx_platform_setting_overrides_updated");
            assertThat(JdbcClient.create(new DriverManagerDataSource(jdbcUrl, username, password))
                    .sql("SELECT code FROM permissions WHERE code IN ('settings:read','settings:write') ORDER BY code")
                    .query(String.class).list()).containsExactly("settings:read", "settings:write");
            assertThat(JdbcClient.create(new DriverManagerDataSource(jdbcUrl, username, password))
                    .sql("SELECT version FROM platform_settings_meta WHERE id = 1")
                    .query(Long.class).single()).isEqualTo(0L);
        } catch (SQLException e) {
            throw new AssertionError("验证迁移后的 schema 失败", e);
        }
    }

    /**
     * 验证 {@code tableNames} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     */
    private static Set<String> tableNames(Connection connection) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getTables(null, null, "%", new String[]{"TABLE"})) {
            Set<String> names = new HashSet<>();
            while (resultSet.next()) {
                String tableName = resultSet.getString("TABLE_NAME");
                if (tableName != null) {
                    names.add(tableName.toLowerCase(Locale.ROOT));
                }
            }
            return names;
        }
    }

    /**
     * 读取指定业务表的数据库注释；直接使用 JDBC 元数据可同时覆盖 PostgreSQL 与 MySQL 驱动行为。
     *
     * @param connection 数据库连接
     * @param tableName 业务表名称
     * @return 表注释，找不到表时抛出断言错误
     */
    private static String tableComment(Connection connection, String tableName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getTables(null, null, tableName, new String[]{"TABLE"})) {
            if (!resultSet.next()) {
                throw new AssertionError("找不到表 " + tableName);
            }
            return resultSet.getString("REMARKS");
        }
    }

    /**
     * 读取指定业务表的全部字段注释，用于防止后续新增字段遗漏数据库注释。
     *
     * @param connection 数据库连接
     * @param tableName 业务表名称
     * @return 按字段名称索引的注释
     */
    private static Map<String, String> columnComments(Connection connection, String tableName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        Map<String, String> comments = new TreeMap<>();
        try (ResultSet resultSet = metadata.getColumns(null, null, tableName, "%")) {
            while (resultSet.next()) {
                comments.put(
                        resultSet.getString("COLUMN_NAME").toLowerCase(Locale.ROOT),
                        resultSet.getString("REMARKS")
                );
            }
        }
        return comments;
    }

    /**
     * 验证 {@code indexNames} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     * @param tableName 测试辅助方法使用的 tableName 参数
     */
    private static Set<String> indexNames(Connection connection, String tableName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getIndexInfo(null, null, tableName, false, false)) {
            Set<String> names = new HashSet<>();
            while (resultSet.next()) {
                String indexName = resultSet.getString("INDEX_NAME");
                if (indexName != null) {
                    names.add(indexName.toLowerCase(Locale.ROOT));
                }
            }
            return names;
        }
    }

    /**
     * 验证 {@code indexColumns} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     * @param tableName 测试辅助方法使用的 tableName 参数
     * @param indexName 测试辅助方法使用的 indexName 参数
     */
    private static List<String> indexColumns(Connection connection, String tableName, String indexName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        Map<Short, String> columnsByPosition = new TreeMap<>();
        try (ResultSet resultSet = metadata.getIndexInfo(null, null, tableName, false, false)) {
            while (resultSet.next()) {
                String resultIndexName = resultSet.getString("INDEX_NAME");
                String columnName = resultSet.getString("COLUMN_NAME");
                if (resultIndexName == null || columnName == null || !indexName.equalsIgnoreCase(resultIndexName)) {
                    continue;
                }
                columnsByPosition.put(resultSet.getShort("ORDINAL_POSITION"), columnName.toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(columnsByPosition.values());
    }

    /**
     * 验证 {@code isNullable} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     * @param tableName 测试辅助方法使用的 tableName 参数
     * @param columnName 测试辅助方法使用的 columnName 参数
     */
    private static boolean isNullable(Connection connection, String tableName, String columnName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getColumns(null, null, tableName, columnName)) {
            if (!resultSet.next()) {
                throw new AssertionError("找不到列 " + tableName + "." + columnName);
            }
            return resultSet.getInt("NULLABLE") == DatabaseMetaData.columnNullable;
        }
    }

    private static boolean columnExists(Connection connection, String tableName, String columnName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getColumns(null, null, tableName, columnName)) {
            return resultSet.next();
        }
    }

    /**
     * 验证 {@code importedKeyTargets} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     * @param tableName 测试辅助方法使用的 tableName 参数
     */
    private static Set<String> importedKeyTargets(Connection connection, String tableName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        try (ResultSet resultSet = metadata.getImportedKeys(null, null, tableName)) {
            Set<String> targets = new HashSet<>();
            while (resultSet.next()) {
                String target = resultSet.getString("PKTABLE_NAME");
                if (target != null) {
                    targets.add(target.toLowerCase(Locale.ROOT));
                }
            }
            return targets;
        }
    }

    /**
     * 验证 {@code uniqueIndexColumns} 所描述的业务行为。
     *
     * @param connection 测试辅助方法使用的 connection 参数
     * @param tableName 测试辅助方法使用的 tableName 参数
     */
    private static List<Set<String>> uniqueIndexColumns(Connection connection, String tableName) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        Map<String, Set<String>> columnsByIndex = new TreeMap<>();
        try (ResultSet resultSet = metadata.getIndexInfo(null, null, tableName, true, false)) {
            while (resultSet.next()) {
                String indexName = resultSet.getString("INDEX_NAME");
                String columnName = resultSet.getString("COLUMN_NAME");
                if (indexName == null || columnName == null) {
                    continue;
                }
                columnsByIndex
                        .computeIfAbsent(indexName.toLowerCase(Locale.ROOT), ignored -> new LinkedHashSet<>())
                        .add(columnName.toLowerCase(Locale.ROOT));
            }
        }
        return new ArrayList<>(columnsByIndex.values());
    }
}
