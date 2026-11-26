# Console V3 前端专项优化实现说明

- 日期：`2026-11-25`
- 主题：`console-v3-frontend-optimization`
- 修订：`R1`（修订日期：`2026-11-25`）
- 工作模式：`mode=default`

> 本文仅记录已落地的实际代码/文档改动与设计差异；测试结论、实时任务状态与提交信息唯一见[进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)。

## 1. 实际改动文件与关键位置

### 1.1 共享脚本（`cm-agent-console/src/main/resources/META-INF/resources/`）
- `assets/console-core.js`：
  - 新增 `OPERATION_AUTHORIZATION_LABELS` 与 `operationAuthorizationLabel()` 并导出。
  - 在 `formatError()` 中增加 Spring 默认英文 5xx 短语与 401 `"Unauthorized"` 的中文改写，同时保留服务端 `code` / `errorId`。
  - 在 `createApiClient.request` 与 `stream` 中解构并支持 `skipUnauthorizedHandler`，当为 `true` 时 401 跳过 `onUnauthorized()` 并抛出带 `status`/`code`/`errorId` 的错误对象。
- `assets/app.js`：
  - `state` 增加 `agentsLoadError`、`modelConfigsLoadError`、`toolsLoadError`、`localExamplesLoadError`、`runsLoadError`，登出和对应接口成功时清理。
  - `login()` 为 `/api/auth/login` 与登录期 `/api/auth/me` 传入 `skipUnauthorizedHandler: true`；失败后清空密码、仅在曾持有 token 时调用 `clearServerSession()` 并向 `#loginStatus` 输出错误。
  - `logout()` 在 `isMultiPage && currentPage === "login"` 且无显式跳转目标时原位复位登录按钮（按版本恢复 `"进入工作区"` 或 `"登录控制台"`）。
  - `initializeMultiPage()` 使用 `sessionEpoch.capture()` 替代 `if (state.token)`，使 Cookie 模式刷新后的非 401 启动异常能够显示到 `#globalStatus`。
  - `loadInitialData()` / `loadCurrentPage()` / `formatPartialLoadFailures()`：将 `overviewPage`、`agentsPage`、`toolsPage` 及 `#refreshToolsBtn` 改为 `Promise.allSettled` 局部降级；`updateOverview()`、`renderAgents()`、`renderTools()` 区分加载失败与空列表；`overviewPage` 最近运行项改为深链 `${multiPagePaths.runsPage}?agentId=...&runId=...`，`runsPage` 解析查询参数选中 Agent 并加载运行详情。
  - `loadMultiPage()`、`handleMultiPageLink()`、`handleMultiPageHistory()` 保留 `?search#hash`，仅以白名单纯 `pathname` 拉取 HTML，并在锚点存在时滚动定位。
  - `bindPageControls()` 绑定 `#startModelConfigCreateBtn` 点击复位模型配置编辑表单。
- `console/v2/assets/local-projects.js`：
  - 将项目能力说明中的授权模式提示统一为“每轮可选择操作前询问、高风险时询问或完全访问”。

### 1.2 V3 样式与壳层脚本
- `console/v3/assets/workspace.css`（缓存版本升级至 `?v=3.5.1`）：
  - 补充 `--v3-hover: #ececee`、`--error: #b42318`、`--border-control: #8e8e98`；收敛悬停色与失败红。
  - 删除重复的 `.chat-welcome::before`；修复 `<select>` 跨浏览器原生箭头隐藏，补充 `select::picker-icon { display: none; }` 与 `white-space: nowrap; overflow: hidden; text-overflow: ellipsis;` 解决 Chromium/WebView 下拉双箭头与长名称折行，并修复 `#runsPage .run-agent-picker select` 背景覆盖。
  - 为 `#runsPage.runs-page` 增加 `align-content: start; grid-auto-rows: max-content;`、`#runsPage .runs-hero { height: auto; overflow: visible; }` 及 `.runs-detail-mark` 中性化。
  - `.v3-sidebar-scroll` 改为 `overflow-x: hidden; overflow-y: auto;`，约束 `#sidebarNav`/`.v3-nav-section` 宽度。
  - 收敛弹窗阴影，将 `prefers-reduced-motion` 通配符 `!important` 改为针对性降动效规则。
