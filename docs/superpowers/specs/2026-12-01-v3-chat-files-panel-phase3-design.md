# V3 聊天页「文件与资料」第三期设计（项目文件引用到对话 & 项目会话项目外额外参考资料）

- 工作包标识：`2026-12-01-v3-chat-files-panel-phase3`
- 关联修订：`R0`（承接一期 [`2026-11-30-v3-chat-files-panel-phase1-design.md`](2026-11-30-v3-chat-files-panel-phase1-design.md) 与二期 [`2026-11-30-v3-chat-files-panel-phase2-design.md`](2026-11-30-v3-chat-files-panel-phase2-design.md)）
- 实时状态与验证证据统一见账本：[`2026-12-01-v3-chat-files-panel-phase3-ledger.md`](../progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)

## 1. 目标与核心决策

本第三期围绕此前确认的 `D1`–`D3` 决策，补齐 V3 聊天页「文件与资料」的最后两大能力支柱：

1. **支柱 A — 项目会话「引用到对话」（`referencedPaths`）**：
   - 在项目文件预览头部提供「引用到对话」按钮，将当前预览文件的安全相对路径（如 `@docs/README.md`）加入 `#chatInput` 上方的轻量引用芯片栏（去重、可单个移除、可清空、上限 8 个，绝不把文件正文粘贴到输入框）。
   - 发送消息时随请求体附带 `referencedPaths`，服务端严格以 `LocalProjectPathPolicy` 校验路径格式与排除规则，并作为**非权威只读路径提示**注入给模型，提醒模型通过已授权项目只读工具按需读取，**绝不预读正文、绝不绕过工具授权/审批/脱敏边界**。
2. **支柱 B（`D1`）— 项目会话「项目外额外参考资料」**：
   - 解耦后端「固定 Agent 项目运行」与「显式只读参考资料（`SELECTED` 服务器登记目录 / `IMPORTED` 本机导入快照）」的互斥限制，使项目会话可以在直接使用实时项目工具的同时，显式叠加一份项目外只读参考资料。
   - **安全默认**：项目会话未显式配置额外参考资料时，默认固定为 `NONE`（绝不隐式继承 Agent 的 `DEFAULT` 旧映射），不改变既有项目会话行为与协议见证（`LocalProjectBinding.PROTOCOL=4` / `ClientProjectBinding.PROTOCOL=5`）。
   - **不可变与隔离边界**：继续维持与普通会话一致的「首条消息发送后锁定、不允许中途更换」（`D2`），保留 `IMPORTED` 仅原创建者/原主体可见、保留降级协议拒绝护栏（3 参 `WorkspaceContextService#prepare` 保持不变）、保留 `localClient` 配对设备模式互斥，且**零数据库迁移**（直接复用现有 `conversation_workspace_bindings`、`run_workspace_selections` 与 `workspace_imports` 表结构）。
   - 前端 `#v3WorkbenchFiles` 正式启用双槽位同时呈现：上方为实时项目文件浏览器，下方为项目外额外参考资料状态卡片与只读参考文件预览器；移除一期/二期遗留的“将在后续版本开放”占位提示，并在 `#v3ComposerFilesMenu` 提供直达操作入口。

## 2. 后端设计

### 2.1 支柱 A：`referencedPaths` 校验与提示词注入

1. **请求契约（`ConversationController.SendMessageRequest`）**：
   - 规范构造器新增第 6 参数 `@Size(max = 8) List<String> referencedPaths`，在 compact constructor 中归一化为不可变空列表或拷贝，保留 1–5 参构造器向后兼容。
   - `ProjectChatHistoryController.bound(...)` 同步透传 `referencedPaths`。
2. **独立校验器（`ProjectFileReferenceValidator`）**：
   - 空/null 列表直接返回 `List.of()`。
   - 作用域校验：必须处于项目会话且未选择配对设备（`projectContextActive && !localClientSelected`）；普通会话或配对设备模式下传入非空 `referencedPaths` 直接返回 HTTP `400 BAD_REQUEST`（带 `errorId` 与安全中文原因）。
   - 数量校验：超过 8 项拒绝并返回 `400`。
   - 路径校验：逐项检查非空、通过 `LocalProjectPathPolicy.requireRelative(raw, false)`、且 `!LocalProjectPathPolicy.excluded(normalized)`；任何绝对路径、`..` 遍历、控制字符、Windows 设备名或 `.git`/`.env`/`.ssh`/`node_modules`/`.pem` 等排除项统一返回 `400`，后台记录 `WARN` 结构化诊断日志（携带 `errorId`、`errorCode=VALIDATION_FAILED`、`tenantId`、`principalId`、`conversationId`，**不记录原始非法路径**，不向前端回显非法路径或栈信息）。
   - 去重保序（`LinkedHashSet`）返回规范化相对路径列表。
   - 在 `ConversationController` 的同步发送、流式发送（提交 SSE 响应之前）及 `ConversationService.sendResolved` 中同时做入口预检与服务端二次权威校验。
