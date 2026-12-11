# 项目工具调用轨迹载荷显式开关进度账本

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：`7426ab0`（分支 `master`）
- 提交与发布状态：**已随本次本地提交入库（提交号以 `git log -1` 为准），尚未推送至远端 GitHub 仓库**

## 1. 任务实时状态

| 编号 | 任务摘要 | 当前状态 | 说明与证据 |
|---|---|---|---|
| T0 | 扩展 `ProjectRuntimeContext` 与 `AgentScopeToolBridge` 透出开关 | 完成 | `cm-agent-core`（213/213）与 `cm-agent-agentscope-adapter`（192 项运行：0 Failures/0 Errors，5 项既有环境跳过）测试全部通过 |
| T1 | 落地服务端配置、生产门禁、运行服务透传与 V3 热配置 | 完成 | 服务端定向测试套件 8 个测试类共 96 项全部通过（含元数据中文校验、Profile 门禁、热生效与本地项目工具测试） |
| T2 | 同步配置文档、发布说明与工作包链接校验 | 完成 | 9 份相关文档相对链接校验通过（`ALL_LINKS_OK: 9`），`git status --short` 仅含本任务改动 |
| T3 | 将默认值改为 `true` 并取消 Profile 限制（`R1`） | 完成 | 两开关默认值均改为 `true`；已移除 `ProfileSafetyValidator` 与 `prodForbiddenWhenTrue` 限制；全量 Core/Adapter 与 Server 定向套件在 `R1` 后全部重跑通过 |

## 2. 决定与假设记录

- D1–D5 自主决定与 `R1` 修订差异（`mode=default`）：详见[设计文档](../specs/2026-12-11-project-tool-trace-payload-switch-design.md#2-方案与关键决策)。

## 3. 验证命令与结果（实时记录）

| 验证项 | 命令 | 结果与真实观察 |
|---|---|---|
| Core 与 Adapter 全量测试（`R1` 终态复跑，JDK 21 `F:\java21`） | `mvn -B -pl cm-agent-core,cm-agent-agentscope-adapter -am test` | 退出码 `0`：`cm-agent-core` 213 项全部通过；`cm-agent-agentscope-adapter` 192 项（0 Failures，0 Errors，5 项既有条件跳过） |
| Server 定向测试套件（`R1` 终态复跑，JDK 21 `F:\java21`） | `mvn -B -pl cm-agent-server -am "-Dtest=ConfigurationMetadataCompletenessTest,ApplicationProfileConfigurationTest,PlatformSettingsServiceTest,SystemSettingsControllerTest,LocalProjectToolsTest,LocalProjectRunServiceTest,ClientProjectRunServiceTest,WindowsPilotLauncherTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` | 退出码 `0`：共 96 项全部通过（`ApplicationProfileConfigurationTest` 48、`ConfigurationMetadataCompletenessTest` 2、`ClientProjectRunServiceTest` 4、`LocalProjectRunServiceTest` 7、`LocalProjectToolsTest` 13、`PlatformSettingsServiceTest` 7、`SystemSettingsControllerTest` 5、`WindowsPilotLauncherTest` 10） |
| 相对 Markdown 链接校验（`R1`） | Python 脚本检查 9 份相关文档相对路径 | 退出码 `0`，输出 `ALL_LINKS_OK: 9` |
| 工作树状态检查（`R1`） | `git status --short` | 退出码 `0`，仅含本次 22 个修改文件和 6 个新增工作包文件，无敏感凭据或构建产物 |

## 4. 遗留问题与外部限制

- 本次本地桌面端 UI 视觉联调及全仓库含 Docker/Testcontainers 的持久化测试未在本轮执行，以当前模块单元测试与配置元数据测试覆盖本次变更契约。

## 5. 关联文档

- [待办清单](../checklists/2026-12-11-project-tool-trace-payload-switch-checklist.md)
- [设计](../specs/2026-12-11-project-tool-trace-payload-switch-design.md)
- [实施计划](../plans/2026-12-11-project-tool-trace-payload-switch.md)
- [执行提示词](../prompts/2026-12-11-project-tool-trace-payload-switch-prompt.md)
- [实现说明](../implementation/2026-12-11-project-tool-trace-payload-switch-implementation-design.md)
