# 全项目活跃文档分析与整体优化待办清单

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 需求来源：用户在完成根 `README.md` 优化后，要求继续分析并整体优化项目中的其他文档，以便后续项目持续演进与协作。
- Git 基线：`1a7fee7`（承接同日已完成但未提交的根 `README.md` 优化工作包 [readme-optimization](2026-12-11-readme-optimization-checklist.md)）

> 本清单仅定义任务编号、范围、依赖、验收条件与必要门禁，不维护实时状态、验证结果或提交信息；实时进度与证据唯一入口见[进度账本](../progress/2026-12-11-project-docs-optimization-ledger.md)。

## 范围与边界

- **纳入范围**：
  - 对仓库中全部非历史活跃文档做全量事实核查与结构审计，包括：
    - 根目录协作/产品/设计/术语与站点配置：`AGENTS.md`、`PRODUCT.md`、`DESIGN.md`、`GLOSSARY.md`、`mkdocs.yml`
    - 生产与使用文档：`docs/README.md`、`docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/deployment.md`、`docs/operations.md`、`docs/skill-sandbox-endpoints.md`、`docs/tool-development-guide.md`
    - 架构、设计、路线与发布文档：`docs/technical-architecture.md`、`docs/harness-module.md`、`docs/roadmap.md`、`docs/design/console-v3/DESIGN.md`（及 `.impeccable/design.json`）、`docs/release-notes.md`
    - 模块 README：`cm-agent-core/README.md`、`cm-agent-agentscope-adapter/README.md`（并微调根 `README.md` Flyway 计数表述保持全局一致）
  - 修复直接误导或导致配置/构建失败的 P0 硬错误、消除 V2/V3 定位分裂、同步 `1a7fee7` 基线下的 Profile/DataSize/V37/V3/桌面版事实、补齐 `mkdocs.yml` 漏项并去硬编码易腐统计数字。
  - 补齐本次独立任务的需求工作包六件套并更新 [工作包索引](../README.md)。
- **严格保护边界（不改写原决定与历史事实）**：
  - 不改写已采纳的 `docs/adr/0001`、`0002`、`0003` 原文。
  - 不批量回改或迁移 `docs/superpowers/` 下既有历史工作包与 `WORKPACK-STATUS.md`。
  - 保留 `docs/harness-module.md` 第 10–12 节及 `docs/release-notes.md` 既有历史里程碑证据（仅加注冻结分割或对暴露的本机盘符脱敏）。
  - 不修改 Java 业务代码、Spring YAML 运行时资源或数据库迁移脚本；不执行 Git 提交、推送或部署。

## 任务表

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
| --- | --- | --- | --- | --- | --- |
| `T0` | 全仓盘点活跃文档、测试断言与跨文档锚点 | 全部 20+ 活跃文档、`DynamicToolDocumentationContractTest.java`、`ConfigurationMetadataCompletenessTest.java`、`console-core.test.cjs` | 无 | 产生产/使用类与架构/根/模块类双维度完整审计清单，明确 P0/P1/P2 问题与保护边界 | 源码/配置对照 + `git grep` + 全仓链接扫描 |
| `T1` | 优化根文档、文档入口与 MkDocs 站点导航 | `AGENTS.md`、`PRODUCT.md`、`DESIGN.md`、`GLOSSARY.md`、`docs/README.md`、`mkdocs.yml` | `T0` | 修复 `PRODUCT.md` 坏锚点；同步 Profile/模块/V3 入口/离线桌面版；明确定位根 `DESIGN.md` 为 V2；补全 `mkdocs.yml` 5 项遗漏文档 | 逐项核对 + 链接检查 |
| `T2` | 修复配置说明、全量配置参考与部署指南硬错误并同步最新基线 | `docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/deployment.md` | `T0` | 修复 `CM_AGENT_LOCAL_PROJECTS_*`、`cm-agent.approval-expiry`、`spring-boot:repackage`、附录三 `example.http-tool.*`、V37 上限与 DataSize；移除过期工作树快照；恢复 `DynamicToolDocumentationContractTest` 全部契约关键词 | `DynamicToolDocumentationContractTest` + 源码核对 |
| `T3` | 优化运维说明、技能沙箱端点与工具开发指南 | `docs/operations.md`、`docs/skill-sandbox-endpoints.md`、`docs/tool-development-guide.md` | `T2` | 修复 HTTP Secret `<tenantId>\|<secretRef>` 复合键、MCP 错指锚点、离线 PG16 迁移数（37）、个人盘符/IP 流水账；补齐 V3 入口、热生效与桌面形态对比表 | `DynamicToolDocumentationContractTest` + 链接检查 |
| `T4` | 同步架构、Harness、路线图、V3 视觉规范、发布说明与模块 README | `docs/technical-architecture.md`、`docs/harness-module.md`、`docs/roadmap.md`、`docs/design/console-v3/DESIGN.md` + `design.json`、`docs/release-notes.md`、`cm-agent-core/README.md`、`cm-agent-agentscope-adapter/README.md`、`README.md` | `T1`, `T2`, `T3` | 消除 Core/Adapter 硬编码类统计与自相矛盾；修复 `RunStatus`/`MessageContentType`/Harness V37 上限；补齐发布说明 12 月重大条目并脱敏本机盘符；保留所有既有锚点与历史证据 | 源码核对 + `console-core.test.cjs` |
| `T5` | 生成本次任务六份工作包文档并更新索引 | `docs/superpowers/*/*2026-12-11-project-docs-optimization*`、`docs/superpowers/README.md` | `T4` | 六份文档日期、主题、修订与模式一致，严格遵守单一状态源规则 | 相对链接校验 + 契约检查 |
| `T6` | 执行全仓文档链接/锚点校验、前端单测与后端文档契约测试 | 全部受影响文档与测试套件 | `T1`–`T5` | 全部活跃文档及新增工作包站内相对链接与锚点零失败；`mkdocs.yml` 覆盖全部核心活文档；`console-core.test.cjs` 与 `DynamicToolDocumentationContractTest` 全部通过；无敏感凭据泄露 | PowerShell 链接/导航检查 + `node --test` + `mvn test` |

## 必要门禁

1. **自动化契约测试门禁**：`DynamicToolDocumentationContractTest` 与 `console-core.test.cjs` 必须全部通过。
2. **链接与站点导航门禁**：全部活跃文档及新增工作包的站内相对链接与锚点必须零失败；核心 `docs/` 活文档（非 `superpowers`）须全部挂入 `mkdocs.yml` 导航。
3. **安全与历史保护门禁**：不读取 `.env`、不写入任何真实密钥/密码/盘符私密路径；不改写 ADR 或历史工作包原文。

## 关联文档

- [设计说明](../specs/2026-12-11-project-docs-optimization-design.md)
- [实施计划](../plans/2026-12-11-project-docs-optimization.md)
- [执行提示词](../prompts/2026-12-11-project-docs-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-project-docs-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-project-docs-optimization-ledger.md)