3. **提示词注入（`ConversationPromptComposer`）**：
   - 持久化到 `messages` 表的 USER 消息保持纯脱敏用户输入 `safeInput`，不把服务端指令模板写入历史正文。
   - 新增 5 参 `compose(history, currentInput, failedRunIds, stoppedRunIds, referencedProjectPaths)`，当 `referencedProjectPaths` 非空时，在 `<current-user-message>` 前生成受控 `<referenced-project-files>` 提示块，明确告知模型该清单仅为用户关注的项目相对路径定位提示、服务端未预读内容且不授予额外权限，如需查看必须调用已授权项目只读工具并遵循审批/脱敏边界。

### 2.2 支柱 B（`D1`）：项目会话项目外额外参考资料

1. **领域不变量（`AgentRunRequest`）**：
   - 移除 `projectContext != null && workspaceContext != null` 的全量互斥判断；保持 `workspaceContext != null` 必须 `agent != null && agent.id().equals(workspaceContext.agentId())`（无 Agent 原生项目运行继续禁止携带 `workspaceContext`），以及 `localClientAuthorization` 与两者互斥。
2. **项目会话创建与绑定（`ConversationController` / `LocalProjectController` / `LocalProjectService` / `WorkspaceSelectionService`）**：
   - `ConversationController.create` 允许本机项目会话创建时可选携带 `workspaceSelection`（仅允许 `null`、`NONE`、`SELECTED`、`IMPORTED`，传入 `DEFAULT` 返回 `400`）。
   - `LocalProjectService.createSelectedAgentConversation` 在同一短事务中按顺序先保存 `conversations` 与 `bindings.insertConversation`（此时 `conversation_workspace_bindings` 尚无记录，保留 `JdbcLocalProjectBindingRepository` 防止已有普通会话被改绑为项目会话的原有护栏并写入 `workspace_protocol=4`），随后对新创建的会话若 `workspaceSelection` 为 `SELECTED`/`IMPORTED`，调用 `workspaceSelections.newConversation` 与 `workspaceSelections.saveNewConversation`。幂等命中已有会话时不覆盖原绑定。
   - `WorkspaceSelectionService`：
     - `describe(principal, conversation)`：对 `agentId == null` 的原生项目会话返回 `NONE`（`editable=false`）；对带固定 `agentId` 的项目会话在无绑定记录时返回 `NONE`（「不使用额外参考资料」），而非普通会话的 `DEFAULT`。
     - `update(principal, conversation, selection, expectedVersion)`：项目会话禁止 `DEFAULT`、继续强制原创建者 + 空会话（0 条消息） + 版本 CAS，且**绝不修改 `conversations.workspace_protocol`**（保留 `4`/`5`）。
     - `forProjectConversation(principal, conversation, agentId, runId)`：仅读取显式绑定；无绑定或 `NONE` 返回 `null`（绝不回退 `DEFAULT`）；`SELECTED` 按本轮实际 `agentId` 重新核验目录权限；`IMPORTED` 校验原主体、原 `agentId` 与 `manifestDigest` 一致性。
3. **运行期准备、审批续期与清理（`ConversationService` / `RunExecutionService` / `WorkspaceContextService`）**：
   - `ConversationService.sendResolved`：
     - 当 `localClient == null` 且处于项目会话时，调用 `workspaceSelections.forProjectConversation(...)` 冻结本轮可选额外参考绑定；
     - 创建 `RunRecord` 时严格保持项目协议（`clientProject` 用 `5`，`localProject` 经 `projectRuns.save` 设为 `4`，**绝不写成 `3`**）；
     - 同一短事务内按既有顺序先 `projectRuns.save`/`clientProjectRuns.save`，后 `workspaceSelections.saveRun(workspace)`（天然满足 `JdbcLocalProjectBindingRepository.insertRun` 既有检查）。
   - `WorkspaceContextService`：
     - 原 3 参 `prepare(principal, run, resume)` 保持 100% 不变，继续拒绝协议 `4`/`5` 及头字段降级项目 Run（所有既有降级隔离测试全绿）。
     - 新增 `prepareForProject(principal, run, projectContext, resume)` 与 `retainForProject(run, projectContext, snapshot)`：严格核验 `projectContext != null`、`run.agentId() != null` 及 `protocol(run)` 与项目类型精确匹配（`4` 或 `5`）；无显式绑定或 `NONE` 时安全返回 `null`；`SELECTED` 与 `IMPORTED` 复用同等级密文快照、守卫校验、严格审计与 TTL 续期；终态/异常清理 `cleanup(principal, run)` 与项目检查点键互相独立。
   - `RunExecutionService`：在 `projectContext != null && runningRun.agentId() != null && localAuthorization == null && workspaceContexts != null` 时调用 `prepareForProject` / `retainForProject` / `cleanup`。
