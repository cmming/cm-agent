package com.cmagent.persistence;

import com.cmagent.core.domain.ExecutionModeDrainSnapshot;
import com.cmagent.core.domain.PlatformSettingsState;
import com.cmagent.core.repository.PlatformSettingsVersionConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class JdbcPlatformSettingRepositoryTest {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @Test
    void postgresqlSupportsVersionedUpdatesResetsRollbackAndDrainSnapshot() throws Exception {
        verifyContract(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @Test
    void mysqlSupportsVersionedUpdatesResetsRollbackAndDrainSnapshot() throws Exception {
        verifyContract(new DriverManagerDataSource(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));
    }

    private static void verifyContract(DriverManagerDataSource dataSource) throws Exception {
        CmAgentFlyway.configure(dataSource).cleanDisabled(false).load().clean();
        CmAgentFlyway.configure(dataSource).load().migrate();

        JdbcClient jdbc = JdbcClient.create(dataSource);
        TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JdbcPlatformSettingRepository repository = new JdbcPlatformSettingRepository(jdbc, transactions);

        PlatformSettingsState initial = repository.loadState();
        assertThat(initial.version()).isEqualTo(0L);
        assertThat(initial.overrides()).isEmpty();

        Instant t1 = Instant.parse("2026-12-01T08:00:00Z");
        PlatformSettingsState v1 = repository.applyChanges(
                0L,
                Map.of("cm-agent.agentscope.model-timeout", "90", "cm-agent.http-tools.enabled", "true"),
                Set.of(),
                "ops-admin",
                t1
        );
        assertThat(v1.version()).isEqualTo(1L);
        assertThat(v1.updatedBy()).isEqualTo("ops-admin");
        assertThat(v1.overrides()).containsKeys("cm-agent.agentscope.model-timeout", "cm-agent.http-tools.enabled");

        // 重建仓储实例模拟新节点或服务重启后加载，验证持久化生效。
        JdbcPlatformSettingRepository restarted = new JdbcPlatformSettingRepository(
                JdbcClient.create(dataSource), transactions);
        assertThat(restarted.currentVersion()).isEqualTo(1L);
        assertThat(restarted.loadState().overrides().get("cm-agent.agentscope.model-timeout").valueJson())
                .isEqualTo("90");

        // 过期版本写入必须抛出版本冲突且不修改数据库。
        assertThatThrownBy(() -> repository.applyChanges(
                0L, Map.of("cm-agent.agentscope.model-timeout", "120"), Set.of(), "other", t1.plusSeconds(5)))
                .isInstanceOf(PlatformSettingsVersionConflictException.class);

        // 更新已有项并删除另一项以恢复部署默认。
        PlatformSettingsState v2 = repository.applyChanges(
                1L,
                Map.of("cm-agent.agentscope.model-timeout", "120"),
                Set.of("cm-agent.http-tools.enabled"),
                "ops-2",
                t1.plusSeconds(10)
        );
        assertThat(v2.version()).isEqualTo(2L);
        assertThat(v2.overrides()).containsOnlyKeys("cm-agent.agentscope.model-timeout");
        assertThat(v2.overrides().get("cm-agent.agentscope.model-timeout").valueJson()).isEqualTo("120");

        // 外层事务在审计阶段失败时，配置表与版本号必须随同一事务回滚。
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            repository.applyChanges(2L, Map.of("cm-agent.skills.enabled", "true"), Set.of(), "ops-3", t1.plusSeconds(20));
            throw new IllegalStateException("模拟严格审计写入失败");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(repository.currentVersion()).isEqualTo(2L);
        assertThat(repository.loadState().overrides()).doesNotContainKey("cm-agent.skills.enabled");

        // 并发使用相同 expectedVersion 写入，行锁串行化后仅允许其中一个成功。
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.<Callable<Boolean>>of(
                    () -> tryApply(repository, 2L, "150", "worker-a", t1.plusSeconds(30)),
                    () -> tryApply(repository, 2L, "180", "worker-b", t1.plusSeconds(30))
            ));
            long succeeded = results.stream().filter(future -> {
                try {
                    return future.get();
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            }).count();
            assertThat(succeeded).isEqualTo(1L);
            assertThat(repository.currentVersion()).isEqualTo(3L);
        }

        JdbcRuntimeExecutionModeRepository modes = new JdbcRuntimeExecutionModeRepository(jdbc, transactions);
        ExecutionModeDrainSnapshot drain = modes.drainSnapshot();
        assertThat(drain.available()).isTrue();
        assertThat(drain.currentMode()).isEqualTo("react");
        assertThat(drain.isDrained()).isTrue();
    }

    private static boolean tryApply(
            JdbcPlatformSettingRepository repository,
            long expectedVersion,
            String valueJson,
            String actor,
            Instant now
    ) {
        try {
            repository.applyChanges(expectedVersion, Map.of("cm-agent.agentscope.model-timeout", valueJson),
                    Set.of(), actor, now);
            return true;
        } catch (PlatformSettingsVersionConflictException conflict) {
            return false;
        }
    }
}
