# 根 README.md 分析与优化实施计划

- 日期：2026-12-11
- 主题：`readme-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`1a7fee7`

> 本计划仅描述实施顺序、涉及文件、依赖与验证方法，不记录执行结果、完成状态或提交事实；实时状态与证据见[进度账本](../progress/2026-12-11-readme-optimization-ledger.md)。

## 实施步骤

### 1. `T0` 现状分析与事实核查
- **操作**：
  1. 通读根 `README.md`、`AGENTS.md`、`PRODUCT.md`、`docs/README.md`、`docs/adr/0001-documentation-governance.md` 及根/模块 `pom.xml`。
  2. 通过 `git grep` 排查全仓对 `README.md` 的锚点引用与自动化测试读取断言。
  3. 对照最新配置（`cm-agent-server/src/main/resources/application*.yml`）、控制台路由（`ConsoleController.java`）、桌面端配置（`cm-agent-desktop/package.json`）与专项文档标题清单，建立偏差清单。
- **依赖**：无。
- **预期验证**：确认外部锚点清单、测试断言条件及过期事实列表。

### 2. `T1` 重构并重写根 `README.md`
- **涉及文件**：`README.md`。
- **操作**：
  1. 按设计说明中的 8 段标准结构重写 `README.md`：顶部定位与核心特性 → 快速开始 → 服务访问与控制台 → 核心能力与治理边界 → 系统架构与模块说明 → 技术栈与开发约定 → 交付状态与边界 → 文档导航与协议。
  2. 同步最新事实：Profile 分层收敛与 `.env`、`DataSize` 支持、V3 下线独立项目管理页与系统配置页、Windows 离线单机桌面版、完整 9 个 Maven 模块 + 桌面壳清单、Apache License 2.0。
  3. 保留外部依赖锚点（`#服务访问与控制台`）、AgentScope Studio 本地调试约定、关键依赖版本隔离说明（MCP 2.0.0 vs 0.17.0、Testcontainers 1.21.0、Lombok 双注解处理器）与所有默认关闭/未发布边界提示。
- **依赖**：`T0`。
- **预期验证**：结构对照设计说明检查，确认无敏感凭据、无过期表述。

### 3. `T2` 生成工作包六件套并登记索引
- **涉及文件**：
  - `docs/superpowers/checklists/2026-12-11-readme-optimization-checklist.md`
  - `docs/superpowers/specs/2026-12-11-readme-optimization-design.md`
  - `docs/superpowers/plans/2026-12-11-readme-optimization.md`
  - `docs/superpowers/prompts/2026-12-11-readme-optimization-prompt.md`
  - `docs/superpowers/implementation/2026-12-11-readme-optimization-implementation-design.md`
  - `docs/superpowers/progress/2026-12-11-readme-optimization-ledger.md`
  - `docs/superpowers/README.md`
- **操作**：按 `requirement-workpack` 单一状态源契约创建六份文档，并在 `docs/superpowers/README.md` 顶部补充本主题索引入口。
- **依赖**：`T1`。
- **预期验证**：六份文档日期、主题、修订号、模式与任务编号一致，仅账本记录状态与测试结果。

### 4. `T3` 链接校验、测试验证与敏感信息复查
- **操作**：
  1. 执行 PowerShell 校验脚本，验证 `README.md` 与新增 6 份工作包文档中所有站内相对链接与 `#锚点` 是否可解析到真实文件和对应标题。
  2. 执行 `node --test cm-agent-console/src/test/js/console-core.test.cjs` 验证前端测试对 `README.md` 的断言通过。
  3. 检查 `git status --short` 与 `git diff --stat`，确认无无关脏文件改动、无敏感信息泄露，并将全部真实命令结果回写至进度账本。
- **依赖**：`T1`、`T2`。
- **预期验证**：全部链接与锚点解析成功，`console-core.test.cjs` 全量通过。

## 关联文档

- [待办清单](../checklists/2026-12-11-readme-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-readme-optimization-design.md)
- [执行提示词](../prompts/2026-12-11-readme-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-readme-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-readme-optimization-ledger.md)
