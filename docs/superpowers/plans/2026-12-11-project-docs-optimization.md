# 全项目活跃文档分析与整体优化实施计划

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`1a7fee7`

> 本计划仅描述实施顺序、涉及文件、依赖与预期验证方法，不记录执行结果、完成状态或提交事实；实时状态与证据见[进度账本](../progress/2026-12-11-project-docs-optimization-ledger.md)。

## 实施顺序

1. **`T0` 全仓文档与代码基线审计**（依赖：无）
   - 盘点全部非历史活跃文档、测试中的文档读取断言（`DynamicToolDocumentationContractTest`、`ConfigurationMetadataCompletenessTest`、`console-core.test.cjs`）及全仓跨文档 `#anchor` 引用。
   - 并行执行两组只读深度审计：生产使用类 5 份文档与根/架构/产品/模块/站点 13 份文档，汇总 P0/P1/P2 问题与保护边界。
2. **`T1` 根目录、总入口与站点导航优化**（依赖：`T0`）
   - 涉及文件：`AGENTS.md`、`PRODUCT.md`、`DESIGN.md`、`GLOSSARY.md`、`docs/README.md`、`mkdocs.yml`。
   - 动作：修正 `AGENTS.md` Profile/模块/命令；修复 `PRODUCT.md` 坏锚点并同步 V3 与桌面版；明确定位根 `DESIGN.md` 为 V2 并互链 V3 规范；扩充 `GLOSSARY.md` 高频核心术语；补齐 `docs/README.md` 与 `mkdocs.yml` 遗漏导航项。
3. **`T2` 配置说明、全量配置参考与部署指南修复优化**（依赖：`T0`）
   - 涉及文件：`docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/deployment.md`。
   - 动作：修正 6 处配置参考漂移（含附录三）；修正 `deployment.md` 可执行 JAR 打包命令（`spring-boot:repackage`）与 V37 迁移清单；重构 `configuration.md` 顶部导航、以“内置配置层次与单位约定”替代过时脏工作树快照、修正环境变量/键名/V37 上限与 DataSize，并恢复 `"JSON Pointer"` 契约说明。
4. **`T3` 运维说明、技能沙箱端点与工具开发指南修复优化**（依赖：`T2`）
   - 涉及文件：`docs/operations.md`、`docs/skill-sandbox-endpoints.md`、`docs/tool-development-guide.md`。
   - 动作：清理 `operations.md` 个人联调流水账、修正 Flyway 37 个迁移计数与 V3/Electron 桌面版差异并新增 V3 系统配置/运行页排障节；结构化重构 `skill-sandbox-endpoints.md`；修复 `tool-development-guide.md` HTTP Secret `<tenantId>|<secretRef>` 复合键与错指 MCP 锚点并替换硬编码盘符。
5. **`T4` 架构、Harness、路线图、V3 视觉规范、发布说明与模块 README 同步**（依赖：`T1`、`T2`、`T3`）
   - 涉及文件：`docs/technical-architecture.md`、`docs/harness-module.md`、`docs/roadmap.md`、`docs/design/console-v3/DESIGN.md`、`docs/design/console-v3/.impeccable/design.json`、`docs/release-notes.md`、`cm-agent-core/README.md`、`cm-agent-agentscope-adapter/README.md`、`README.md`。
   - 动作：全面对齐 `1a7fee7` 架构与模块事实、去硬编码统计计数、修复 Core 枚举/Adapter 自相矛盾/Harness V37 上限、拆分 V3 视觉规范长段并补近期界面、补齐发布说明 12 月条目并脱敏私有盘符、统一根 `README.md` Flyway 计数表述。
6. **`T5` 工作包建档与索引登记**（依赖：`T4`）
   - 涉及文件：`docs/superpowers/*/*2026-12-11-project-docs-optimization*`、`docs/superpowers/README.md`。
   - 动作：按 `requirement-workpack` 单一状态源契约创建六件套并在 `docs/superpowers/README.md` 顶部补充索引。
7. **`T6` 全量校验与自动化契约测试**（依赖：`T1`–`T5`）
   - 预期验证：
     - PowerShell 脚本校验全部活跃文档与新增工作包的站内相对链接/标题锚点，以及 `mkdocs.yml` 对核心 `docs/` 文档的导航覆盖。
     - 运行 `node --test cm-agent-console/src/test/js/console-core.test.cjs`。
     - 运行 `mvn -pl cm-agent-server -Dtest=DynamicToolDocumentationContractTest test`。
     - 检查 `git status --short`、`git diff --stat` 与敏感信息扫描，并将真实命令输出回写至进度账本。

## 关联文档

- [待办清单](../checklists/2026-12-11-project-docs-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-project-docs-optimization-design.md)
- [执行提示词](../prompts/2026-12-11-project-docs-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-project-docs-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-project-docs-optimization-ledger.md)
