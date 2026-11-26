package com.cmagent.core.domain;

import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditQueryFilter;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class P1DomainContractsTest {

    @Test
    void runRecord支持Token统计派生耗时并校验非负不变量() {
        UUID runId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        Instant startedAt = Instant.parse("2026-11-25T10:00:00Z");
        Instant finishedAt = Instant.parse("2026-11-25T10:00:02.350Z");

        RunRecord running = RunRecord.create(runId, tenantId, agentId, "u1", "你好", startedAt);
        assertThat(running.getDurationMillis()).isNull();
        assertThat(running.totalTokens()).isNull();

        RunRecord completed = running.complete(RunStatus.SUCCEEDED, "收到", "", finishedAt, 120, 80, 200);
        assertThat(completed.getDurationMillis()).isEqualTo(2350L);
        assertThat(completed.promptTokens()).isEqualTo(120);
        assertThat(completed.completionTokens()).isEqualTo(80);
        assertThat(completed.totalTokens()).isEqualTo(200);

        assertThatThrownBy(() -> running.complete(RunStatus.SUCCEEDED, "收到", "", finishedAt, -1, 10, 9))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("promptTokens");
        assertThatThrownBy(() -> new AgentRunResult(runId, RunStatus.SUCCEEDED, "ok", List.of(),
                startedAt, finishedAt, "", 10, -2, 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("completionTokens");

        AgentRunResult result = new AgentRunResult(runId, RunStatus.SUCCEEDED, "ok", List.of(),
                startedAt, finishedAt, "", 120, 80, 200);
        assertThat(result.getDurationMillis()).isEqualTo(2350L);
        assertThat(result.totalTokens()).isEqualTo(200);
    }

    @Test
    void auditQueryFilter精确与关键词筛选并拒绝逆序时间区间() {
        UUID tenantId = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-11-25T08:00:00Z");
        Instant t2 = Instant.parse("2026-11-25T09:00:00Z");
        AuditEvent failed = new AuditEvent(UUID.randomUUID(), tenantId, "alice", "MODEL_CONFIG_TEST_CONNECTION",
                "MODEL_CONFIG", "cfg-99", "FAILED", "模型服务认证失败，errorId=err-abc", t2);
        AuditEvent ok = new AuditEvent(UUID.randomUUID(), tenantId, "bob", "AGENT_RUN",
                "RUN", "run-1", "SUCCEEDED", "Agent 运行完成", t1);

        AuditQueryFilter filter = new AuditQueryFilter("failed", "model_config_test_connection", "alice",
                "ERR-ABC", t1, t2);
        assertThat(filter.isEmpty()).isFalse();
        assertThat(filter.matches(failed)).isTrue();
        assertThat(filter.matches(ok)).isFalse();

        assertThat(new AuditQueryFilter("  ", "", null, "   ", null, null).isEmpty()).isTrue();
        assertThatThrownBy(() -> new AuditQueryFilter(null, null, null, null, t2, t1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("开始时间不能晚于结束时间");
    }

    @Test
    void runQueryFilter按状态关键词与时间范围匹配运行记录() {
        UUID tenantId = UUID.randomUUID();
        UUID agentId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-11-25T08:00:00Z");
        Instant t2 = Instant.parse("2026-11-25T08:00:05Z");
        RunRecord failed = new RunRecord(runId, tenantId, agentId, "ops-user", RunKind.NORMAL,
                RunStatus.FAILED, "检查订单接口", "", "模型服务响应超时", t1, t2);
        RunRecord succeeded = new RunRecord(UUID.randomUUID(), tenantId, agentId, "ops-user", RunKind.NORMAL,
                RunStatus.SUCCEEDED, "生成日报", "完成", "", t2, t2.plusSeconds(1));

        RunQueryFilter byIdAndStatus = new RunQueryFilter(RunStatus.FAILED, runId.toString().substring(0, 8), t1, t2);
        assertThat(byIdAndStatus.matches(failed)).isTrue();
        assertThat(byIdAndStatus.matches(succeeded)).isFalse();

        RunQueryFilter byErrorKeyword = new RunQueryFilter(null, "响应超时", null, null);
        assertThat(byErrorKeyword.matches(failed)).isTrue();
        assertThat(byErrorKeyword.matches(succeeded)).isFalse();

        assertThatThrownBy(() -> new RunQueryFilter(null, null, t2, t1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
