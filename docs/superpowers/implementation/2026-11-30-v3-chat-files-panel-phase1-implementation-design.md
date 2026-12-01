# V3 聊天页「文件与资料」第一期改造实现说明

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase1.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase1-prompt.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)

## 1. 实际代码与文档改动

### 1.1 会话作用域统一与普通会话参考资料增强（`T1`）
- `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`：
  - 在 `updateUnifiedProjectContext()` 写入 `document.body.dataset.chatScope`（`ordinary` / `project-local` / `project-client`），建立右侧工作台与输入栏菜单的单一会话模式来源。
  - 新增 `formatWorkspaceBytes()`，并在 `renderWorkspaceChoice()` 中补充 V3 结构化卡片渲染（`#v3OrdinaryWorkspaceContext` 的 `data-workspace-state` / `data-workspace-mode`、徽标 `#v3WorkspaceLockBadge`、元数据 `#v3WorkspaceMeta` 的来源/绑定状态/服务端读取预算以及 `#v3WorkspaceHint`）；对缺少 V3 节点的页面（如 V1/V2）保持无侵入。
  - 在 `updateChatSendAvailability()` 中同步 `$("chatWorkspaceNew").disabled = state.chatBusy || state.chatLoading || active`，修复了普通会话消息加载完成后“新会话换目录”仍误保持禁用态的既有缺陷。
  - 在 `chatWorkspaceDialog` 的 `close` 监听中补充焦点兜底：当右侧工作台处于收起态而从输入栏菜单打开选择弹窗时，关闭后将焦点交还给 `#v3ComposerFiles`。

### 1.2 项目文件预览面板增强（`T2`）
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js` 与 `project-file-preview.css`：
  - 工具栏增加来源标签 `[data-file-source]`，按项目来源显示 `本机项目` 或 `配对设备`。
  - 面板底栏增加单行只读说明 `[data-files-slot="project-extra"]`（诚实表达 `D1` 边界：项目会话当前直接读取项目目录，项目外额外参考文件将在后续版本开放）。
  - 暴露 `focusSearch(query)` 并在 `startWhenVisible()` 中优先消费 `pendingSearch`（无论此前是否已完成 `initialRead`），既确保从工作台“新标签页”点击“在当前项目文件中搜索”时立即执行有界 `SEARCH`，又避免向配对设备多发一次根目录 `LIST`。

### 1.3 右侧工作台双槽位与输入栏弹出菜单（`T3`）
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`：
  - 将 `#v3OrdinaryWorkspaceContext` 扩展为 `.v3-reference-card` 结构化卡片，保留全部既有 V2/V3 共享 ID。
  - 将输入栏 `#v3ComposerFiles` 更换为文件夹线框图标并包裹在 `.v3-composer-files-anchor` 内，新增 `aria-haspopup="menu"`、`aria-expanded="false"`、`aria-controls="v3ComposerFilesMenu"` 及弹出菜单容器 `#v3ComposerFilesMenu`。
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`：
  - 将文件标签与区块标题统一为“文件与资料”，并在 `#v3WorkbenchFiles` 内显式划分 `data-files-slot="project"` 与 `data-files-slot="reference"` 双槽位；统一模式下隐藏旧式 `legacyFiles`，项目作用域下隐藏 `reference` 槽位。
  - `chatScope()` 优先读取 `body.dataset.chatScope`，对未设置该属性的旧单测夹具保留回退兼容；`dispose()` 时关闭菜单、清空菜单项并清理 `body.dataset.chatScope`。
  - 将工作台首页“常用资源”中的 `当前项目文件` 由外跳链接改为页内按钮；搜索框在项目作用域下优先提供页内检索按钮“在当前项目文件中搜索”（调用 `openProjectSearch(query)`），次选保留“前往项目管理页搜索”外链，切出项目时一并移除。
  - 实现 `#v3ComposerFilesMenu` 动态渲染与状态签名去重（避免触发 `MutationObserver` 反复重绘丢失焦点）、普通可编辑/普通已锁定（遵循 `D2` 不提供中途更换入口）/项目三套上下文菜单、方向键与 `Home`/`End`/`Tab` 键盘导航、外部点击关闭，并在 `document` **捕获阶段**拦截 `Escape`（调用 `preventDefault()` 与 `stopPropagation()`），防止先于本模块注册在冒泡阶段的 `workspace.js` 连带关闭右侧工作台。
- `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.css`：
  - 为 `#v3ContextBody .chat-workspace-bar > div` 显式设置 `flex: 0 0 auto; min-width: 0;`，根除来自 `compatibility.css` 水平条 `flex: 1 1 220px` 的异常 220px 垂直留白。
  - 增加 `.v3-reference-card`、状态徽标、等宽数字 `<dl>` 元数据、紧凑操作行、锁定/不可用态隐藏 `#chatWorkspaceChoose`，以及 `.v3-composer-files-menu`（采用与 V3 菜单体系一致的 1px 细边框与收敛阴影）。

### 1.4 静态资源版本、测试与设计文档同步（`T4`–`T6`）
- 全部 11 个 V3 HTML 页面（`cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html`）统一同步版本查询参数：`chat-workspace.css?v=3.11.0`、`project-file-preview.css?v=3.6.2`、`project-file-preview.js?v=3.7.0`、`chat-workspace.js?v=3.8.0`、`app.js?v=2.0.55`。
- 同步更新 `docs/design/console-v3/DESIGN.md` 中关于“文件与资料”双槽位与输入栏弹出菜单的说明。
- 更新并补充四份测试文件：`ConsoleResourceTest.java`、`v3-frontend-optimization.test.cjs`、`v3-chat-workspace.test.cjs`、`v3-project-file-preview.test.cjs`。

## 2. 与原设计的差异与实测中发现的补充修复

1. **`Escape` 事件阶段调整**：原设计仅预期在冒泡阶段调用 `preventDefault()` 即可避免外层关闭右栏；实屏核查发现 `workspace.js` 在调用 `CmAgentV3Chat.mount()` 前已先于 `document` 冒泡阶段注册 `keydown` 监听，因此改为在 `document` 捕获阶段监听并调用 `stopPropagation()`，同时扩展 `listen()` 支持透传事件选项。
2. **`startWhenVisible()` 消费 `pendingSearch` 顺序调整**：初版将 `if (initialRead) return;` 置于 `if (pendingSearch)` 之前，导致项目文件面板已首次加载过并切到其他标签后再次发起工作台搜索时未自动触发 `SEARCH`；调整判断顺序后无论是否已完成过首次加载都能立即消费 `pendingSearch`。
3. **表单关闭焦点兜底**：额外补充了 `chatWorkspaceDialog` 关闭后在右栏收起场景将焦点退回 `#v3ComposerFiles` 的处理，改善窄屏键盘体验。

当前任务实时状态、具体测试命令、实屏核查结果与提交状态统一记录在 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)。
