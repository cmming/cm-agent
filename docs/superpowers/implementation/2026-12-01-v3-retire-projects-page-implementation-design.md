# V3 下线独立项目管理页（方案 A）实现说明

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-12-01-v3-retire-projects-page-checklist.md) · [设计](../specs/2026-12-01-v3-retire-projects-page-design.md) · [计划](../plans/2026-12-01-v3-retire-projects-page.md) · [执行提示词](../prompts/2026-12-01-v3-retire-projects-page-prompt.md) · [进度账本（实时状态与验证证据唯一入口）](../progress/2026-12-01-v3-retire-projects-page-ledger.md)

## 实际代码与文档改动清单

### 1. 后端路由与运行详情项目上下文

- `cm-agent-server/src/main/java/com/cmagent/server/web/ConsoleController.java`
  - 从 `workspaceV3Page` 路径枚举中移除 `projects`。
  - 新增 `retiredV3ProjectsPage` 映射 `/console/v3/projects` 与 `/console/v3/projects.html`，通过 `parseOptionalUuid` 严格校验 `projectId` / `clientProjectId` 后返回 `302 Found` 至 `/console/v3/chat.html`（非法值静默丢弃，不拼接用户输入原文）。
- `cm-agent-server/src/main/java/com/cmagent/server/web/RunController.java`
  - 新增 `ProjectRunContext(String source, UUID projectId, String projectName, String state)` 与 `RunDetailResponse.projectContext` 可选组件，同时保留原 2 参、3 参重载构造器。
  - 通过 `@Autowired(required = false)` 可选注入 `LocalProjectBindingRepository`、`LocalProjectRepository`、`ClientProjectBindingRepository`、`ClientProjectRepository`；在 `resolveProjectContext` 中校验 `project:read` 权限，并逐项校验绑定记录与项目记录的 `tenantId`、`ownerId` 均与当前认证主体一致。
- `cm-agent-server/src/test/java/com/cmagent/server/web/ConsoleControllerRoutingTest.java`
  - 调整 V3 页面清单断言并新增旧入口跳转与非法参数过滤测试。
- `cm-agent-server/src/test/java/com/cmagent/server/web/RunControllerProjectContextTest.java`（新增）
  - 覆盖本机项目 Run、配对设备项目 Run、缺少 `project:read` 权限与跨所有者隔离四种边界。

### 2. 侧栏项目治理、归档折叠与多来源项目登记

- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-navigation.js`
  - 项目行新增 `.v3-project-row-shell` 与 `...` 设置按钮（`openProjectManage`），弹出 `#v3ProjectManageDialog`：打开前先 `GET` 获取服务端最新版本号；支持重命名（`PATCH` 携带 `expectedVersion` 并通过 `onProjectUpdated` 通知聊天工作区）、嵌入 `CmAgentV3ProjectModelConfiguration` 默认模型设置、显式勾选确认归档（`POST .../archive` + `archiveLocks` 仅对 4xx 解锁、网络未知保持锁定）。
  - 侧栏默认隐藏已归档项目（当前已打开的归档项目例外），存在归档项目时展示 `#v3SidebarArchivedToggle`（“显示/隐藏已归档项目（N）”）；`Ctrl+K` 搜索保持检索全部已加载项目。
  - `#v3ProjectRegistration` 升级为双来源登记弹窗（本机与配对设备同时开放时显示来源切换；设备模式拉取 `/api/local-client/devices` 活动设备并通过 `/api/client-projects/selections` + `CmAgentClientProjects.waitForTask` 核对原 `requestId`）。
  - 配对设备项目分支启用「新建会话」按钮（当 `capabilities.client.conversations === true` 且未归档时）；新增 `openProjectById(source, id)` 支持 `?projectId`/`?clientProjectId` 深链打开。
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/workspace.css`
  - 增补项目行悬停操作、归档折叠切换、多来源登记切换、项目设置弹窗、危险按钮（`.button.danger`）及受控操作面板（`.v3-project-ops-panel`）样式。

### 3. 工作台脱敏正文搜索与页内管理入口收口

- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js` & `project-file-preview.css`
  - `createReader().search(query, bounds, {content})` 支持本机（`content=true` 查询参数）与配对设备（`content: true` 任务载荷），`workspace` 模式不发送该参数。
  - 项目文件预览面板新增 `#v3ProjectFileSearchContent`（「同时搜索脱敏正文」），以 `textContent` 安全渲染 `正文`/`路径` 标签、两行截断脱敏摘要（`.v3-file-excerpt`）以及 `scanned`/`skipped`/`partial` 统计；同项目重命名调用 `setProject` 时仅即时刷新工具栏名称而不清空列表。
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`
  - 新增 `setManageProjectHandler`、`getProjectOperationsContainer`、`setRunsLinkHref`。
  - 在「运行记录」Tab 增设 `#v3WorkbenchProjectOperations` 挂载容器；在输入栏文件弹出菜单与工作台首页将原 `/console/v3/projects.html` 外链改为页内「项目设置与管理 / 当前项目设置」按钮，移除工作台搜索空态中的「前往项目管理页搜索」链接。

