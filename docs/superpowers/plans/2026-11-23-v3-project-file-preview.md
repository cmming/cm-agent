# V3 右侧项目文件预览实施计划

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

1. T0 对照参考站的两列文件布局，将目录与带行号预览样式加入 V3 文件标签，并验证窄宽与独立滚动。
2. T1 在 `project-file-preview.js` 接入受控目录、搜索、文本。`app.js` 传递已选项目与会话有效性。`chat-workspace.js` 管理标签及生命周期，复用原管理链接。
3. T2 统一各 V3 入口的预载。执行控制台回归、桌面与双手机宽度验证，覆盖分页、错误与项目切换。同步使用说明、视觉规范与发布说明。

## 关联文档

- [清单](../checklists/2026-11-23-v3-project-file-preview-checklist.md)
- [提示词](../prompts/2026-11-23-v3-project-file-preview-prompt.md)
- [设计](../specs/2026-11-23-v3-project-file-preview-design.md)
- [实现说明](../implementation/2026-11-23-v3-project-file-preview-implementation-design.md)
- [账本](../progress/2026-11-23-v3-project-file-preview-ledger.md)
