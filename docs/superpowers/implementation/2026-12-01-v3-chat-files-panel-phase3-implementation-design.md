# V3 聊天页「文件与资料」第三期实现说明

- 日期：2026-12-01
- 主题：`v3-chat-files-panel-phase3`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（承接未提交的第一期与第二期本地改动）
- 关联产物：[待办清单](../checklists/2026-12-01-v3-chat-files-panel-phase3-checklist.md) · [设计](../specs/2026-12-01-v3-chat-files-panel-phase3-design.md) · [计划](../plans/2026-12-01-v3-chat-files-panel-phase3.md) · [执行提示词](../prompts/2026-12-01-v3-chat-files-panel-phase3-prompt.md) · [进度账本](../progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)

## 1. 实际代码与文档改动

### 1.1 支柱 A：项目会话文件引用到对话（`T1`、`T3`）
- **后端校验与受控提示注入**：
  - 新增 `cm-agent-server/src/main/java/com/cmagent/server/runtime/ProjectFileReferenceValidator.java`：限制单轮最多 `8` 个非空路径，逐项复用 `LocalProjectPathPolicy.requireRelative(..., false)` 与 `!LocalProjectPathPolicy.excluded(...)` 拦截绝对路径、目录遍历及 `.git`/`.env`/密钥等受保护排除路径，按输入顺序去重；仅允许真实项目会话且未开启配对设备模式传参；拒绝时写入携带 `errorId`、`VALIDATION_FAILED` 与可信租户/主体的脱敏 `WARN` 日志，绝不回显非法原始路径。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/ConversationPromptComposer.java`：新增 5 参 `compose(..., List<String> referencedProjectPaths)`，在存在合法引用路径时于当前消息前生成 `<referenced-project-files>` 非权威只读定位块（明示服务端未预读正文、不授予额外权限，须由已授权项目只读工具核实）；空引用保持原有输入格式，且持久化 USER 消息仅保存干净用户输入。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/ConversationService.java`、`cm-agent-server/src/main/java/com/cmagent/server/web/ConversationController.java`、`cm-agent-server/src/main/java/com/cmagent/server/web/ProjectChatHistoryController.java`：`SendMessageRequest` 增加 `@Size(max = 8) List<String> referencedPaths`（保留 1–5 参兼容构造器）；HTTP/SSE 入口在提交响应前通过 `RequestCorrelationFilter.errorIdOf(servletRequest)` 与 `verifyReferencedPaths` 完成预检，并在 `sendResolved` 中基于已锁定项目绑定再次校验；无引用参数时继续路由到既有方法重载以保持既有单测与调用方兼容。
- **前端引用芯片栏与一键引用**：
  - 修改 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js` 与 `.css`：在 `variant === "project"` 文本预览头部增加「引用到对话」按钮（`data-file-action="reference-file"`）与 `onReferenceFile` 回调，点击后仅回调相对路径并在当前预览处于已引用状态时切换为「已引用到对话」。
  - 修改 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`、`chat-workspace.css`、`chat-workspace.js`、`chat-navigation.js` 与 `assets/app.js`：在 `#chatInput` 上方新增 `#v3ReferencedFilesBar`（含 `#v3ReferencedFilesList` 与 `#v3ReferencedFilesClear`），按 `@path` 渲染可删除芯片（去重、上限 8、绝不粘贴文件正文）；切会话、切配对设备或流式发送确认后自动清空；`requestPayload` 仅在项目会话且非配对设备模式附带 `referencedPaths`。