### 4. 可复用受控项目操作与 `UNKNOWN` 人工对账模块

- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-operations.js`（新增）
  - 导出 `window.CmAgentV3ProjectOperations`（同时支持 CommonJS 单元测试）：
    - `local` 模式：加载 `GET /api/projects/{id}/operations`，复用 `CmAgentProjectDevelopment` 渲染文件变更/命令预览、刷新命令输出、单次停止运行中命令及带显式勾选确认和 `resolveLocks` 的 `UNKNOWN` 人工对账；已归档项目保持只读。
    - `client` 模式：支持提取/输入命令编号，通过 `CmAgentClientProjects.waitForTask` 查询权威命令状态、执行单次停止或 `UNKNOWN` 人工对账。
    - 导出 `extractCommandIds` 辅助从 Run 审批与工具摘要中提取去重后的命令 UUID。

### 5. 工具页目录迁移、全局编排与 10 个 V3 页面壳层收敛

- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/tools.html`
  - 新增 `#projectToolCatalogSection`、`#installProjectToolsBtn`、`#projectToolCatalogStatus`。
- `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`
  - V3 `multiPagePaths` 移除 `projectsPage`；`loadMultiPage` 与 `handleMultiPageLink` 将旧 `/console/v3/projects.html` 兼容收敛至 `/console/v3/chat.html`（使用 `typeof consoleVersion === "string"` 防护单函数 VM 沙盒测试）。
  - `disposeSkillPages` 统一释放 `chatProjectOperationsPanel`、`runProjectOperationsPanel` 并重置项目工具登记状态。
  - 新增 `loadProjectToolCatalog`、`installProjectToolCatalog`、`handleUnifiedProjectUpdated`、`syncChatProjectOperations`；支持 `chat.html` 读取 `?projectId`/`?clientProjectId` 深链、支持配对设备项目 `ensureUnifiedConversation`（`POST /api/client-projects/{id}/conversations`）、在 `renderRunDetail` 中自动按 `detail.projectContext` 挂载 `CmAgentV3ProjectOperations`，并绑定 `#v3UnifiedProjectFiles`、`#installProjectToolsBtn` 与 `CmAgentV3Chat.setManageProjectHandler`。
- 静态壳层：
  - 删除 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/projects.html`。
  - 同步更新其余 10 个 V3 HTML（`login`、`overview`、`agents`、`model-configs`、`tools`、`skills`、`local-client`、`chat`、`runs`、`audit`）：移除「项目管理」导航链接，将 `chat.html` 中 `#v3UnifiedProjectFiles` 改为 `<button>`，统一以 `defer` 加载 15 份脚本（新增 `project-operations.js?v=3.1.0`），并升级缓存版本（`workspace.css?v=3.8.0`、`project-file-preview.css?v=3.9.0`、`chat-navigation.js?v=3.7.0`、`project-file-preview.js?v=3.10.0`、`project-operations.js?v=3.1.0`、`chat-workspace.js?v=3.11.0`、`app.js?v=2.0.58`）。

### 6. 测试与文档更新

- 更新 `ConsoleResourceTest.java`、`console-navigation.test.cjs`、`v3-chat-workspace.test.cjs`、`v3-frontend-optimization.test.cjs`、`v3-project-file-preview.test.cjs`、`v3-chat-navigation.test.cjs`，新增 `v3-project-operations.test.cjs`。
- 更新 `docs/design/console-v3/DESIGN.md`、`docs/superpowers/README.md` 并生成本工作包六份文档。

## 与设计的差异说明

- 无实质性架构偏离。
- 实施细节微调：`chat-workspace.js` 在未注册 `manageProjectHandler` 的非统一旧测试夹具场景中仍保留降级链接渲染（兼容既有独立单元测试），而在 V3 真实统一聊天启动路径中由 `app.js` 始终注册页内弹窗回调，实际运行时无任何外部 `projects.html` 跳转。
- 实施细节微调：`chat-navigation.js` 在填充配对设备下拉列表后显式设置 `select.value = clientDevices[0].deviceId`，保证浏览器与轻量 DOM 夹具表现一致。

> 实时任务状态、测试命令结果与提交/验证边界统一见[进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)。
