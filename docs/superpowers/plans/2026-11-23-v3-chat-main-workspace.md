# V3 会话中间区实施计划

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

1. T0 对照参考站与当前 `chat.html`。整合顶栏，统一消息和底部输入宽度，整理用户气泡、执行过程与折叠样式。
2. T1 在 `chat-workspace.js` 绑定文件资料入口，采用原生 Agent 选择、发送与停止控件。在 `app.js` 复用聊天控制器，按会话 ID 隔离已创建会话的草稿。更新 V3 共同加载的资源版本。
3. T2 执行静态资源、回归、桌面和窄屏测试，核对浏览器实测结果并写入账本。同步使用说明、视觉规范和发布说明。

## 关联文档

- [清单](../checklists/2026-11-23-v3-chat-main-workspace-checklist.md)
- [提示词](../prompts/2026-11-23-v3-chat-main-workspace-prompt.md)
- [设计](../specs/2026-11-23-v3-chat-main-workspace-design.md)
- [实现说明](../implementation/2026-11-23-v3-chat-main-workspace-implementation-design.md)
- [账本](../progress/2026-11-23-v3-chat-main-workspace-ledger.md)