4. **项目会话额外参考资料只读预览（`WorkspacePreviewService`）**：
   - 原生无 Agent 项目会话（`conversation.agentId() == null` 或 `sourceKind != AGENT`）继续返回 `409 WORKSPACE_UNAVAILABLE`（保持二期安全语义与既有单测）。
   - 带固定 `agentId` 的项目会话（`protocol == 4 || protocol == 5`）：查持久化 `conversation_workspace_bindings`，未绑定或 `NONE` 返回空集合（绝不回退 `DEFAULT`）；已绑定 `SELECTED` 或 `IMPORTED` 复用既有安全读取、短期 `READ` 租约、脱敏、UTF-8 分片与 `Cache-Control: no-store`。

## 3. 前端设计

1. **项目预览「引用到对话」与输入区引用芯片栏**：
   - `project-file-preview.js`：项目变体在 `.v3-file-document-head` 放置「引用到对话」按钮（仅在预览了可读项目文件时显示），点击触发 `onReferenceFile(path)` 回调，不读写文件正文到输入框；移除“将在后续版本开放”静态注释。
   - `chat.html` + `chat-workspace.css` + `app.js` + `chat-navigation.js`：
     - `#chatInput` 上方新增 `#v3ReferencedFilesBar`（含 `#v3ReferencedFilesList` 与 `#v3ReferencedFilesClear`），展示 `@relative/path` 芯片与独立移除按钮，内存态管理，去重，上限 8 个；
     - 切换会话/项目、选择配对设备、消息确认提交后自动清空；被 4xx 拒绝时保留便于修改；
     - `requestPayload` 新增可选第 5 参数 `referencedPaths`，仅在项目会话且未选配对设备时随请求体发送。
2. **项目会话双槽位参考资料配置与只读预览**：
   - `console-core.js`：`createWorkspaceSelectionState` 新增可选 `getHeaders`（项目会话附带 `X-CM-Agent-Local-Project` / `X-CM-Agent-Client-Project` 请求头）与 `getDefaultSelection`（项目草稿态默认 `NONE` /「不使用额外参考资料」）。
   - `app.js`：
     - 扩展 `chatUsesWorkspace()` 覆盖本地项目草稿态及带固定 `agentId` 的项目会话；历史原生无 Agent 项目会话与已归档/设备项目草稿态展示清晰只读说明（`data-workspace-state="unsupported"`）。
     - 项目草稿态创建会话（含本机导入快照绑定）透传 `projectId + requestId + workspaceSelection` 与项目头；「新会话换目录」在项目作用域下保持留在当前项目新建会话。
     - `syncWorkspaceFilesPreview` 放行项目会话的 `SELECTED` / `IMPORTED` 预览，并传递对应项目请求头。
   - `chat-workspace.js` + `chat-workspace.css` + `project-file-preview.css`：
     - `#v3WorkbenchFiles` 在项目作用域下同时展示 `data-files-slot="project"`（项目文件浏览器）与 `data-files-slot="reference"`（带「项目外额外参考资料」小节头的卡片 + 只读参考文件预览器），并优化双槽位排版与内边距。
     - `#v3ComposerFilesMenu` 项目菜单升级为两段：主区操作项目文件，附区提供配置/搜索/新建更换项目外额外参考资料入口。
     - 工作台「新标签页」搜索在项目会话且已配置额外参考资料时同时提供项目文件与参考资料两个页内搜索入口。

## 4. 风险与边界控制

- **绝不破坏既有安全隔离**：原 3 参 `WorkspaceContextService#prepare`、`JdbcLocalProjectBindingRepository` 护栏、`WorkspaceImportAccess` owner 隔离、普通会话 `D2` 首条消息锁定以及 `localClient` 互斥全部保持原强度。
- **绝不泄露敏感信息**：`referencedPaths` 校验失败日志与前端响应仅给出脱敏中文提示与 `errorId`，不回显原始非法路径；引用芯片仅传相对路径，不预读内容。
- **版本同步与隔离**：仅修改 V3 静态资源版本与 `console-core.js`、`app.js` 缓存参数，同步全部 11 个 V3 HTML 页面与 `docs/design/console-v3/DESIGN.md`，不改动 V1/V2 页面与预存未提交的 `application*.yml`。
