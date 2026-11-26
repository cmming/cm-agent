# V3 聊天右侧工作台实现说明

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

- T0 `chat.html` 提供右侧标签栏、加号、加宽和关闭控件。`workspace.js` 接管并排、抽屉及焦点。`chat-workspace.css` 为工作台提供浅灰表面、两列入口、常用资源列表和宽度断点。V3 各 HTML 入口预载同一版本静态资源，支持仅替换 body 的站内导航。
- T1 `chat-workspace.js` 以同一组区域承载标签。资料权限、参考目录、项目文件链接与审批控件以原节点移入，离页时按占位标记还原。现有待审批使工作台切换到变更与审批标签。文件搜索从当前项目同源入口前往项目管理，搜索词仍由用户在项目页提交。外部合法网址在新窗口打开。
- T2 回归覆盖标签、项目作用域、外链和待审批。V3 资源断言识别已有统一会话导航替代的 V2 ID，继续校验其他共享绑定。README、V3 视觉规范和发布说明记录新的入口和展示方式。

## 关联文档

- [清单](../checklists/2026-11-23-v3-right-workbench-checklist.md)
- [提示词](../prompts/2026-11-23-v3-right-workbench-prompt.md)
- [设计](../specs/2026-11-23-v3-right-workbench-design.md)
- [计划](../plans/2026-11-23-v3-right-workbench.md)
- [账本](../progress/2026-11-23-v3-right-workbench-ledger.md)
