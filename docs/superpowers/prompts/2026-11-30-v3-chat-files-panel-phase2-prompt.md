# V3 普通会话参考资料只读列表与预览（第二期）执行提示词

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase2-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase2.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase2-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)

```text
仓库：f:\java\cm-agent
任务主题：2026-11-30-v3-chat-files-panel-phase2（R0，mode=default）
参考文档：
- 待办清单：docs/superpowers/checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md
- 设计：docs/superpowers/specs/2026-11-30-v3-chat-files-panel-phase2-design.md
- 实施计划：docs/superpowers/plans/2026-11-30-v3-chat-files-panel-phase2.md
- 进度账本（唯一状态与证据入口）：docs/superpowers/progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md

范围与约束：
- 仅实施第二期（T1～T6）：普通会话参考资料只读文件列表、搜索与脱敏文本片段预览（后端受控接口 + 前端复用双栏预览组件 + 完整前后端测试 + 六件套文档）。
- 严格遵循 D2（普通会话首条消息后参考资料不可中途更换），所有新增接口均为只读 GET 且设置 Cache-Control: no-store。
- 严格遵守 AGENTS.md 的安全、多租户、审计、错误诊断与中文 JavaDoc/注释规范：tenant/principal 仅来自认证上下文；列表与搜索不扫盘；文本复用 WorkspaceContextFiles / WorkspaceImportStorage(+READ 租约) 与 SensitiveDataRedactor 脱敏；异常与拒绝统一 errorId、脱敏日志和严格审计；不修改现有 application*.yml 脏文件，不改动数据库迁移与 V1/V2 页面，不执行 Git 提交、推送或部署。
- 当前工作模式为 mode=default：合理工程细节自主判断并记录假设。

按顺序执行 T1 -> T6：
1. 实现 WorkspacePreviewService 与 WorkspaceSelectionController 的会话/草稿只读预览接口。
2. 扩展 project-file-preview.js/.css 支持 source="workspace" 与 variant="workspace"（避免与项目面板输入 ID 冲突），接入 chat-workspace.js 与 app.js，同步 11 个 V3 HTML 缓存版本与 V3 DESIGN.md。
3. 编写并运行后端测试（JDK 21）：
   - mvn -pl cm-agent-server -am "-Dtest=WorkspacePreviewServiceTest,WorkspacePreviewControllerTest,WorkspaceContextServiceTest,ConsoleControllerRoutingTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
   - mvn -pl cm-agent-console test
4. 运行全量前端单测与本地预览实屏检查：
   - node --test cm-agent-console/src/test/js/*.test.cjs
5. 将实际改动与差异写入实现说明，将实时状态、命令结果、验证证据与未提交状态写回进度账本，并登记工作包索引。
```

说明：生成本提示词文件本身不代表已执行其中命令；实际执行状态与验证证据统一记录在 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)。