### 1.2 支柱 B（`D1`）：项目会话叠加项目外额外参考资料（`T2`、`T4`）
- **零数据库迁移后端全链路解耦**：
  - 修改 `cm-agent-core/src/main/java/com/cmagent/core/domain/AgentRunRequest.java`：放开固定 `agent` 项目运行（`agent != null`）同时携带 `projectContext` 与 `workspaceContext`；保持原生无 `agent` 项目运行（`agent == null`）以及 `localClientAuthorization` 与 `workspaceContext` 的互斥约束。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/WorkspaceSelectionService.java`：新增 `hasClientProjectSource`、`newProjectConversation`（明确拒绝 `DEFAULT`）与 `forProjectConversation`（未显式绑定或 `NONE` 返回 `null`，`SELECTED`/`IMPORTED` 按实际执行 `agentId` 重新校验授权与归属）；`describe` 在项目会话未显式绑定时返回 `NONE` / `“不使用额外参考资料”` 而不回退 `DEFAULT`，并对 `agentId == null` 原生项目会话安全返回只读 `NONE`；`update` 允许空项目会话绑定 `NONE`/`SELECTED`/`IMPORTED`（拒绝 `DEFAULT` 与无 Agent 会话）并严格保留 `conversations.workspace_protocol`（4/5）不被覆盖，首条消息后立即按 `D2` 锁定。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/WorkspaceContextService.java`：完整保留既有 3 参 `prepare(principal, run, resume)` 协议降级/项目运行拒绝保护；新增 `prepareForProject(principal, run, projectContext, resume)` 与 `retainForProject(run, projectContext, snapshot)`，二次校验运行协议为 `4`/`5` 后按需支持 `SELECTED` 与 `IMPORTED` 的冻结、审批恢复、续期与终态清理。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/WorkspacePreviewService.java`：放开固定 Agent 项目会话（`agentId != null` 且协议 `4`/`5`）预览显式绑定的 `SELECTED`/`IMPORTED` 项目外额外参考资料（未绑定或 `NONE` 返回空清单，拒绝 `DEFAULT`）；原生无 Agent 项目会话继续拒绝预览。
  - 修改 `cm-agent-server/src/main/java/com/cmagent/server/runtime/RunExecutionService.java`、`LocalProjectService.java`、`LocalProjectController.java`、`RunPersistenceService.java`、`InMemoryConversationStore.java` 与 `InMemoryPlatformStore.java`：项目会话创建支持携带可选 `workspaceSelection`（在同事务中先写 `local_project_conversations` 满足既有的 `COUNT(*)=0` 保护、再落盘额外参考绑定）；固定 Agent 项目 Run 在首次落盘即原子写入协议见证 `4`（或设备项目 `5`），运行期并行准备与回收项目上下文和额外参考快照；内存仓储补齐协议 `4`/`5` 的读写与可见列表隔离，与 JDBC 行为保持一致。
- **前端双槽位工作台与两段式菜单**：
  - 修改 `cm-agent-console/src/main/resources/META-INF/resources/assets/console-core.js`：`createWorkspaceSelectionState` 增加可选 `getHeaders` 与 `getDefaultSelection`（项目草稿默认为 `NONE`，不提供 `DEFAULT`）。
  - 修改 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`、`chat-workspace.css`、`project-file-preview.css` 与 `assets/app.js`：项目会话打开「文件与资料」标签时同时渲染上半槽项目文件浏览器与下半槽「项目外额外参考资料」卡片及只读预览（清除一/二期“将在后续版本开放”占位文案）；无 Agent 原生项目、归档项目或未落盘设备项目草稿以 `unsupported` 只读卡片说明边界而不阻塞聊天；`#v3ComposerFilesMenu` 在项目会话升级为「项目文件 + 项目外额外参考资料」双分组菜单；工作台新标签页搜索同步支持定位项目外额外参考文件。

### 1.3 缓存版本、文档与测试补充（`T5`）
- 全部 11 个 V3 HTML 页面静态资源版本号升级至：`chat-workspace.css?v=3.12.0`、`project-file-preview.css?v=3.8.0`、`console-core.js?v=2.0.24`、`chat-navigation.js?v=3.6.0`、`project-file-preview.js?v=3.9.0`、`chat-workspace.js?v=3.10.0`、`app.js?v=2.0.57`。
- 同步更新 `docs/design/console-v3/DESIGN.md` 记录第三期双槽位与引用到对话设计。
- 新增 3 组后端测试：`ProjectFileReferenceValidatorTest.java`、`ProjectConversationExtraWorkspaceTest.java`、`ConversationReferenceControllerTest.java`；更新 `ConsoleResourceTest.java`、`v3-frontend-optimization.test.cjs`、`v3-project-file-preview.test.cjs`、`v3-chat-workspace.test.cjs`。

## 2. 与原设计的差异说明

- 无实质架构偏差。实现中补充落地的三处细节如下：
  1. **项目运行首次协议原子写入与内存仓储对齐**：`RunPersistenceService#start(..., int workspaceProtocol)` 同步放开 `LocalProjectBinding.PROTOCOL (4)` 并由 `ConversationService#sendResolved` 在同机项目首发时直接写入协议 `4`（与设备项目协议 `5` 对称，`JdbcRunRepository` 与 `JdbcLocalProjectBindingRepository` 原已支持 `4`）；同时使 `InMemoryConversationStore` / `InMemoryPlatformStore` 对协议 `4`/`5` 的保存读取及普通列表剔除行为与 JDBC 一致，便于内存/MockMvc 端到端测试完整覆盖真实协议检查。
  2. **既有调用与单测兼容**：`ConversationController` 与 `ProjectChatHistoryController` 在 `referencedPaths` 为空时保留对既有 `ConversationService` / `ConversationController` 重载的调用路径，避免破坏既有 Mockito 参数验证。
  3. **控制器端到端测试包位**：`ConversationReferenceControllerTest` 置于 `com.cmagent.server.runtime` 包内，在不放宽 `LocalProjectRunService` 包级访问权限的前提下注入受控项目桩完成真实 Spring Security + MockMvc + `RunExecutionService` 全链路验证。

当前任务状态、实际命令结果、实屏核查与提交状态统一记录在 [进度账本](../progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)。