- `console/v3/assets/chat-workspace.css`（缓存版本升级至 `?v=3.8.1`）：
  - `.v3-chat-welcome-mark` 居中（`margin: 0 auto;`）。
  - 修正聊天输入栏与侧栏 `<select>` 右侧 `padding` 以给自定义下拉箭头留白，并将 `#chatAgentSelect`/`#v3UnifiedProjectMode` 上限放宽至 `220px` 且禁止折行。
  - 为 `.v3-workbench-header` 增加 `min-width: 0; overflow: hidden;`，为 `.v3-workbench-tabs` 增加 `flex: 0 1 auto; max-width: 100%; overflow-x: auto; overflow-y: hidden;`；`< 450px` 折叠 `.v3-workbench-grid` 为单列。
- `console/v3/assets/compatibility.css`（缓存版本升级至 `?v=3.1.1`）：
  - 清理 V2 渐变条、蓝底侧栏/导航死规则、蓝色选中/悬停态、高优先级蓝色 `:focus`/`:focus-visible` 覆盖、旧版 900px 壳层冲突规则及未定义 `--line`/`--accent-soft` 变量。
  - 为 `.management-grid > .panel:first-child .resource-list` 与 `#skillsPage .skill-resource-item` 补充 `align-content: start; grid-auto-rows: max-content;`，彻底消除定高滚动 Grid 反向压扁技能卡片文案行的问题；简介改为标准 2 行 `-webkit-line-clamp: 2` 截断，版本行取消溢出裁切。
  - 修复技能页 `.skills-page-note`（`max-width: 44ch; text-wrap: balance;`）与 `.sandbox-management-grid .panel-heading` 防竖排折行。
  - 移除审计表格 2/5 列强制 `min-width: 180px`，收敛 `#auditPage .data-table` 为 `width: 100%; min-width: 720px;` 与均衡列宽。
- `console/v3/assets/workspace.js`：
  - `mount()` 仅在存在 `#v3ContextPanel` 时创建 `#v3ContextScrim`。

### 1.3 全部 11 个 V3 HTML 入口、测试与规范文档
- `console/v3/{login,overview,agents,model-configs,tools,skills,projects,local-client,chat,runs,audit}.html`：
  - 11 页统一移除 6 份重复 V2 CSS 链接，更新变更静态资源版本号（`compatibility.css?v=3.1.1`、`workspace.css?v=3.5.1`、`chat-workspace.css?v=3.8.1`、`console-core.js?v=2.0.22`、`local-projects.js?v=1.4.2`、`workspace.js?v=3.2.1`、`app.js?v=2.0.52`），14 个脚本保持原顺序并统一添加 `defer`。
  - 9 个非聊天页移除 `#v3ContextToggle`、`#v3ContextPanel` 与静态 `管` 头像；`local-client.html` 移除静态连接绿点；`projects.html` 修正面包屑与三档授权选项；`skills.html` 补齐面包屑 `aria-hidden`；`model-configs.html` 新增 `#startModelConfigCreateBtn`。
- `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`：新增 7 组覆盖登录 401、中文兜底、Cookie 启动报错、局部 500 降级、跨页查询参数/锚点及 V3 静态壳层/样式的自动化单元测试。
- `cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java`：同步 V3 资源版本号断言，并新增 V3 无重复 V2 CSS、非聊天页无无效工作台控件/静态头像及项目管理页术语统一的契约断言。
- `docs/design/console-v3/DESIGN.md`：补充 `--v3-hover`、`--error`、`--border-control` 令牌与瘦身/壳层统一规范说明。

### 1.4 （`R1` 新增）二轮令牌深度收敛、V1 样式防渗漏与版本同步
- `console/v3/assets/compatibility.css`（缓存版本升级至 `?v=3.2.0`）：
  - 删除无用 V2 顶栏/头像/版本标签/登录卡片海军蓝阴影与旧版聊天蓝色渐变等死规则，消除全部 4 处海军蓝 `box-shadow` 与 `rgba(15,27,48,.45)` 遮罩。
  - 将项目管理页（`#projectsPage` 选中卡片/单选光晕/文件夹标记/新增面板/用户气泡）、本机客户端页（`#localClientPage` 变量/配对预览/设备激活卡/作用域与命令参数间距）、技能页（`.skills-page-note`、`.skill-detail-metadata`、`.skill-release-workspace`、`.skill-release-pointers`、`.skill-dependency-list`、`.skill-resource-link`、`.skill-artifact-row`）、工具表单（`.http-form-field`）及沙箱标签中全部残留 V2 蓝灰/深海军蓝硬编码收敛至 V3 语义令牌（独立十六进制色值由 `101` 个降至 `17` 个，仅余语义绿/琥珀/红及 `#fff`）；同步将 `.markdown-code-block .chat-copy-status` 由浅底白字 `#e8eef8` 改为 `var(--v3-muted)`。
  - 将 `#projectsPage .local-project-list-panel` 改为 `height: auto; max-height: calc(100dvh - 150px); padding-bottom: 20px;`，并为 `.project-picker-section .resource-list` 与 `.project-conversation-list` 补充 `align-content: start; grid-auto-rows: max-content;`，消除短视口下的底部裁切；将残留 `7px`/`9px`/`12px` 圆角收敛至 `8px`/`10px`。
