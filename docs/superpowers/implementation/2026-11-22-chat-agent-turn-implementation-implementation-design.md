# 会话按轮选择 Agent 的实现说明

> 2026-11-22 · R4（2026-11-23） · mode=default

T1 将既有会话的原来源与实际 Run 的 Agent 分开。普通发送使用显式 `useSelectedAgent`，原会话定位后仍复核可信来源。稳定会话入口依据 USER 消息与运行关联读取活动 Run、停止和定位原待审批项。请求保持已有同步及 SSE 事件方式。会话编排在同一会话锁内检查全部活动 Run，防止换 Agent 绕过互斥。

T2 在 Run、USER 消息和项目见证同一短事务保存 V34 的 `conversation_execution_scope`。本机项目选择其他配对设备时，原项目归属仍可查，运行时只进入该设备的授权范围。其授权消失时拒绝恢复。选用项目执行时，Agent 的普通工具和技能继续核验既有授权，项目工具仍限专用白名单。已有设备项目的执行设备与固定目录保持原绑定。

T3 在 V3 侧栏把项目节点与独立会话行合并排序，项目文件夹登记沿用系统选择票据。项目新会话经普通创建入口保存，本轮请求从输入区取得 Agent 和设备。活动 Run 和审批控制走稳定会话与 Run；页面刷新时可恢复当前会话及下一轮 Agent，精确预览仍在原项目接口读取。

T4 的验收夹具覆盖已有普通会话跨 Agent、待审批与历史恢复、项目运行与配对设备执行范围互斥、双库迁移与归属隔离，以及 V3 的加载与路由。

T5 将 10 个 V3 登录后页面的项目导航链接移到「平台管理」分组，统一显示「项目管理」。管理页打开时展开该分组，沿用当前项高亮和页面地址。默认聊天由已有登录跳转提供，项目文件深链接仍由统一聊天和原项目页处理。见 [V3 聊天页](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html) 与 [项目管理页](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/projects.html)。

T6 统一 10 个 V3 登录后页面的左栏，工作区样式负责尺寸、滚动、选中态和移动抽屉。会话导航模块负责真实分组、日期、搜索浮层、快捷键和项目登记。共享页面模块通过既有地址加载聊天，再用原有接口核验和打开所选会话。账户菜单显示登录身份及已有操作。

[普通发送](../../../cm-agent-server/src/main/java/com/cmagent/server/web/ConversationController.java) · [稳定会话控制](../../../cm-agent-server/src/main/java/com/cmagent/server/web/ConversationTurnController.java) · [编排、历史和权限](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/ConversationService.java)

[运行时范围](../../../cm-agent-server/src/main/java/com/cmagent/server/runtime/RunExecutionService.java) · [V3 统一侧栏](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-navigation.js)

[清单](../checklists/2026-11-22-chat-agent-turn-implementation-checklist.md) · [实施设计](../specs/2026-11-22-chat-agent-turn-implementation-design.md) · [计划](../plans/2026-11-22-chat-agent-turn-implementation.md) · [提示词](../prompts/2026-11-22-chat-agent-turn-implementation-prompt.md) · [账本](../progress/2026-11-22-chat-agent-turn-implementation-ledger.md)
