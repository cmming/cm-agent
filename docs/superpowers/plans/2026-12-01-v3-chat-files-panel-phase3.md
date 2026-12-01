# V3 聊天页「文件与资料」第三期实施计划

- 工作包标识：`2026-12-01-v3-chat-files-panel-phase3`
- 设计依据：[`2026-12-01-v3-chat-files-panel-phase3-design.md`](../specs/2026-12-01-v3-chat-files-panel-phase3-design.md)
- 任务清单：[`2026-12-01-v3-chat-files-panel-phase3-checklist.md`](../checklists/2026-12-01-v3-chat-files-panel-phase3-checklist.md)
- 实时进度见账本：[`2026-12-01-v3-chat-files-panel-phase3-ledger.md`](../progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)

## 执行顺序与关键步骤

### 阶段 1：Core 与后端支柱 A（项目文件引用到对话）
1. 在 `cm-agent-server` 新增 `ProjectFileReferenceValidator`（复用 `LocalProjectPathPolicy`，上限 8 项，去重保序，失败记脱敏 `WARN` 日志并抛 `400`）。
2. 更新 `ConversationController.SendMessageRequest`（新增 `referencedPaths`，保留全部旧构造器与完整中文 `@param` JavaDoc）、`ConversationController`、`ProjectChatHistoryController`、`ConversationService`（入口预检 + 服务端二次校验）与 `ConversationPromptComposer`（新增 `<referenced-project-files>` 只读提示重载，保持持久化 USER 消息纯净）。

### 阶段 2：Core 与后端支柱 B（`D1` 项目会话额外参考资料）
1. 更新 `cm-agent-core` 中 `AgentRunRequest`：允许带固定 `agent` 的项目运行同时携带 `workspaceContext`，保持 `agent == null` 与 `localClientAuthorization` 既有互斥。
2. 更新 `LocalProjectController`、`LocalProjectService` 与 `ConversationController.create`：支持创建本机项目会话时可选附带 `NONE`/`SELECTED`/`IMPORTED` 额外参考资料（先落项目绑定再落工作区绑定，保持 `workspace_protocol=4` 与 `JdbcLocalProjectBindingRepository` 原护栏不变；拒绝 `DEFAULT`）。
3. 更新 `WorkspaceSelectionService`：项目会话 `describe` 默认 `NONE`、`update` 拒绝 `DEFAULT` 且不改写 `workspace_protocol`、新增 `forProjectConversation` 仅解析显式绑定且按本轮实际 `agentId` 重新校验权限。
4. 更新 `ConversationService`、`WorkspaceContextService`（保留原 3 参 `prepare` 不变，新增 `prepareForProject` 与 `retainForProject`）与 `RunExecutionService`（按项目额外资料路径准备、审批续期与清理）。
5. 更新 `WorkspacePreviewService`：放行带固定 `agentId` 项目会话的显式 `SELECTED`/`IMPORTED` 只读预览（未绑定返回空集，原生无 Agent 项目会话保持 `409 WORKSPACE_UNAVAILABLE`）。

### 阶段 3：前端双支柱实现
1. `project-file-preview.js` & `project-file-preview.css`：新增项目预览「引用到对话」按钮与回调；移除“将在后续版本开放”提示；优化项目双槽位下方参考区布局。
2. `console-core.js`：`createWorkspaceSelectionState` 新增可选 `getHeaders` 与 `getDefaultSelection`。
3. `chat.html` & `chat-workspace.css`：在 `#chatInput` 上方增加 `#v3ReferencedFilesBar` 引用芯片栏样式与结构；补充项目双槽位参考资料小节样式。
4. `chat-navigation.js`：`requestPayload` 支持可选 `referencedPaths`。
5. `chat-workspace.js`：启用项目作用域双槽位同时展示（项目文件 + 项目外额外参考资料），升级 `#v3ComposerFilesMenu` 与工作台搜索，接通 `onReferenceFile` 桥接。
6. `app.js`：实现 `referencedProjectPaths` 内存状态管理与芯片栏渲染；扩展 `chatUsesWorkspace()`、`workspaceChoice`、`bindWorkspaceChoice()`、`ensureUnifiedConversation()`、`renderWorkspaceChoice()`、`syncWorkspaceFilesPreview()`、`sendChatMessage()` 以全面支持项目会话额外参考资料与引用路径发送。

### 阶段 4：缓存版本同步、测试与视觉验证
1. 同步全部 11 个 V3 HTML 文件的静态资源查询版本号（`console-core.js?v=2.0.24`、`chat-workspace.css?v=3.12.0`、`project-file-preview.css?v=3.8.0`、`chat-navigation.js?v=3.6.0`、`project-file-preview.js?v=3.9.0`、`chat-workspace.js?v=3.10.0`、`app.js?v=2.0.57`），并同步 `docs/design/console-v3/DESIGN.md`。
2. 新增/更新测试：
   - 后端：`ProjectFileReferenceValidatorTest`、`ProjectConversationExtraWorkspaceTest`（覆盖 `AgentRunRequest`、`WorkspaceSelectionService`、`WorkspaceContextService#prepareForProject`、`WorkspacePreviewService` 项目会话额外资料预览）、`ConversationReferenceControllerTest`（MockMvc 覆盖 `referencedPaths` 与项目会话创建/改绑/错误编号与日志脱敏），并回归 `LocalProjectReservedAccessTest`、`WorkspaceContextServiceTest`、`WorkspacePreviewServiceTest`、`WorkspacePreviewControllerTest`、`LocalProjectServiceTest`、`LocalProjectRunServiceTest`。
   - 前端：更新 `ConsoleResourceTest.java`、`v3-frontend-optimization.test.cjs`、`v3-project-file-preview.test.cjs`、`v3-chat-workspace.test.cjs`，验证双槽位、引用按钮与芯片栏、项目菜单和版本号。
3. 在本机使用 JDK 21 (`F:\java21`) 与 Node 执行全套前端与服务端单测/MockMvc 测试；更新 scratch 本地预览服务器并执行 1440×900 浏览器视觉验证，核对截图后关闭临时进程。
4. 编写 `implementation-design.md` 与 `ledger.md`，更新 `docs/superpowers/README.md`，不执行未授权 Git 提交、推送或远程部署。
