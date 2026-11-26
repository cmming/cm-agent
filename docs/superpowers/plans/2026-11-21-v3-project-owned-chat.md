# V3 项目归属聊天实施计划

日期：2026-11-21；主题：`v3-project-owned-chat`；修订：R0；工作模式：`mode=default`；任务：T0～T6。

1. **T0 核对现状。** 检查 V3、共享项目脚本、两类项目 Controller、运行器、工具网关、持久化和设计源，确认项目身份、兼容及授权链路。
2. **T1 项目数据。** 在 `cm-agent-core` 和 `cm-agent-persistence` 增加项目会话与运行配置所需的领域/仓储支持，新增 PostgreSQL、MySQL 方言迁移；测试旧数据读取、约束、隔离和原生中文注释。
3. **T2 项目运行。** 在 `cm-agent-server` 完善项目 API、模型解析、项目工具的服务端授权及二次网关检查，覆盖两类项目的创建、流式、审批、状态、停止和恢复；测试认证、权限、审计、错误日志和幂等。
4. **T3 兼容。** 使用历史可信绑定识别旧项目会话，为活动或待审批运行保留原上下文；回归普通 Agent 和 V2 接口及查询隔离。
5. **T4 前端与视觉。** 调整 `cm-agent-console` 的 V3 项目会话业务和左侧工作区，核对指定 Sites 设计。覆盖项目选择、会话切换、刷新恢复、审批、设备能力、窄屏及错误反馈。
6. **T5 验证。** 检查 JDK 和 Maven 版本，运行适用的前端与 Java 测试；数据库与容器验证在 Rocky 上确认 Docker、JDK、代码版本后执行。进行必要的浏览器和项目运行验收，记录替身与真实设备的差别。
7. **T6 文档。** 同步 `README.md` 或 `docs/` 的使用、权限、配置和迁移说明及 `docs/release-notes.md`，更新本工作包实现说明和账本。

清单定义各项具体验收；执行中按实际发现调整文件位置并保持安全边界。关联：[清单](../checklists/2026-11-21-v3-project-owned-chat-checklist.md) · [提示词](../prompts/2026-11-21-v3-project-owned-chat-prompt.md) · [设计](../specs/2026-11-21-v3-project-owned-chat-design.md) · [实现说明](../implementation/2026-11-21-v3-project-owned-chat-implementation-design.md) · [账本](../progress/2026-11-21-v3-project-owned-chat-ledger.md)
