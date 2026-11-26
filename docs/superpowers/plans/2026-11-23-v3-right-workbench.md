# V3 聊天右侧工作台实施计划

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

1. T0 核对参考站的右侧样式与 V3 现有适配层。调整 `chat.html`、`chat-workspace.css` 与工作区外壳，统一所有入口的缓存版本。
2. T1 在 `chat-workspace.js` 管理标签与搜索，复用原节点借用和还原逻辑。由现有审批状态打开审批标签，由项目作用域生成文件入口，所有实际文件操作沿用项目管理。
3. T2 使用控制台定向测试与完整 JS 测试覆盖标签、原节点、审批和文件作用域。在浏览器执行桌面、390px、320px 与键盘检查。同步使用说明、视觉规范和发布说明。

## 关联文档

- [清单](../checklists/2026-11-23-v3-right-workbench-checklist.md)
- [提示词](../prompts/2026-11-23-v3-right-workbench-prompt.md)
- [设计](../specs/2026-11-23-v3-right-workbench-design.md)
- [实现说明](../implementation/2026-11-23-v3-right-workbench-implementation-design.md)
- [账本](../progress/2026-11-23-v3-right-workbench-ledger.md)
