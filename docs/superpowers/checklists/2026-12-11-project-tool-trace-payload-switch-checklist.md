# 项目工具调用轨迹载荷显式开关清单

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- 需求来源：用户于 R0 确认“使用方式 A 继续”，并于 R1 进一步要求“默认值修改成不隐藏，同时去掉其它限制，随时可以开启和关闭”。
- Git 基线：`7426ab0`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)

## 1. 范围与非目标

### 当前范围
1. 在 `cm-agent-core` 的 `ProjectRuntimeContext` 中新增 `boolean exposeToolTracePayload`（默认 `false` 保留既有构造器兼容）。
2. 在 `cm-agent-agentscope-adapter` 的 `AgentScopeToolBridge` 中，当 `exposeToolTracePayload == true` 时透出项目工具调用入参 JSON（`displayPayload(inputJson)`），默认 `false` 保持原占位提示；保留 `protectedPayload == false` 的结果兜底保护与 HIGH 审批摘要定位字段限制。
3. 在 `cm-agent-server` 新增配置属性 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload`（均默认 **`true`**，即默认不隐藏），接线至 `LocalProjectRunService`、`LocalProjectTools`、`ClientProjectRunService`、`ClientProjectTools`，并接入 V3 系统配置热生效白名单及 `application-local.yml` 环境变量；**不设置生产 Profile 禁用限制**，任意环境均可随时热切换开启或关闭。
4. 补充单元测试并同步更新 `docs/application-custom-reference.yml`、`docs/configuration.md`、`docs/release-notes.md` 与工作包索引。

### 非目标
- 不移除 `SensitiveDataRedactor` 对密码、Token、Secret、Bearer 与 URL 的基础脱敏，也不放开 12,000 字符展示截断上限。
- 不改变 HIGH 风险审批弹窗/恢复摘要的定位字段边界（`operationId`/`version`/`digest`）。
- 不调整 `ToolOutputSanitizer` 或普通非项目工具的既有行为。

## 2. 任务拆解表

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| T0 | 扩展 `ProjectRuntimeContext` 与 `AgentScopeToolBridge` 透出开关 | `ProjectRuntimeContext.java`、`AgentScopeToolBridge.java`、`ProjectRuntimeContextTest.java`、`AgentScopeProtectedToolPayloadTest.java` | 无 | 默认构造保持 `false` 与原隐藏行为；显式开启时入参与受保护返回 JSON 正确进入 `ToolCallRecord` 和 SSE 进度，且非受保护返回仍兜底 | `mvn -B -pl cm-agent-core,cm-agent-agentscope-adapter -am test` |
| T1 | 落地服务端配置、生产门禁、运行服务透传与 V3 热配置 | `LocalProjectProperties.java`、`ClientProjectProperties.java`、`ProfileSafetyValidator.java`、`LocalProject*.java`、`ClientProject*.java`、`PlatformSettingsService.java`、`application-local.yml` 及对应测试 | T0 | 两开关默认 `false`；非生产可经配置/环境变量/V3 热改开启透出真实 JSON；`production`/`prod`/`supabase` 启动与热改均拒绝为 `true`；Spring 配置元数据完整含非空中文描述 | 服务端定向测试套件（含元数据完整性、Profile、热配置、本地项目工具） |
| T2 | 同步配置文档、发布说明与工作包链接校验 | `docs/application-custom-reference.yml`、`docs/configuration.md`、`docs/release-notes.md`、`docs/superpowers/**` | T1 | 文档准确描述默认 `true`、随时热切换方式及基础脱敏保留范围；相对链接无断链 | Python 相对链接校验与 `git status --short` |
| T3 | 将默认值改为 `true` 并取消 Profile 限制（`R1`） | `LocalProjectProperties.java`、`ClientProjectProperties.java`、`application-local.yml`、`ProfileSafetyValidator.java`、`PlatformSettingsService.java` 及对应测试/文档 | T1 | 两开关默认值均为 `true`；`ProfileSafetyValidator` 与 `PlatformSettingsService` 不再阻止或锁定生产 Profile；任意 Profile 下可随时热切换 `false`/`true` | `ConfigurationMetadataCompletenessTest`、`ApplicationProfileConfigurationTest`、`PlatformSettingsServiceTest` 等 |

## 3. 关联入口

- [设计](../specs/2026-12-11-project-tool-trace-payload-switch-design.md)
- [实施计划](../plans/2026-12-11-project-tool-trace-payload-switch.md)
- [执行提示词](../prompts/2026-12-11-project-tool-trace-payload-switch-prompt.md)
- [实现说明](../implementation/2026-12-11-project-tool-trace-payload-switch-implementation-design.md)
- [进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)
