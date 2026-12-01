# V3 聊天页「文件与资料」第一期改造待办清单

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 需求来源：用户对普通会话与项目会话“打开文件与参考资料”差异分析后的三项确认（`D1` 项目会话规划额外文件、`D2` 普通会话资料不允许中途更换、`D3` 先实施第一期纯前端改造）
- 关联产物：[设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase1.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase1-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase1-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)

## 当前事实与假设

- **已核实事实**：
  - V3 聊天页静态壳层位于 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`，配套脚本为 `chat-workspace.js`、`project-file-preview.js` 及共享的 `assets/app.js`。
  - `compatibility.css:1376` 的 `.chat-workspace-bar > div { flex: 1 1 220px }` 在 V3 纵向布局下引发 220px 垂直留白。
  - `app.js:3722` 在 `loadChatMessages` 完成后未刷新 `#chatWorkspaceNew.disabled`，导致已锁定普通会话的“新会话换目录”初始误禁用。
  - `WorkspaceSelectionService.java:70` 返回的 `Catalog` 已包含 `maxFiles` 和 `maxTotalBytes`，`View` 已包含 `selection`、`displayName`、`directory`、`editable`、`available`。
  - `RunExecutionService.java:497` 当前在项目会话中跳过 `workspaceContexts`，因此项目会话额外参考资料需待后端改造。
  - `ConsoleResourceTest.java` 与 `v3-frontend-optimization.test.cjs` 校验全部 11 个 V3 HTML 页面的静态资源版本及 V2 业务 ID 保留情况。
- **假设与限制**：
  - 本期不重启或部署远端 `192.168.0.159:8080` 服务；本地可通过 Node 单元测试与 JDK 21 Maven 测试验证全部模块逻辑与静态契约。

## 任务清单

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T1` | 统一会话作用域来源与普通会话元数据/按钮状态修复 | `assets/app.js`、`console/v3/chat.html` | 无 | `updateUnifiedProjectContext` 写入 `body.dataset.chatScope`；`renderWorkspaceChoice` 填充 V3 资料来源、绑定状态、真实预算与 `dataset.workspaceState`；`updateChatSendAvailability` 同步 `#chatWorkspaceNew.disabled`，修复消息加载后按钮误禁用；V2 原有 ID 与行为不变 | Node 单元测试 + `ConsoleResourceTest` |
| `T2` | 升级项目文件预览组件支持页内搜索入口与来源/扩展说明 | `console/v3/assets/project-file-preview.js`、`console/v3/assets/project-file-preview.css` | 无 | 工具栏显示 `本机项目`/`配对设备` 标签；底栏显示克制的 `D1` 边界提示；暴露 `focusSearch(query)` 且带关键词搜索时不额外发起根目录 `LIST` 请求 | `v3-project-file-preview.test.cjs` |
| `T3` | 重构右侧工作台“文件与资料”双槽位、页内入口收口与输入栏弹出菜单 | `console/v3/assets/chat-workspace.js`、`console/v3/assets/chat-workspace.css`、`console/v3/chat.html` | `T1`, `T2` | 标签页更名为“文件与资料”并划分 `project`/`reference` 双槽位；统一模式隐藏 `legacyFiles` 且项目会话隐藏 `reference` 槽位；消除 220px 留白且锁定态隐藏置灰“选择目录”；输入栏按钮改为文件夹图标并弹出按作用域区分的菜单（普通可编辑/普通已锁定/项目），支持键盘与外部点击关闭；工作台“当前项目文件”与搜索首选项均在页内打开文件面板，切出项目后清理项目搜索入口 | `v3-chat-workspace.test.cjs` |
| `T4` | 同步全部 11 个 V3 HTML 静态资源缓存版本并保持设计文档一致 | `console/v3/*.html`（11 页）、`docs/design/console-v3/DESIGN.md` | `T1`, `T2`, `T3` | 11 个 V3 HTML 引用一致的新版本号；无新增 V2 CSS、无 `localStorage`/`sessionStorage`；保留全部共享业务 ID；V3 设计文档同步工作台与文件入口说明 | `ConsoleResourceTest`、`v3-frontend-optimization.test.cjs` |
| `T5` | 补充前端单元测试与资源契约测试并执行全量控制台验证 | `src/test/js/v3-chat-workspace.test.cjs`、`src/test/js/v3-project-file-preview.test.cjs`、`src/test/js/v3-frontend-optimization.test.cjs`、`src/test/java/com/cmagent/console/ConsoleResourceTest.java` | `T1`, `T2`, `T3`, `T4` | 新增测试覆盖作用域切换、输入栏菜单（含普通锁定态不可中途更换）、页内搜索、`focusSearch` 防冗余请求、预算/状态渲染与 `#chatWorkspaceNew` 解除禁用；`node --test` 全量通过，`mvn -pl cm-agent-console test`（JDK 21）全量通过 | 命令执行结果记入账本 |
| `T6` | 维护六件套工作包与索引 | `docs/superpowers/*/*2026-11-30-v3-chat-files-panel-phase1*`、`docs/superpowers/README.md` | `T5` | 六份文档职责边界清晰、相对链接有效、实现说明反映实际改动与差异、账本记录真实命令与结果、索引已登记本次工作包 | 人工核对与链接检查 |

## 门禁

- 不修改无关脏文件（当前工作区已有 `cm-agent-server/src/main/resources/application*.yml` 改动，须保持原样）。
- 严格遵循 `D2`：普通会话首条消息后不允许任何途径中途更换参考资料。
- 严格遵循 `D1` 与产品原则：不虚构未落地的后端能力，不在前端写死未从后端获取的假数据。
- Java 编译与 Maven 测试必须在 JDK 21 下运行。

当前任务实时状态、验证命令结果与遗留项见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)。
