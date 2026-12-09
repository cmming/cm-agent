package com.cmagent.server.config;

import com.cmagent.core.runtime.AgentRuntime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 仅配置装配，不读取参考文件；验证旧自定义Runtime不能静默忽略启用的资料。 */
class WorkspaceContextConfigurationTest {
    @Test void 默认关闭不要求旧Runtime支持参考快照() {
        var runtime = mock(AgentRuntime.class);
        runner(runtime).run(context -> assertThat(context).hasNotFailed());
    }
    @Test void 显式启用但能力缺失拒绝启动() {
        var runtime = mock(AgentRuntime.class);
        runner(runtime).withPropertyValues("cm-agent.workspace-context.enabled=true", "cm-agent.workspace-context.root-directory=private-placeholder")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void 支持能力仍不能通过超出硬预算的配置() {
        var runtime = mock(AgentRuntime.class); when(runtime.supportsWorkspaceContext()).thenReturn(true);
        runner(runtime).withPropertyValues(
                        "cm-agent.workspace-context.max-files=16",
                        "cm-agent.workspace-context.max-file-bytes=262144",
                        "cm-agent.workspace-context.max-total-bytes=524288",
                        "cm-agent.workspace-context.read-timeout=10s",
                        "cm-agent.workspace-context.imports.max-bytes-per-owner=16777216",
                        "cm-agent.workspace-context.imports.max-bytes-per-tenant=268435456")
                .run(context -> assertThat(context).hasNotFailed());
        runner(runtime).withPropertyValues("cm-agent.workspace-context.max-total-bytes=524289")
                .run(context -> assertThat(context).hasFailed());
        runner(runtime).withPropertyValues("cm-agent.workspace-context.read-timeout=10001ms")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test void 支持KB与MB单位绑定并继续兼容纯数字字节且拒绝越界() {
        var runtime = mock(AgentRuntime.class); when(runtime.supportsWorkspaceContext()).thenReturn(true);
        runner(runtime).withPropertyValues(
                        "cm-agent.workspace-context.max-file-bytes=256KB",
                        "cm-agent.workspace-context.max-total-bytes=512KB",
                        "cm-agent.workspace-context.imports.max-bytes-per-owner=16MB",
                        "cm-agent.workspace-context.imports.max-bytes-per-tenant=256MB")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var props = context.getBean(WorkspaceContextProperties.class);
                    assertThat(props.maxFileBytes()).isEqualTo(262_144);
                    assertThat(props.maxTotalBytes()).isEqualTo(524_288);
                    assertThat(props.getImports().maxBytesPerOwner()).isEqualTo(16L * 1024 * 1024);
                    assertThat(props.getImports().maxBytesPerTenant()).isEqualTo(256L * 1024 * 1024);
                });
        runner(runtime).withPropertyValues("cm-agent.workspace-context.max-total-bytes=513KB")
                .run(context -> assertThat(context).hasFailed());
        // 超过 int 范围的极大 DataSize（如 3GB）不能通过强转溢出绕过硬上限。
        runner(runtime).withPropertyValues("cm-agent.workspace-context.max-total-bytes=3GB")
                .run(context -> assertThat(context).hasFailed());
    }
    @Test void 配置拒绝跨目录路径别名和重复身份映射() {
        var policy = new WorkspaceContextProperties();
        var tenant = java.util.UUID.randomUUID(); var agent = java.util.UUID.randomUUID();
        policy.setBindings(java.util.List.of(new WorkspaceContextProperties.Binding(tenant, agent, "../escape", java.util.List.of("guide.md"))));
        assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
        var binding = new WorkspaceContextProperties.Binding(tenant, agent, "reference", java.util.List.of("guide.md"));
        policy.setBindings(java.util.List.of(binding, binding));
        assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
    }
    @Test void 登记清单允许同租户旧映射共享但拒绝跨租户重叠与重复ID() {
        var policy = new WorkspaceContextProperties(); var tenant = java.util.UUID.randomUUID(); var agent = java.util.UUID.randomUUID(); var id = java.util.UUID.randomUUID();
        var entry = new WorkspaceContextProperties.Entry(id,"资料目录",tenant,java.util.List.of(agent),"reference",java.util.List.of("guide.md"),true);
        policy.setCatalog(java.util.List.of(entry)); policy.validate();
        policy.setBindings(java.util.List.of(entry.binding(agent))); policy.validate();
        policy.setCatalog(java.util.List.of(entry,entry));
        assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
        policy.setCatalog(java.util.List.of(new WorkspaceContextProperties.Entry(java.util.UUID.randomUUID(),"跨租户",java.util.UUID.randomUUID(),java.util.List.of(agent),"reference/child",java.util.List.of("guide.md"),true)));
        assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
    }
    @Test void 登记项拒绝路径别名文件重复及超长名称() {
        var policy = new WorkspaceContextProperties(); var tenant = java.util.UUID.randomUUID(); var agent = java.util.UUID.randomUUID();
        for (String directory : java.util.List.of("../escape","a/./b","a//b","a/../b","C:/private")) {
            policy.setCatalog(java.util.List.of(new WorkspaceContextProperties.Entry(java.util.UUID.randomUUID(),"资料",tenant,java.util.List.of(agent),directory,java.util.List.of("guide.md"),true)));
            assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
        }
        policy.setCatalog(java.util.List.of(new WorkspaceContextProperties.Entry(java.util.UUID.randomUUID(),"中".repeat(121),tenant,java.util.List.of(agent),"reference",java.util.List.of("guide.md"),true)));
        assertThatThrownBy(policy::validate).isInstanceOf(IllegalStateException.class);
    }
    private ApplicationContextRunner runner(AgentRuntime runtime) {
        return new ApplicationContextRunner().withUserConfiguration(WorkspaceContextConfiguration.class).withBean(AgentRuntime.class, () -> runtime);
    }
}
