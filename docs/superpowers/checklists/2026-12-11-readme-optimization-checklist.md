# 根 README.md 分析与优化待办清单

- 日期：2026-12-11
- 主题：`readme-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 需求来源：用户要求分析当前项目的根 `README.md` 并进行优化。
- Git 基线：`1a7fee7`（`refactor: 收敛服务端配置与 Profile 分层并移除历史桥接变量`）

> 本清单仅定义任务编号、范围、依赖、验收条件与必要门禁，不维护实时状态、验证结果或提交信息；实时进度与证据唯一入口见[进度账本](../progress/2026-12-11-readme-optimization-ledger.md)。

## 范围与边界

- **纳入范围**：
  - 核查根 [README.md](../../../README.md) 与当前代码、配置文件、权威专项文档及测试断言之间的差异。
  - 重构并优化根 `README.md` 的信息架构、快速开始体验、最新能力同步、模块全景与文档导航，严守根 README 作为“产品概览、快速启动与当前能力摘要”的定位。
  - 补齐本任务的六份中文需求工作包文档并更新[工作包索引](../README.md)。
- **不在范围**：
  - 修改 Java / JS 业务代码、配置基线或数据库迁移。
  - 改写 `docs/configuration.md`、`docs/operations.md`、`docs/release-notes.md` 等专项文档（本次不涉及运行期或发布行为变化）。
  - 执行 Git 提交、推送、部署或远程 Rocky Linux 容器集成测试。

## 核实事实与假设

- **已核实事实**：
  - [AGENTS.md](../../../AGENTS.md#L94) 引用 `README.md#服务访问与控制台`，且第 85、186 行引用 `README.md` 中的 AgentScope Studio 本地调试约定。
  - [console-core.test.cjs](../../../cm-agent-console/src/test/js/console-core.test.cjs#L549-L559) 直接读取根 `README.md` 并断言不匹配 `/不提供编辑、删除/`。
  - [ConsoleController.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/ConsoleController.java#L55-L88) 已下线 V3 独立项目管理页 `/console/v3/projects.html`，改为 302 兼容重定向至 `/console/v3/chat.html`；V3 固定短路径包含 `settings`。
  - [application.yml](../../../cm-agent-server/src/main/resources/application.yml#L61-L70) 与 [application-local.yml](../../../cm-agent-server/src/main/resources/application-local.yml#L1-L34) 已收敛为 `local`/`test`/`production`（分组别名 `prod`/`supabase`），`local` 自动可选加载仓库根目录 `.env`，并支持 `DataSize` 大小单位。
  - 仓库新增 Windows 离线单机桌面外壳 [cm-agent-desktop/package.json](../../../cm-agent-desktop/package.json)（Electron 35 + 内嵌 PostgreSQL 16 + Java 21）与 MkDocs Material 站点配置 [mkdocs.yml](../../../mkdocs.yml)。
- **默认模式假设（`mode=default`）**：
  - 用户要求直接完成分析与文档优化落地，因此按文档治理 [ADR 0001](../../adr/0001-documentation-governance.md) 收拢过程细节至对应专项文档链接，而不另行保留过时历史验收流水账。
  - 未涉及发布行为或代码行为变更，因此不修改 `docs/release-notes.md`。

## 任务表

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
| --- | --- | --- | --- | --- | --- |
| `T0` | 核查现状并识别 `README.md` 问题与外部契约 | `README.md`、`AGENTS.md`、`PRODUCT.md`、`docs/README.md`、`application*.yml`、`ConsoleController.java`、`console-core.test.cjs` | 无 | 明确列出信息架构、过期事实、缺失能力、测试断言与锚点约束 | 源码/文档复核与 `git grep` |
| `T1` | 重构并优化根 `README.md` | `README.md` | `T0` | 信息架构清晰；修复 V3 项目页、Profile/配置分层等过期表述；补全模块全景与桌面版说明；保留 `#服务访问与控制台`、Studio 约定与未发布边界标注；无敏感凭据 | 逐节人工对照 + 链接/锚点校验脚本 |
| `T2` | 生成六份工作包文档并更新工作包索引 | `docs/superpowers/*/*2026-12-11-readme-optimization*`、`docs/superpowers/README.md` | `T1` | 六份文档职责清晰、修订与模式一致、仅账本记录实时状态与验证结果，索引含可解析链接 | 相对链接检查 + 契约核对 |
| `T3` | 执行受影响校验与自动化测试 | `README.md`、`cm-agent-console/src/test/js/console-core.test.cjs`、`docs/superpowers/` | `T1`, `T2` | `README.md` 与工作包内全部本地相对链接及目标标题锚点有效；`console-core.test.cjs` 执行通过；无敏感信息泄露 | PowerShell 链接/锚点校验脚本 + `node --test` + `git diff` 复查 |

## 必要门禁

1. **契约兼容门禁**：`AGENTS.md` 引用的 `#服务访问与控制台` 锚点及 AgentScope Studio 调试说明必须有效；`console-core.test.cjs` 断言必须通过。
2. **安全与事实边界门禁**：文档不得包含真实 JWT Secret、数据库密码、AES 主密钥、API Key 或真实生产 JDBC URL；默认关闭及未公开发布能力必须显式标注。
3. **链接完整性门禁**：`README.md` 与新增工作包文档的全部站内相对路径及锚点必须可解析。

## 关联文档

- [设计说明](../specs/2026-12-11-readme-optimization-design.md)
- [实施计划](../plans/2026-12-11-readme-optimization.md)
- [执行提示词](../prompts/2026-12-11-readme-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-readme-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-readme-optimization-ledger.md)
