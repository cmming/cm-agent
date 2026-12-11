# 全项目活跃文档分析与整体优化执行提示词

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`

> 说明：本文件仅保存 `R0` 修订可追溯的执行输入；生成或阅读本提示词不构成新的执行、提交、推送或部署授权。实时状态与验证证据见[进度账本](../progress/2026-12-11-project-docs-optimization-ledger.md)。

```text
仓库路径：f:\java\cm-agent
需求主题：继续分析并整体优化项目中的其他活跃文档，提升后续项目持续演进与协作效率
当前修订：R0（工作模式：mode=default）
关联文档：
- 待办清单：docs/superpowers/checklists/2026-12-11-project-docs-optimization-checklist.md
- 设计说明：docs/superpowers/specs/2026-12-11-project-docs-optimization-design.md
- 实施计划：docs/superpowers/plans/2026-12-11-project-docs-optimization.md
- 实现说明：docs/superpowers/implementation/2026-12-11-project-docs-optimization-implementation-design.md
- 进度账本：docs/superpowers/progress/2026-12-11-project-docs-optimization-ledger.md

执行要求：
1. 严格遵守 AGENTS.md、docs/README.md（当前事实来源矩阵）与 docs/adr/0001-documentation-governance.md 规范。
2. 工作模式为 mode=default：依据 HEAD 1a7fee7 源码、配置、迁移脚本与已确认文档自主推进，合理工程与文案细节自主决策并记录于设计/账本。
3. 任务范围覆盖 T0–T6：
   - 根目录与站点：AGENTS.md、PRODUCT.md、DESIGN.md（明确定位 V2）、GLOSSARY.md、docs/README.md、mkdocs.yml。
   - 生产与使用文档：docs/configuration.md、docs/application-custom-reference.yml、docs/deployment.md、docs/operations.md、docs/skill-sandbox-endpoints.md、docs/tool-development-guide.md。
   - 架构、设计、路线、发布与模块文档：docs/technical-architecture.md、docs/harness-module.md、docs/roadmap.md、docs/design/console-v3/DESIGN.md（及 .impeccable/design.json）、docs/release-notes.md、cm-agent-core/README.md、cm-agent-agentscope-adapter/README.md（及微调 README.md 迁移计数保持全局一致）。
   - 工作包建档与全量验证：维护本次六件套并登记至 docs/superpowers/README.md，执行链接/锚点/导航覆盖校验以及前端与后端文档契约测试。
4. 保护与安全约束：
   - 严禁读取仓库根目录 .env 或写入任何真实密钥、密码、API Key、生产 JDBC URL 或个人盘符/IP 信息。
   - 严禁改写 docs/adr/0001..0003 原决定与 docs/superpowers/ 历史工作包原文；保留既有历史里程碑证据与全部被外部引用的锚点。
   - 严禁修改 Java 业务源码、Spring YAML 运行资源或 Flyway SQL；不执行 git commit、git push 或部署。
   - 确保 DynamicToolDocumentationContractTest 与 console-core.test.cjs 全部通过。
5. 交付要求：
   - 实时任务状态、实际命令结果、测试证据与未提交状态仅写入进度账本。
   - 按 AGENTS.md 五段最终输出格式汇报结果，并附带工作包问答入口。
```

## 关联文档

- [待办清单](../checklists/2026-12-11-project-docs-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-project-docs-optimization-design.md)
- [实施计划](../plans/2026-12-11-project-docs-optimization.md)
- [实现说明](../implementation/2026-12-11-project-docs-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-project-docs-optimization-ledger.md)