- `console/v3/assets/workspace.css`（缓存版本升级至 `?v=3.6.0`）：
  - 新增 `--v3-focus: #6b73a3;` 焦点令牌，收敛滚动条、`#ececee` 悬停色、资源卡边框与状态色到对应 CSS 变量。
  - 在 `body[data-console-version="v3"]` 下显式覆盖 V1 `assets/styles.css` 向 V3 渗漏的样式：`.user-actions` 字色、`.stat-card` 卡片与阴影、`.nav-item.active` 阴影清零、`#runsPage .run-toolbar`、`.run-input-shell`、`#runsPage .resource-item`、`.runs-output-panel .markdown-output`、`.tool-call`、`.chat-execution-step`、`.field-help code` 与 `.field-example pre`。
  - 统一 `.v3-brand-mark` / `.v3-icon-button` / `.v3-project-add` / `.version-badge` 圆角至 `8px`，`.login-card` 与 `dialog` / `.v3-conversation-search` 圆角统一为 `10px`，并将 `dialog` 阴影模糊半径收紧至 `16px`/`18px`。
- `console/v3/assets/chat-workspace.css`（缓存版本升级至 `?v=3.9.0`）：
  - 将状态点、用户消息链接、输入框边框与焦点色替换为 `--success` / `--v3-workbench-accent` / `--warning` / `--border-strong` / `--border-control` / `--v3-focus`，移除多余的 `var(--..., #hex)` 字面量回退。
  - 将 `7px`/`5px`/`9px` 控件圆角统一为 `8px`，将 `.v3-workbench-search` 与 `.v3-workbench-tile` 的 `14px` 面板圆角统一为 `10px`。
- `console/v3/assets/project-file-preview.css`（缓存版本升级至 `?v=3.6.1`）：
  - 将错误态硬编码 `#a83c3c` 替换为 `var(--error, #b42318)`。
- 全部 11 个 `console/v3/*.html`：
  - 统一升级 V3 CSS 缓存版本号至 `compatibility.css?v=3.2.0`、`workspace.css?v=3.6.0`、`chat-workspace.css?v=3.9.0`、`project-file-preview.css?v=3.6.1`。
- `docs/design/console-v3/DESIGN.md` 与 `docs/design/console-v3/.impeccable/design.json`：
  - 补充 `--v3-focus`、`--border-strong`、`--v3-workbench-accent` / `--v3-workbench-tint`、`code` 等宽字体定义及项目管理页左栏自适应与全站中性态收敛规范。
- `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`：
  - 追加第 8 项回归测试，校验 11 页 `R1` CSS 版本号、`compatibility.css` 零残留 V2 蓝/海军蓝色值与阴影、`#projectsPage` 自适应左栏、`workspace.css` V1 渗漏覆盖、`chat-workspace.css` 圆角统一与 `project-file-preview.css` 错误令牌。

## 2. 与设计说明的差异

- **细微增补（无偏离）**：`R0` 中 `app.js` 的 `logout()` 原位复位逻辑根据 `consoleVersion` 区分恢复 `"进入工作区"`（V3）与 `"登录控制台"`（V1/V2）；`loadMultiPage()` 采用纯字符串切分而非 `new URL()`，以零修改兼容 `console-navigation.test.cjs` 的最小 `vm` 沙箱。`R1` 中 `compatibility.css` 保留 17 个语义绿/琥珀/红状态色与 `#fff`，未强行替换为单一中性色，以维持审批、运行状态和报错卡片的语义辨识度。

## 关联文档

- [待办清单](../checklists/2026-11-25-console-v3-frontend-optimization-checklist.md)
- [设计说明](../specs/2026-11-25-console-v3-frontend-optimization-design.md)
- [实施计划](../plans/2026-11-25-console-v3-frontend-optimization.md)
- [执行提示词](../prompts/2026-11-25-console-v3-frontend-optimization-prompt.md)
- [进度账本（当前状态与验证证据唯一入口）](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)
