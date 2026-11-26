# V3 会话中间区设计

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

参照 [CM Agent · 工作区](https://cm-agent-codex-workspace.poetic-lark-9729.chatgpt.site) 第二版，源码版本 `fe58aa16435c8959b872b38a8c28655a675a1ea0`。

- T0 顶栏合并实时项目范围、会话标题和运行状态。消息与输入同列，用户气泡、带标记的 Agent 正文、折叠执行过程及回复操作形成可扫读结构。空会话、加载与读取失败使用对应状态。
- T1 输入框在工具条上方。加号切入现有文件工作台，Agent 选项由服务端提供。起步提示由用户选择填入，原输入保留。V3 统一侧栏下通过消息区与输入区识别共享聊天交互；首次建立持久会话后，原草稿按照会话 ID 管理。
- T2 依据原发送、审批、运行与核对的业务节点验证。验证范围覆盖普通聊天与项目界面路径间的布局兼容，生产执行来源和权限由既有流程判断。

采用的工程取舍是把原型中模型下拉和附件菜单分别对应到已有的下一轮 Agent 选择和文件工作台。当前项目状态和草稿通过已有会话模型关联。

## 关联文档

- [清单](../checklists/2026-11-23-v3-chat-main-workspace-checklist.md)
- [提示词](../prompts/2026-11-23-v3-chat-main-workspace-prompt.md)
- [计划](../plans/2026-11-23-v3-chat-main-workspace.md)
- [实现说明](../implementation/2026-11-23-v3-chat-main-workspace-implementation-design.md)
- [账本](../progress/2026-11-23-v3-chat-main-workspace-ledger.md)
