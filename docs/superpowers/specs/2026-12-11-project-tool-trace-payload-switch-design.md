# 项目工具调用轨迹载荷显式开关设计

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：`7426ab0`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)

## 1. 背景与目标

项目工具（`project_*` / `client_project_*`）原设计将工具调用入参与返回值在运行轨迹中折叠为固定占位文案（`项目工具参数已保护，详细内容请在工作区预览` 与 `本地项目工具已完成，请在项目面板查看操作状态` / `设备项目工具已完成，请在项目面板查看结果`），以防止源码正文与补丁进入普通 `run_tool_calls` 表或会话消息块。

但在本地开发、桌面离线单机版或内部排障场景下，用户需要直接观测模型传入的目录/文件参数与工具返回结果。本方案采用**显式配置开关（方案 A）**，兼顾非生产可观测性与多租户生产安全基线。

## 2. 方案与关键决策

| 决策编号 | 决定事项 | 依据与取舍 | 影响 |
|---|---|---|---|
| D1 | 新增两个独立布尔配置 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload`，均默认 `true`（`R0` 曾默认 `false`，`R1` 依用户明确指令改为默认不隐藏） | 分别对应服务端本地项目与配对设备项目两条独立配置域；开箱直接展示真实入参与返回 JSON，有隔离需求时可随时关闭 | 默认直接透出载荷；旧 `ProjectRuntimeContext` 四参手工构造器测试仍保持 `false` 兼容 |
| D2 | 在 `ProjectRuntimeContext` 传递 `exposeToolTracePayload`，并在 `LocalProjectTools`/`ClientProjectTools` 用 `BooleanSupplier`/属性实时读取；纳入 `PlatformSettingsService`（`clients` 分组）支持 V3 系统配置页热生效 | 使开关既可通过 `application-local.yml` / `.env` / `desktop-override.properties` 设置，也可在 V3 控制台「系统配置」在线随时热切换关闭或开启 | 单轮开始后上下文固定；热改立即影响新发起的工具与运行 |
| D3 | （**R1 已取消生产锁定**；`R0` 曾设严格生产双门禁，现 `ProfileSafetyValidator` 不再拦截，`PlatformSettingsService` 中 `prodForbiddenWhenTrue = false`） | 用户明确要求“默认值修改成不隐藏，同时去掉其它限制，随时可以开启和关闭”；取消环境维度硬阻止，由部署者与管理员自主控制热开关 | 任意 Profile 下均可随时热切换 `false`/`true` |
| D4 | 透出载荷仍保留 `AgentScopeToolBridge#displayPayload` 限长与 `RunExecutionService#redactTracePayload`（`SensitiveDataRedactor` 基础脱敏 + 12,000 字截断）；HIGH 审批暂停摘要继续仅公开 `operationId/version/digest` | 防止因开启项目轨迹调试而意外在页面/数据库泄露密码、Token、URL 或破坏审批精确性边界 | 仅取消固定占位折叠，不削弱通用密钥脱敏 |

## 3. R1 修订差异（2026-12-11）

| 差异编号 | 类别 | 调整前后 | 来源/依据 | 影响范围 |
|---|---|---|---|---|
| R1-1 | 调整 | 两开关默认值由 `false` 改为 `true`（默认不隐藏），`application-local.yml` 环境变量默认回退改为 `true` | 用户明确指示“默认值修改成不隐藏” | `T3`、`LocalProjectProperties`、`ClientProjectProperties`、`application-local.yml` |
| R1-2 | 取消限制 | 撤销 `ProfileSafetyValidator` 启动期拦截，将 `PlatformSettingsService` 中两开关的 `prodForbiddenWhenTrue` 改为 `false`，所有环境均可随时热切换开启与关闭 | 用户明确指示“同时去掉其它限制，随时可以开启和关闭” | `T3`、`ProfileSafetyValidator`、`PlatformSettingsService`、对应测试与文档 |

## 4. 验收标准

1. 默认开启时（`true`）：`LocalProjectProperties` / `ClientProjectProperties` 默认 `true`，开启状态下工具调用轨迹直接展示真实入参与返回 JSON（仍受基础脱敏与 12,000 字截断保护）。
2. 随时切换关闭时（`false`）：无论通过配置、环境变量还是 V3 热配置切换为 `false`，`AgentScopeToolBridge`、`LocalProjectTools` 与 `ClientProjectTools` 立即恢复折叠为固定占位提示，且可随时切换回 `true`。
3. 无 Profile 限制：`ProfileSafetyValidator` 与 `PlatformSettingsService` 在 `local`、`test`、`production`、`prod`、`supabase` 下均允许该开关为 `true` 或 `false`，`ConfigurationMetadataCompletenessTest` 校验默认值为 `true`。

## 5. 关联文档

- [待办清单](../checklists/2026-12-11-project-tool-trace-payload-switch-checklist.md)
- [实施计划](../plans/2026-12-11-project-tool-trace-payload-switch.md)
- [执行提示词](../prompts/2026-12-11-project-tool-trace-payload-switch-prompt.md)
- [实现说明](../implementation/2026-12-11-project-tool-trace-payload-switch-implementation-design.md)
- [进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)
