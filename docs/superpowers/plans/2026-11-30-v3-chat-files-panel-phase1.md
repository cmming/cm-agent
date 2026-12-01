# V3 聊天页「文件与资料」第一期改造实施计划

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase1-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase1-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)

## 实施顺序与步骤

### 1. `T1`：统一作用域与普通会话参考资料元数据、按钮状态修复
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`
- **具体操作**：
  1. 在 `v3/chat.html` 的 `#v3OrdinaryWorkspaceContext` 内保留全部既有业务 ID，补充 V3 结构化展示容器（`#v3WorkspaceLockBadge`、`#v3WorkspaceMeta`、`#v3WorkspaceSource`、`#v3WorkspaceBindingState`、`#v3WorkspaceBudgetRow`、`#v3WorkspaceBudget`、`#v3WorkspaceHint` 及 `.v3-reference-head` / `.v3-reference-actions`）。
  2. 在 `app.js#updateUnifiedProjectContext()` 中写入 `document.body.dataset.chatScope = !project ? "ordinary" : project.source === "client" ? "project-client" : "project-local"`。
  3. 在 `app.js#renderWorkspaceChoice()` 中按真实 `choice.view` 与 `choice.catalog` 填充 V3 结构化字段与 `dataset.workspaceState`（`loading` / `error` / `unavailable` / `editable` / `locked`）；未挂载 V3 节点时（如 V2 页面）跳过扩展写入。
  4. 在 `app.js#updateChatSendAvailability()` 中同步 `$("chatWorkspaceNew").disabled = state.chatBusy || state.chatLoading || active`，解决消息加载完成后按钮卡死禁用的缺陷。
- **验证方法**：新增/运行 Node 单元测试验证元数据、状态属性与按钮可用性；回归 `workspace-selection.test.cjs` 与 `native-binding-flow.test.cjs`。

### 2. `T2`：项目文件预览组件增强（来源标签、D1 边界说明、`focusSearch`）
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.css`
- **具体操作**：
  1. 在 `.v3-file-toolbar` 标题旁增加来源标签 `[data-file-source]`（展示 `本机项目` 或 `配对设备`）。
  2. 在 `.v3-file-browser` 底部增加单行只读说明 `[data-files-slot="project-extra"]`（诚实说明项目会话当前直接使用项目目录，项目外额外参考文件将在后续阶段开放）。
  3. 在 `createPanel` 返回对象上暴露 `focusSearch(query = "")`：传入非空关键词时设置待执行查询并跳过首屏默认根目录 `LIST`，直接执行有界 `SEARCH` 并聚焦 `#v3ProjectFileFilter`；传入空字符串时聚焦搜索框并正常触发首屏读取。
- **验证方法**：扩展 `v3-project-file-preview.test.cjs` 覆盖 `focusSearch`（含配对设备不重复请求 `LIST`）、来源标签与边界提示。

### 3. `T3`：右侧工作台双槽位收口、样式修复与输入栏弹出菜单
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.css`
- **具体操作**：
  1. 在 `v3/chat.html` 输入栏使用 `.v3-composer-files-anchor` 包裹 `#v3ComposerFiles`（更换为文件夹线框 SVG，补充 `aria-haspopup="menu"`、`aria-expanded="false"`、`aria-controls="v3ComposerFilesMenu"`）与 `#v3ComposerFilesMenu`（`role="menu"`，初始 `hidden`）。
  2. 在 `chat-workspace.js` 中：
     - 将 `views.files` 标题与 `#v3WorkbenchFiles` 标题统一为“文件与资料”，为 `groups.projectFileAccess` 和 `groups.referenceFiles` 分别标记 `data-files-slot="project"` 和 `data-files-slot="reference"`。
     - 通过 `chatScope()` 优先读取 `document.body.dataset.chatScope`（兼容旧夹具回退），统一模式下始终隐藏 `groups.legacyFiles`，项目作用域下隐藏 `groups.referenceFiles`。
     - 将工作台首页“常用资源”中的 `当前项目文件` 改为 `<button>`，点击直接打开右侧“文件与资料”标签页；工作台搜索框在项目作用域下首选渲染页内检索按钮“在当前项目文件中搜索”（调用 `focusSearch(query)`），次选保留“前往项目管理页搜索”外链，并在切出项目时同时移除。
     - 实现 `#v3ComposerFilesMenu` 动态渲染、点击/键盘导航（`Escape` 调用 `preventDefault()` 避免误关右栏、`ArrowUp`/`ArrowDown`/`Home`/`End`）、外部点击关闭、`MutationObserver` 同步与 `dispose()` 清理（同时清理 `body.dataset.chatScope`）。
  3. 在 `chat-workspace.css` 中：
     - 覆写 `#v3ContextBody .chat-workspace-bar > div { flex: 0 0 auto; min-width: 0; }`，根除 220px 垂直留白。
     - 为 `.v3-reference-card`、状态徽标、`<dl>` 元数据（含等宽数字）、横向紧凑操作条、锁定态隐藏置灰“选择目录”以及 `.v3-composer-files-menu` 编写符合 V3 设计系统的样式。
- **验证方法**：扩展 `v3-chat-workspace.test.cjs` 覆盖作用域切换、菜单三态（普通可编辑/普通锁定/项目）、键盘关闭、页内打开与搜索及 `dispose()` 清理。

### 4. `T4`：同步 11 个 V3 HTML 缓存版本与设计文档
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html`（全部 11 页）
  - `docs/design/console-v3/DESIGN.md`
- **具体操作**：
  1. 统一将 11 个 V3 HTML 的变更资源版本更新为：`chat-workspace.css?v=3.11.0`、`project-file-preview.css?v=3.6.2`、`project-file-preview.js?v=3.7.0`、`chat-workspace.js?v=3.8.0`、`app.js?v=2.0.55`。
  2. 同步更新 `docs/design/console-v3/DESIGN.md` 中关于右侧工作台“文件与资料”标签及输入栏文件入口的说明。
- **验证方法**：更新并运行 `ConsoleResourceTest.java` 与 `v3-frontend-optimization.test.cjs`。

### 5. `T5` & `T6`：全量验证与文档收口
- 运行 `node --test cm-agent-console/src/test/js/*.test.cjs`。
- 使用 JDK 21（`F:\java21`）运行 `mvn -pl cm-agent-console test`。
- 更新实现说明、进度账本和 `docs/superpowers/README.md` 索引。

当前执行状态与验证结果统一见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)。
