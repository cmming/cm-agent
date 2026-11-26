# 会话按轮选择 Agent 的实施计划

> 2026-11-22 · R4（2026-11-23） · mode=default

1. **T1** 在已有聊天与停止夹具新增 MockMvc 纵切。扩展普通发送及稳定会话查询，覆盖运行身份、消息关联、审批和脱敏历史。实现入口集中在 `ConversationController`、`ConversationService`、已有会话与 Run 仓储及审批服务。
2. **T2** 使用已持久化的本机项目及设备项目来源扩展选择 Agent 逻辑。新增 MySQL/PostgreSQL V34，在首发短事务固定范围，并用运行时替身验证设备授权失效后的拒绝，同时补充双库持久关联测试。
3. **T3** 将 V3 统一侧栏和输入区接入后端查询、项目绑定和按轮发送。验证原会话复用、切换与刷新恢复，并确保从其他 V3 页面局部切换后新入口仍可用。
4. **T4** 按 [清单](../checklists/2026-11-22-chat-agent-turn-implementation-checklist.md) 核验权限和旧路径。Java 21 运行有关测试，控制台变更运行 Node 测试，JDBC/Flyway 按仓库规定使用 Rocky 容器环境。
5. **T5** 统一 V3 登录后页面的侧栏结构，更新项目管理页标题。复核原登录后默认路由、项目文件入口和选中状态，运行控制台 Node 测试并同步 README、发布说明。原管理页面中的操作和权限沿用已有实现。
6. **T6** 对照参考站样式测量桌面侧栏。调整 V3 登录后页面、工作区样式和现有会话导航模块，保留注册项目、真实数据和账号入口。验证桌面与手机抽屉、搜索关闭和跨页会话选择，运行控制台 Node 回归。

[实施设计](../specs/2026-11-22-chat-agent-turn-implementation-design.md) · [R3 需求](../specs/2026-11-22-agent-chat-project-workspace-design.md) · [提示词](../prompts/2026-11-22-chat-agent-turn-implementation-prompt.md) · [实现说明](../implementation/2026-11-22-chat-agent-turn-implementation-implementation-design.md) · [账本](../progress/2026-11-22-chat-agent-turn-implementation-ledger.md)
