# V3 项目归属聊天执行提示词

日期：2026-11-21；主题：`v3-project-owned-chat`；修订：R0；工作模式：`mode=default`；任务：T0～T6。

```text
仓库 F:/java/cm-agent。实施 V3 项目归属聊天，完成清单 F:/java/cm-agent/docs/superpowers/checklists/2026-11-21-v3-project-owned-chat-checklist.md 的 T0～T6。遵循仓库当前 AGENTS.md，先核对工作树与相关模块，保护已有修改和敏感信息。

V3 服务端本机项目及配对设备项目的创建、发送、审批、停止和恢复按可信项目及会话归属执行，运行不依赖 Agent 管理资源。保留普通聊天、V2 和历史项目会话。左侧对照用户指定的 Sites 项目 sites-project://appgprj_6b005dbc571081919d580c2a42d6fc07，使用真实业务数据。

实施应涵盖模型选择及冻结、项目工具授权与网关二次校验、租户和主体归属、审批和恢复、数据库双方言迁移、历史及在途运行兼容、前端状态与失败反馈。不得将读取权限视为执行或审批授权，保留项目根目录、设备身份及任务围栏。依据既有能力和本任务实际方案自主解决实现细节，不编造用户确认或验证结果。

当前模式 mode=default，普通工程取舍自主决定并记录假设。按清单和计划依赖实施，测试适用的 Node、Java 与 API；涉及 JDBC/Flyway/Testcontainers 的验证按 AGENTS.md 在 Rocky 容器执行。实际状态、命令、结果、环境限制、遗留问题及提交状态只写到账本 F:/java/cm-agent/docs/superpowers/progress/2026-11-21-v3-project-owned-chat-ledger.md，其他五份保持各自职责。更新适用的用户说明和发布说明，交付按仓库要求汇报。

此提示词本身不授予额外的提交、推送、部署或外部操作权限。
```

保存该提示词不代表执行其中内容。关联：[清单](../checklists/2026-11-21-v3-project-owned-chat-checklist.md) · [设计](../specs/2026-11-21-v3-project-owned-chat-design.md) · [计划](../plans/2026-11-21-v3-project-owned-chat.md) · [实现说明](../implementation/2026-11-21-v3-project-owned-chat-implementation-design.md) · [账本](../progress/2026-11-21-v3-project-owned-chat-ledger.md)
