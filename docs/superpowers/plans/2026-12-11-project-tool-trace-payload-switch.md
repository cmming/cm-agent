# 项目工具调用轨迹载荷显式开关计划

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：`7426ab0`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)

## 1. 实施顺序

1. **核心与适配器层（`T0`）**：
   - 在 `ProjectRuntimeContext` 新增 `boolean exposeToolTracePayload`（保留旧构造器兼容）。
   - 在 `AgentScopeToolBridge` 新增 `hideProtectedInput()`，仅当开关关闭时折叠为 `PROTECTED_INPUT_SUMMARY`。
2. **服务端配置、安全门禁与热生效（`T1`）**：
   - 在 `LocalProjectProperties` 与 `ClientProjectProperties` 新增 `volatile boolean exposeToolTracePayload` 及中文 JavaDoc。
   - 在 `ProfileSafetyValidator` 禁止严格生产 Profile 开启任一开关。
   - 在 `LocalProjectRunService`/`LocalProjectTools`/`LocalProjectConfiguration` 与 `ClientProjectRunService`/`ClientProjectTools`/`ClientProjectConfiguration` 注入并透传开关。
   - 在 `PlatformSettingsService` 注册两项 `HotSettingDescriptor.bool`（`prodForbiddenWhenTrue = true`）。
   - 在 `application-local.yml` 补充 `expose-tool-trace-payload: ${CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD:false}`。
3. **测试与文档（`T1` / `T2`）**：
   - 补充 `ProjectRuntimeContextTest`、`AgentScopeProtectedToolPayloadTest`、`LocalProjectToolsTest`、`ApplicationProfileConfigurationTest`、`PlatformSettingsServiceTest`、`ConfigurationMetadataCompletenessTest`。
   - 更新 `docs/application-custom-reference.yml`、`docs/configuration.md`、`docs/release-notes.md` 与工作包索引，执行 Maven 与相对链接验证。

4. **R1 默认不隐藏与去限制调整（`T3`）**：
   - `LocalProjectProperties`、`ClientProjectProperties` 与 `application-local.yml` 默认值改为 `true`。
   - `ProfileSafetyValidator` 移除启动限制；`PlatformSettingsService` 将两项 `prodForbiddenWhenTrue` 改为 `false`。
   - 更新 `ConfigurationMetadataCompletenessTest`、`ApplicationProfileConfigurationTest`、`PlatformSettingsServiceTest` 及配置文档并重新运行全部测试。

## 2. 关联文档

- [待办清单](../checklists/2026-12-11-project-tool-trace-payload-switch-checklist.md)
- [设计](../specs/2026-12-11-project-tool-trace-payload-switch-design.md)
- [执行提示词](../prompts/2026-12-11-project-tool-trace-payload-switch-prompt.md)
- [实现说明](../implementation/2026-12-11-project-tool-trace-payload-switch-implementation-design.md)
- [进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)
