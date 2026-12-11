# 项目工具调用轨迹载荷显式开关实现说明

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)

## 1. 实际代码与文档改动

1. **核心域上下文（`cm-agent-core`）**：
   - [`ProjectRuntimeContext.java`](../../../cm-agent-core/src/main/java/com/cmagent/core/domain/ProjectRuntimeContext.java)：新增第 5 个 record 组件 `boolean exposeToolTracePayload`，同步更新类级 `@param` JavaDoc；保留全部 4 个旧构造器（默认 `false`）并新增 2 个带开关参数的便捷构造器。
2. **运行时桥接（`cm-agent-agentscope-adapter`）**：
   - [`AgentScopeToolBridge.java`](../../../cm-agent-agentscope-adapter/src/main/java/com/cmagent/agentscope/AgentScopeToolBridge.java)：新增 `hideProtectedInput()`（`protectedInput() && !request.projectContext().exposeToolTracePayload()`），替代原本无条件隐藏项目入参的判断；保留输出兜底与 `AgentScopeReActExecutor` 审批定位摘要边界。
3. **服务端配置、安全门禁与运行编排（`cm-agent-server`）**：
   - [`LocalProjectProperties.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/config/LocalProjectProperties.java) 与 [`ClientProjectProperties.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/config/ClientProjectProperties.java)：新增 `volatile boolean exposeToolTracePayload = true`（`R1` 将默认值从 `false` 改为 `true`）及中文 JavaDoc。
   - [`ProfileSafetyValidator.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/security/ProfileSafetyValidator.java)：`R1` 移除启动期拦截，恢复原校验边界，允许任意 Profile 按需开启或关闭该开关。
   - [`LocalProjectRunService.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/LocalProjectRunService.java)、[`LocalProjectTools.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/LocalProjectTools.java)、[`LocalProjectConfiguration.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/LocalProjectConfiguration.java)：注入 `properties::isExposeToolTracePayload`，运行开启时透出真实结果 JSON 作为 `displayOutput`。
   - [`ClientProjectRunService.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/ClientProjectRunService.java)、[`ClientProjectTools.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/ClientProjectTools.java)、[`ClientProjectConfiguration.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/ClientProjectConfiguration.java)：对称接入 `ClientProjectProperties#isExposeToolTracePayload`。
   - [`PlatformSettingsService.java`](../../../cm-agent-server/src/main/java/com/cmagent/server/service/PlatformSettingsService.java)：在 `clients` 分组注册两项热生效布尔配置（`R1` 将 `prodForbiddenWhenTrue` 改为 `false`，所有环境均可随时切换）。
   - [`application-local.yml`](../../../cm-agent-server/src/main/resources/application-local.yml)：新增 `expose-tool-trace-payload: ${CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD:true}`。
4. **单元测试与配置文档**：
   - 补齐 `ProjectRuntimeContextTest`、`AgentScopeProtectedToolPayloadTest`、`LocalProjectToolsTest`、`ApplicationProfileConfigurationTest`、`PlatformSettingsServiceTest`、`ConfigurationMetadataCompletenessTest`。
   - 同步更新 [`docs/application-custom-reference.yml`](../../application-custom-reference.yml)、[`docs/configuration.md`](../../configuration.md) 与 [`docs/release-notes.md`](../../release-notes.md)。

## 2. 与原设计的差异

- 无重大差异；为兼容现有手工构造器测试调用，对 `LocalProjectRunService`、`LocalProjectTools` 与 `ClientProjectRunService` 均保留原参数签名的委托构造器。

## 3. 关联文档

- [待办清单](../checklists/2026-12-11-project-tool-trace-payload-switch-checklist.md)
- [设计](../specs/2026-12-11-project-tool-trace-payload-switch-design.md)
- [实施计划](../plans/2026-12-11-project-tool-trace-payload-switch.md)
- [执行提示词](../prompts/2026-12-11-project-tool-trace-payload-switch-prompt.md)
- [进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)
