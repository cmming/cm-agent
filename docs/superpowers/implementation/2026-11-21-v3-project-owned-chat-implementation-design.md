# V3 项目归属聊天实现说明

日期：2026-11-21；主题：`v3-project-owned-chat`；修订：R0；工作模式：`mode=default`；任务：T0～T6。

实施前项目会话的后续消息、停止和审批经过 Agent 会话入口，运行阶段使用 Agent 加载模型与授权。两类项目分别维护本机根目录与设备来源，项目会话固定项目的约束见[桌面会话 ADR](../../adr/0002-desktop-project-conversation.md)。

## 前端实现

V3 共用的 `project-development.js` 和 `client-projects.js` 按页面版本选择接口：V3 的项目会话使用 `/api/projects/{projectId}/chat/conversations` 或 `/api/client-projects/{projectId}/chat/conversations` 及其子资源，创建时提交请求编号而不要求选择 Agent；V2 分支继续使用既有 Agent 入口。V3 项目页和聊天页隐藏 Agent 选择控件，原控件仍保留给共享模块和 V2 合同。

`project-tree.js` 将本机与设备项目及所选项目的会话组成侧栏树；`local-projects.js` 协调切换、已选项目及会话恢复，设备项目接入既有设备页面模块。项目树使用已发布 Sites 源码中的项目分组、缩进、活跃会话标记和添加入口。项目添加进入真实项目管理页，搜索处理已加载的数据，归档项目只显示旧会话。为支持以 body 替换实现的跨页导航，所有 V3 入口统一预载项目树及更新后的共享脚本。普通聊天布局仍由 `chat-workspace.js` 负责适配。

`project-model-configuration.js` 为两类项目提供模型选择，读取当前项目配置和已启用模型，并在保存时提交 `modelConfigId` 与读取到的 `expectedVersion`。无权限、无可用模型、版本冲突和未确认的保存结果均提示后续动作；归档项目只读，V2 不加载该界面。

## 后端实现

`ProjectChatHistoryListController` 按项目创建和列出会话，创建请求编号经可信租户、所有者和项目作用域计算持久会话标识。会话和固定项目来源由同一短事务写入。首次准备项目工具沿用受控目录的原安装权限及审计。

`ProjectChatHistoryController` 解析固定项目来源。原生会话经过 `ConversationService` 的项目路径追加消息、查询归属、停止和恢复权威状态。请求的项目及会话标识仅用于定位，源绑定、审批版本和实际执行主体由服务端复核。历史项目会话使用持久绑定中保留的原 Agent 继续访问原运行及消息。

`RunExecutionService` 从项目选择加载模型及固定目录工具，`ProjectRuntimeModelService` 与 `ProjectRunAuthorizationService` 在项目锁和原 Run 下保存加密快照。审批请求创建时同事务续期两个快照，恢复时验证版本与凭据摘要。模型适配器解密前核对同一次读取的密文版本。停止、拒绝、过期、失败及成功由原运行控制及项目撤销边界收口。配对设备失联收口使用固定项目绑定和设备确认代次定位原生 Run。执行实例或执行代次不匹配时，审批流返回可关联日志的运行控制错误。设备签名确认恢复代次后，`ClientProjectRunRecoveryService` 复用审批服务，在同一短事务撤销待审批和临时授权、删除检查点、结束旧 Run 并关闭恢复归属。原会话可继续发送，原审批在历史中保留为 `CANCELLED`。

`ClientProjectService` 在设备提案校验中区分创建前不存在的目标和已有对象。创建前同时缺少原身份、原正文时，保留客户端的原始空摘要用于精确校验。创建、删除的审批视图保留缺失侧的空值语义，继续复核另一侧正文的脱敏结果。

持久化使用 V32、V33 双方言迁移。原生会话和 Run 使用来源类型与项目标识，派生操作、审批和队列仍使用原有租户和来源关联。历史数据保留原来源头和 Agent 关联。配置写入与项目归档使用共同的项目行锁，并与模型删除的行锁及审计协调。

关联：[清单](../checklists/2026-11-21-v3-project-owned-chat-checklist.md) · [提示词](../prompts/2026-11-21-v3-project-owned-chat-prompt.md) · [设计](../specs/2026-11-21-v3-project-owned-chat-design.md) · [计划](../plans/2026-11-21-v3-project-owned-chat.md)
