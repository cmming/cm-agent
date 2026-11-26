package com.cmagent.core.domain;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectChatSourceTest {
    @Test void 项目身份在审批停止和完成期间保持不变() {
        UUID tenant = UUID.randomUUID();
        UUID project = UUID.randomUUID();
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        var run = new RunRecord(UUID.randomUUID(), tenant, null, "owner", RunKind.NORMAL, RunStatus.RUNNING,
                "输入", "", "", start, null, ChatSourceKind.LOCAL_PROJECT, project);
        var resumed = run.waitForApproval().resumeAfterApproval();
        assertThat(resumed.sourceKind()).isEqualTo(ChatSourceKind.LOCAL_PROJECT);
        assertThat(resumed.projectId()).isEqualTo(project);
        var finished = resumed.complete(RunStatus.SUCCEEDED, "完成", "", start.plusSeconds(1));
        assertThat(finished.sourceKind()).isEqualTo(ChatSourceKind.LOCAL_PROJECT);
        assertThat(finished.projectId()).isEqualTo(project);
        assertThat(run.requestCancellation().projectId()).isEqualTo(project);
    }

    @Test void 项目和智能体身份不能混用() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        assertThatThrownBy(() -> new Conversation(id, id, id, "标题", "owner", now, now,
                ChatSourceKind.LOCAL_PROJECT, id)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Conversation(id, id, null, "标题", "owner", now, now,
                ChatSourceKind.LOCAL_PROJECT, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void 设备项目任务可无智能体且保留运行边界() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        var task = new ClientProjectTask(id, id, "owner", id, id, id, null, id, null,
                ClientProjectTask.Kind.PLAN_CHANGE, "密文", ClientProjectTask.State.PENDING,
                "", "", now, now.plusSeconds(60), null, null, 1);
        assertThat(task.agentId()).isNull();
        assertThat(task.runId()).isEqualTo(id);
        assertThatThrownBy(() -> new ClientProjectTask(id, id, "owner", id, id, null, null, id, null,
                ClientProjectTask.Kind.PLAN_CHANGE, "密文", ClientProjectTask.State.PENDING,
                "", "", now, now.plusSeconds(60), null, null, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void 无智能体审批必须绑定会话() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        var item = new ToolApprovalItem(UUID.randomUUID(), id, "call", UUID.randomUUID(), "tool",
                ToolRiskLevel.HIGH, "{}", "hash", ToolApprovalPolicy.EACH_CALL, 0, null);
        var approval = new ToolApprovalRequest(id, id, null, ToolApprovalScope.CONVERSATION, id, id,
                "owner", "owner", ToolApprovalStatus.PENDING, now.plusSeconds(60), 0, "checkpoint",
                now, now, null, null, null, java.util.List.of(item));
        assertThat(approval.agentId()).isNull();
        assertThatThrownBy(() -> new ToolApprovalRequest(id, id, null, ToolApprovalScope.RUN, null, id,
                "owner", "owner", ToolApprovalStatus.PENDING, now.plusSeconds(60), 0, "checkpoint",
                now, now, null, null, null, java.util.List.of(item))).isInstanceOf(IllegalArgumentException.class);
    }
}
