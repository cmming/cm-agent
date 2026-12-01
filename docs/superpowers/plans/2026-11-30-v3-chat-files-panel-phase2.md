# V3 普通会话参考资料只读列表与预览（第二期）实施计划

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase2-design.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase2-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase2-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)

## 实施顺序与步骤

### 1. `T1`：后端 `WorkspacePreviewService`
- **涉及文件**：
  - 新增 `cm-agent-server/src/main/java/com/cmagent/server/runtime/WorkspacePreviewService.java`
- **具体操作**：
  1. 定义与 `LocalProjectService` 对齐的只读返回 record：`Item`、`Tree`、`Match`、`Search`、`Text`（逐一补齐中文 JavaDoc 与 `@param`，`Match`/`Text` 覆写 `toString()` 屏蔽正文）。
  2. 实现会话级解析（拒绝项目会话、校验协议 3、区分 `NONE`/`DEFAULT`/`SELECTED`/`IMPORTED`、`IMPORTED` 强制 owner 与 `mappingDigest`/有效期/预算核验）与草稿级解析（校验租户内 Agent 归属，仅接受 `NONE`/`DEFAULT`/`SELECTED`）。
  3. 实现纯内存虚拟目录分组 `list(...)` 与有界文件名子串搜索 `search(...)`（不扫描磁盘）。
  4. 实现 `read(...)`：服务器目录经 `WorkspaceContextFiles.read(...)` 单文件读取；`IMPORTED` 经 `WorkspaceImportRepository` 申请短期 `READ` 租约与 `WorkspaceImportStorage.readVerified(...)` 解密校验并在 `finally` 擦除字节与释放租约；随后经 `SensitiveDataRedactor` 脱敏并按 UTF-8 码点边界切片返回 `Text`。
  5. 统一 `errorId` 诊断日志（不记录路径/正文/密钥）、`claimDiagnostic()` 防重复打栈及元数据审计（安全拒绝与审计不可用 fail-closed）。
- **验证方法**：编写并运行 `WorkspacePreviewServiceTest`。

### 2. `T2`：后端 `WorkspaceSelectionController` 扩展
- **涉及文件**：
  - `cm-agent-server/src/main/java/com/cmagent/server/web/WorkspaceSelectionController.java`
- **具体操作**：
  1. 构造器注入 `WorkspacePreviewService`。
  2. 新增会话只读预览端点：`GET /conversations/{conversationId}/workspace/files`、`/search`、`/text`（`agent:read` + `conversations.get(...)` + `CacheControl.noStore()`）。
  3. 新增草稿只读预览端点：`GET /workspaces/files`、`/search`、`/text`（`agent:read` + `agent:run` + `CacheControl.noStore()`）。
- **验证方法**：编写并运行 `WorkspacePreviewControllerTest`（MockMvc 覆盖认证、权限审计、跨租户隔离、四模式、脱敏、分页与 `errorId` 日志一致性）。

### 3. `T3`：前端 `project-file-preview.js` 与 `project-file-preview.css` 扩展
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.css`
- **具体操作**：
  1. 在 `failureText` 增加 HTTP `410`/`413` 脱敏提示文案。
  2. 在 `createReader` 新增 `project.source === "workspace"` 分支，支持 `endpoint`、`baseParams` 与 `LIST`/`SEARCH`/`READ` 三种只读请求。
  3. 在 `createPanel` 新增 `variant = "project"` 选项：当 `variant === "workspace"` 时标题显示“参考文件”、使用独立筛选输入框 ID（避免与项目文件面板 `#v3ProjectFileFilter` 重名冲突！）、隐藏项目专属 `D1` 提示、支持显式刷新参数 `forceReload`，并在 `setProject` 接受 `source === "workspace"` 目标。
  4. 收敛 `project-file-preview.css` 的 `#v3ContextBody:has(...)` 全铺规则至 `.v3-workbench-project-files`，并为 `.v3-workbench-reference-files .v3-file-browser` 补充 1px 细边框卡片样式。
- **验证方法**：扩展 `v3-project-file-preview.test.cjs` 覆盖 `workspace` reader、panel、独立输入 ID、`410`/`413` 文案与强制刷新。

### 4. `T4`：接入 `chat-workspace.js`、`app.js` 与 11 页版本同步
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html`（全部 11 页）
  - `docs/design/console-v3/DESIGN.md`
- **具体操作**：
  1. `chat-workspace.js` 在 `groups.referenceFiles` 中挂载 `workspacePreview`（`variant: "workspace"`），新增公开方法 `setWorkspaceFiles(target, access)`，在 `sync()` 联动 `workspacePreview.setVisible(...)`，并在工作台首页搜索增加普通会话「在当前参考资料中搜索」、在输入栏锁定态菜单优化文案为「浏览参考文件与资料状态」。
  2. `app.js` 在 `renderWorkspaceChoice()` 构造普通会话/草稿的 `target` 并调用 `CmAgentV3Chat.setWorkspaceFiles(...)`；在 `chooseChatScope()` / `updateUnifiedProjectContext()` 切入项目或新范围时传入 `null` 清空旧预览；点击 `#chatWorkspaceReload` 时传递递增刷新序号触发参考文件面板同步重新加载。
  3. 同步 11 个 V3 HTML 的静态资源版本：`project-file-preview.css?v=3.7.0`、`project-file-preview.js?v=3.8.0`、`chat-workspace.js?v=3.9.0`、`app.js?v=2.0.56`（如修改 `chat-workspace.css` 同步升级）。
  4. 同步更新 `docs/design/console-v3/DESIGN.md`。
- **验证方法**：扩展 `v3-chat-workspace.test.cjs`、`v3-frontend-optimization.test.cjs`、`ConsoleResourceTest.java`。

### 5. `T5` & `T6`：全量验证与文档收口
- JDK 21 下运行 `mvn -pl cm-agent-console test` 及 `cm-agent-server` 工作区相关测试（`WorkspacePreviewServiceTest`、`WorkspacePreviewControllerTest`、`WorkspaceContextServiceTest`、`ConsoleControllerRoutingTest`）。
- 运行 `node --test cm-agent-console/src/test/js/*.test.cjs`。
- 使用本地静态预览服务（扩展参考资料只读预览 mock）进行桌面与窄屏实屏核查。
- 补齐实现说明、进度账本与 `docs/superpowers/README.md` 索引。

当前任务状态与实际证据见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)。
