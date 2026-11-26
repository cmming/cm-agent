# V3 会话中间区验收账本

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

Git 基线 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`。本次按当前工作树对 V3 会话中间区实施。未提交，未部署。

| 任务 | 状态 | 说明 |
| --- | --- | --- |
| T0 | 完成 | 已接入参考站的中央布局。 |
| T1 | 完成 | 已连接资料入口和既有会话交互。 |
| T2 | 完成 | 控制台回归、桌面会话验证和两档手机布局均已核对。 |

## 验证证据

- `node --check` 校验共享聊天脚本与 V3 工作台脚本。控制台 `node --test` 全部 277 项通过，覆盖输入法与快捷键、阅读跟随、提交未知状态、草稿迁移以及现有审批和停止回归。
- JDK 21.0.11、Maven 3.9.4 执行 `mvn -q -pl cm-agent-console -am test`，18 项通过。相关文件的 `git diff --check` 通过。
- 在回环 Spring Boot 隔离实例通过实际登录、读取 Agent、创建会话、Enter 发送、SSE 和服务端消息回读。运行器为测试环境的确定性回显，使用内存持久化。验证 Shift+Enter 换行、提示保留原输入、正文和代码复制入口以及第二轮长回复上翻和「回到最新」。
- 1440px 桌面确认标题、阅读区和输入区位置正确，独立会话归属可见，Agent 正文透明，代码背景为中性浅色。390×844、320×720 浏览器验证长消息后的阅读区高度分别为 621px、497px，页面与阅读区均无横向溢出。资料加号打开文件抽屉，Escape 返回加号。用户代码文字浅底深色。
- 使用控制台项目夹具验证项目归属与会话标题出现在顶部，项目起步提示可填入，资料入口仍指向对应项目。此次没有执行真实模型、配对设备、数据库集成或部署。隔离实例与项目夹具已关闭。

## 关联文档

- [清单](../checklists/2026-11-23-v3-chat-main-workspace-checklist.md)
- [提示词](../prompts/2026-11-23-v3-chat-main-workspace-prompt.md)
- [设计](../specs/2026-11-23-v3-chat-main-workspace-design.md)
- [计划](../plans/2026-11-23-v3-chat-main-workspace.md)
- [实现说明](../implementation/2026-11-23-v3-chat-main-workspace-implementation-design.md)
