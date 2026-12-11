# 根 README.md 分析与优化执行提示词

- 日期：2026-12-11
- 主题：`readme-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`

> 说明：本文件仅保存 `R0` 修订可追溯的执行输入；生成或阅读本提示词不构成新的执行、提交、推送或部署授权。实时状态与验证证据见[进度账本](../progress/2026-12-11-readme-optimization-ledger.md)。

```text
仓库路径：f:\java\cm-agent
需求主题：分析并优化当前项目根目录的 README.md 文档
当前修订：R0（工作模式：mode=default）
关联文档：
- 待办清单：docs/superpowers/checklists/2026-12-11-readme-optimization-checklist.md
- 设计说明：docs/superpowers/specs/2026-12-11-readme-optimization-design.md
- 实施计划：docs/superpowers/plans/2026-12-11-readme-optimization.md
- 实现说明：docs/superpowers/implementation/2026-12-11-readme-optimization-implementation-design.md
- 进度账本：docs/superpowers/progress/2026-12-11-readme-optimization-ledger.md

执行要求：
1. 严格遵守仓库根目录 AGENTS.md、docs/README.md（当前事实来源矩阵）与 docs/adr/0001-documentation-governance.md 规范。
2. 工作模式为 mode=default：依据已核实的仓库代码、配置与专项文档自主决策并记录假设，不主动暂停征询普通方案选择；如遇无法核实的外部状态则记录为未验证项。
3. 任务范围覆盖 T0–T3：
   - T0：核查 README.md 与源码/配置/路由/专项文档的偏差以及全仓锚点引用与测试断言。
   - T1：按设计说明重构并优化根 README.md，修复 V3 独立项目管理页已下线与最新 Profile 分层收敛等过期内容，补充模块全景、Windows 离线桌面版与核心能力边界表，收敛冗长历史细节至 docs/ 权威文档链接。
   - T2：维护六份工作包文档并更新 docs/superpowers/README.md 索引，严格遵守单一状态源规则（仅进度账本记录任务状态、验证命令结果与提交状态）。
   - T3：校验 README.md 与工作包文档中的全部本地相对链接和标题锚点，运行 node --test cm-agent-console/src/test/js/console-core.test.cjs 验证测试断言，并复查 git diff 无敏感凭据泄露。
4. 关键兼容与安全约束：
   - 必须保留二级标题「服务访问与控制台」（对应 AGENTS.md#L94 的锚点引用）及 AgentScope Studio 本地调试约定。
   - 不得出现导致 console-core.test.cjs 失败的违规表述（不得匹配 /不提供编辑、删除/）。
   - 不得读取或写入任何真实 .env 密钥、JWT secret、数据库密码、AES 主密钥或生产 JDBC URL；所有凭据示例仅使用占位符。
   - 显式标注默认关闭与未公开发布能力，不夸大验收范围。
5. 交付要求：
   - 所有执行状态、命令结果、链接校验结论与未提交状态只写入进度账本，不复制到其余五份文档。
   - 不改动业务代码、数据库迁移或无关脏文件；不执行 git commit、git push 或外部部署（除非用户另行明确指令）。
   - 按 AGENTS.md 规定的五段最终输出格式汇报结果。
```

## 关联文档

- [待办清单](../checklists/2026-12-11-readme-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-readme-optimization-design.md)
- [实施计划](../plans/2026-12-11-readme-optimization.md)
- [实现说明](../implementation/2026-12-11-readme-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-readme-optimization-ledger.md)
