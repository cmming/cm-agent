# V3 聊天页「文件与资料」第一期改造执行提示词

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase1.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase1-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)

```text
仓库：f:\java\cm-agent
任务主题：2026-11-30-v3-chat-files-panel-phase1（R0，mode=default）
参考文档：
- 待办清单：docs/superpowers/checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md
- 设计：docs/superpowers/specs/2026-11-30-v3-chat-files-panel-phase1-design.md
- 实施计划：docs/superpowers/plans/2026-11-30-v3-chat-files-panel-phase1.md
- 进度账本（唯一状态与证据入口）：docs/superpowers/progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md

范围与已确认决定：
- 仅实施第一期纯前端改造（T1～T6），不修改后端 Java 业务代码、数据库迁移或 V1/V2 控制台。
- 遵循 D1（项目会话规划额外参考文件，但第一期仅预留双槽位结构并诚实提示后续开放，不伪造未实现能力）、D2（普通会话参考资料首条消息后固定，不允许中途更换）、D3（先做第一期）。
- 遵循仓库 AGENTS.md 及 V3 设计规范（docs/design/console-v3/DESIGN.md）：全部新增注释与文档使用中文，保护工作区已有无关修改（cm-agent-server/src/main/resources/application*.yml），不新增浏览器持久化存储，不泄露任何敏感信息。
- 当前工作模式为 mode=default：合理工程细节自主判断并记录假设，不向用户逐步请示。

按依赖顺序执行 T1 -> T2 -> T3 -> T4 -> T5 -> T6：
1. 统一 body.dataset.chatScope 单一模式来源，结构化普通会话参考资料卡片，修复 220px 垂直留白与消息加载结束后 #chatWorkspaceNew 仍被误禁用的问题。
2. 增强 project-file-preview.js（来源标签、D1 边界提示、无冗余 LIST 请求的 focusSearch(query)）。
3. 重构 chat-workspace.js 与 chat-workspace.css：文件标签统一为“文件与资料”双槽位，输入栏按钮改为上下文弹出菜单，工作台“当前项目文件”与搜索收口至页内面板并保留外链清理。
4. 同步 11 个 V3 HTML 缓存版本号及 V3 设计文档。
5. 补充前端单测与资源测试，执行：
   - node --test cm-agent-console/src/test/js/*.test.cjs
   - 在 JDK 21 环境下执行 mvn -pl cm-agent-console test
6. 仅将实时状态、命令结果、验证证据与未提交状态写回进度账本，在实现说明中记录实际改动与差异，并更新 docs/superpowers/README.md 索引。不执行 Git 提交、推送或远端部署。
```

说明：生成本提示词文件本身不代表已执行其中命令；实际执行状态与验证结果统一记录在 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)。
