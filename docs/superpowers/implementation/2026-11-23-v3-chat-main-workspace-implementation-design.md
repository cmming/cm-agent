# V3 会话中间区实现说明

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

- T0 `chat.html` 将原会话标题和状态节点移到顶部。`chat-workspace.css` 定义阅读列、无底板回答、浅灰气泡、折叠执行过程与底部输入栏。桌面与手机共用真实节点。
- T1 `chat-workspace.js` 连接资料加号与文件标签。`app.js` 用消息区、输入和回到最新控件启动共享聊天交互。输入草稿由页面内存按来源和会话管理，首轮完成建会话便迁至会话键。起步提示填入原输入，发送仍走原路径。
- T2 测试检查 V3 统一侧栏无旧搜索框时的快捷键、输入法保护和草稿迁移。V3 各入口同步预载资源版本，相关文档更新中间区的使用方式。

## 关联文档

- [清单](../checklists/2026-11-23-v3-chat-main-workspace-checklist.md)
- [提示词](../prompts/2026-11-23-v3-chat-main-workspace-prompt.md)
- [设计](../specs/2026-11-23-v3-chat-main-workspace-design.md)
- [计划](../plans/2026-11-23-v3-chat-main-workspace.md)
- [账本](../progress/2026-11-23-v3-chat-main-workspace-ledger.md)
