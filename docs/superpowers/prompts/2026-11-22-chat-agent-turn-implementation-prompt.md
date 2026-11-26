# 会话按轮选择 Agent 实施提示词

> 2026-11-22 · R4（2026-11-23） · mode=default

在 CM Agent 中落实 [R3 需求设计](../specs/2026-11-22-agent-chat-project-workspace-design.md)。先读仓库 `AGENTS.md`、[清单](../checklists/2026-11-22-chat-agent-turn-implementation-checklist.md)、[实施设计](../specs/2026-11-22-chat-agent-turn-implementation-design.md)、[计划](../plans/2026-11-22-chat-agent-turn-implementation.md) 和 [账本](../progress/2026-11-22-chat-agent-turn-implementation-ledger.md)，以 T1–T5 为基线推进本修订的 T6。

按已指定参考站调整 V3 左栏。验收 256px 桌面布局、快捷入口、项目树、普通会话组、平台管理及真实账户菜单。使用现有接口加载项目与会话，从管理页选择会话时保留实际项目归属。验证搜索浮层、手机抽屉和项目登记入口，保留已确认的项目管理位置与聊天业务。

实施时保护工作区已有的 V3 改动，证据只记入账本，[实现说明](../implementation/2026-11-22-chat-agent-turn-implementation-implementation-design.md) 只描述实际改动及差异。打开提示词进行问答不授予修改、提交、推送或部署权限。
