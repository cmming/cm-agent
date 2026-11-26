# Console V3 前端专项优化设计说明

- 日期：`2026-11-25`
- 主题：`console-v3-frontend-optimization`
- 修订：`R1`（修订日期：`2026-11-25`）
- 工作模式：`mode=default`

## 1. 背景与目标

基于对 CM Agent 控制台代码（`cm-agent-console`）的技术审计以及在 `http://192.168.5.149:8080/console/v3/` 上对全部 10 个 V3 页面的实屏巡检，识别出以下核心前端问题：
1. **资源重复与样式打架**：全部 11 个 V3 页面重复引入 6 份 V2 CSS（共约 161.5 KB），而 `compatibility.css`（3,150 行）已完整克隆其规则，且夹杂大量 V2 蓝底侧栏、渐变条、高优先级焦点覆盖和旧壳层断点。
2. **高影响交互缺陷**：登录 401 错误触发全局 `onUnauthorized()` → `logout()` 导致登录按钮卡在“处理中…”且提示锁死；Cookie 模式刷新后启动异常被 `if (state.token)` 静默吞掉；总览/Agent/工具页采用 `Promise.all` 导致单个 `/api/tools` 500 阻断整页或展示伪造 `0` / 误导空态；跨页导航丢弃 `?query#hash` 且总览点击最近运行无法直达详情。
3. **壳层割裂与 6 项实屏渲染缺陷**：9 个非聊天页暴露无效“上下文”按钮、空右栏和硬编码“管”头像；本机客户端页展示误导性的静态“控制台服务已连接”绿点；三档授权术语在聊天页、项目管理页和能力提示中存在三套口径；实屏复现欢迎页双 `</>` 图标、`.runs-hero` 纵向文字裁切、`<select>` 双箭头、工作台 4 标签挤出加宽按钮、侧栏横向滚动条、技能页窄栏折行和审计页 1440px 横向溢出。

## 2. 已确认决定与非目标

| 编号 | 事项 | 决定 | 影响范围 |
|---|---|---|---|
| `D1` | 首要优化方向 | 优先完成 V3 性能瘦身与架构收敛（移除重复 V2 CSS、收敛令牌与统一 10 页顶栏壳层） | 11 个 V3 HTML、V3 CSS、`workspace.js` |
| `D2` | 功能修复范围 | 同期落地高影响修复（登录 401、Cookie 启动报错、局部 500 降级、跨页查询参数/运行直达）与 6 项实屏视觉修复 | `console-core.js`、`app.js`、`local-projects.js`、V3 CSS |
| `D3` | 历史版本与后端边界 | 严禁改动后端 Java/SQL 及 V1 `index.html`、V2 `console/v2/*.html`、V2 CSS 与 V2 `DESIGN.md` | 严格隔离在 V3 与向后兼容的共享 JS 中 |
| `D4` | 脚本预载与 DOM ID 契约 | 保留 11 个 V3 页面一致的 14 个 `<script>` 列表（添加 `defer` 置于 `src` 之后）并保留全部 V2 共享业务 ID | 满足 `console-navigation.test.cjs` 与 `ConsoleResourceTest.java` |
| `D5` | （`R1` 新增）二轮令牌深度收敛与不提交约束 | 复用本工作包推进第二轮 V3 样式收敛：清零 `compatibility.css` 残留 V2 蓝灰/深海军蓝硬编码，在 `workspace.css` 中按 V3 作用域拦截 V1 `styles.css` 蓝底渐变与阴影渗漏，修复项目管理页左栏短视口裁切，并严格不执行 Git 提交 | 全部 V3 CSS、11 个 V3 HTML、V3 `DESIGN.md` / `.impeccable/design.json` |

## 2.1 修订差异记录（`R0` → `R1`）

| 差异编号 | 类别 | 调整前后 | 来源 / 依据 | 影响任务 / 决定 / 验收 | 采用状态 |
|---|---|---|---|---|---|
| `C1` | 新增 | `R0` 仅清理了 `compatibility.css` 顶层高冲突规则，仍残留 101 个 V2 蓝灰/海军蓝硬编码色值、4 处海军蓝阴影及 `projects.html` 固定 `clamp(480px, calc(100dvh - 330px), 680px)` 导致的“项目会话”底部裁切 → `R1` 全面收敛为 V3 语义令牌并改为自适应高度 + 内容行高网格 | 用户指令“继续前端第二轮优化 但是不提交” + 实屏截图 `final_step_226.png` 与 `impeccable detect` 复扫 | `T6`、`T8`、`D5` | 已采用 |
| `C2` | 新增 | `R0` 未覆盖 V1 `assets/styles.css` 向 V3 渗漏的蓝底渐变与深蓝字色/阴影（`.user-actions`、`.stat-card`、`.nav-item.active`、`#runsPage` 工具条/输出区/列表、`.tool-call`、`.chat-execution-step`、`.field-help code`、`.field-example pre`）→ `R1` 在 `workspace.css` 中显式以 V3 中性令牌隔离，并引入 `--v3-focus`、收敛 `7px`/`9px`/`14px` 非标圆角及弹窗阴影 | `impeccable detect` 与 `assets/styles.css` 源码核对（不改动 V1 文件原则下仅做 V3 侧覆盖） | `T7`、`T8`、`D5` | 已采用 |
| `C3` | 澄清 | 明确 `R1` 严禁执行 `git commit` / `push` / 远端部署，本地验收以全量 Node.js + JDK 21 Maven + `impeccable detect` + `git status` 范围隔离为准 | 用户指令“但是不提交” | `T8`、`D3`、`D5` | 已采用 |

## 3. 核心技术方案

### 3.1 认证错误处理与中文兜底（`console-core.js` + `app.js`）
- `createApiClient.request` / `stream` 支持 `options.skipUnauthorizedHandler`（从 `fetchOptions` 解构剔除，不透传给 `fetchImpl`）。当 `response.status === 401 && skipUnauthorizedHandler` 时跳过 `onUnauthorized()`，走结构化错误构造路径，保留 `error.status`、`error.code`、`error.errorId`。
- `formatError()` 将 Spring 默认 5xx 英文短语（如 `"Internal Server Error"`）与 401 `"Unauthorized"` 改写为可读中文，并继续附带服务端 `errorCode` / `errorId`。
- `login()` 提交 `/api/auth/login` 与紧随其后的 `/api/auth/me` 均传 `skipUnauthorizedHandler: true`；失败时仅在已取得过 `state.token` 时调用 `clearServerSession()`，清空密码输入框并在 `#loginStatus` 展示脱敏错误原因，`withSubmitState` 正常解锁 `#loginBtn`。
- `logout()` 在 `isMultiPage && currentPage === "login"` 且无显式重定向目标时原位复位登录按钮，避免无意义的整页重定向。
- `initializeMultiPage()` 在首个异步请求前捕获 `initSession = sessionEpoch.capture()`，仅以 `sessionEpoch.isCurrent(initSession)` 判断是否展示启动错误，移除错误的 `if (state.token)` 门控。

### 3.2 局部失败降级与跨页深链（`app.js`）
- 在 `state` 新增 `agentsLoadError`、`modelConfigsLoadError`、`toolsLoadError`、`localExamplesLoadError`、`runsLoadError`，在成功加载或登出时复位。
- `overviewPage`、`agentsPage`、`toolsPage` 及 `#refreshToolsBtn` 改为 `Promise.allSettled`，单接口失败不阻断已成功数据渲染；`loadCurrentPage` 返回局部失败汇总文案给 `loadInitialData` 显示在 `#globalStatus`，避免被正常结束时的空 `setStatus` 清空。
- `updateOverview()` 在 `agentsLoadError`/`toolsLoadError`/`runsLoadError` 置位时显示 `"加载失败"` 而非伪造 `0`；点击最近运行在多页模式下跳转 `${multiPagePaths.runsPage}?agentId=...&runId=...`，`runsPage` 读取查询参数选中目标 Agent 并调用 `loadRunDetail(runId)`。
- `loadMultiPage()` 以纯字符串切分 `pathname`、`search`、`hash`（保持与 `console-navigation.test.cjs` 的 `vm` 沙箱兼容），仅用白名单校验后的纯 `pathname` 拉取 HTML，使用完整 `${pathname}${search}${hash}` 更新 `history`，命中锚点时平滑定位，否则回顶。
- `handleMultiPageLink()` 与 `handleMultiPageHistory()` 透传完整 `pathname + search + hash`，修复聊天页到 `projects.html?projectId=...` 的跨页传参断链。
- 绑定 `#startModelConfigCreateBtn` 点击调用 `resetModelConfigForm()`，避免编辑模型配置时点击“新建模型配置”误覆盖正在编辑的条目。

### 3.3 样式瘦身、令牌收敛与 6 项视觉修复
- **零损失移除 6 份 V2 CSS**：11 个 V3 HTML 移除 `multipage.css`、`sandbox-endpoints.css`、`skill-artifacts.css`、`workbench.css`、`local-projects.css`、`local-client.css`（全部规则已内嵌在 `compatibility.css`）。
- **令牌与清理**：在 `workspace.css` 补齐 `--v3-hover: #ececee`、`--error: #b42318`、`--border-control: #8e8e98`（满足 ≥3:1 控件边框对比度）；收敛 `compatibility.css` 中 V2 蓝底侧栏、渐变条、蓝色选中背景、旧版焦点覆盖与未定义 `--line`/`--accent-soft`；将通配符 `prefers-reduced-motion` 替换为定向降动效规则。
- **6 项实屏缺陷定向修复**：
  1. 移除 `workspace.css` 重复 `.chat-welcome::before`，居中 `.v3-chat-welcome-mark`。
  2. `#runsPage.runs-page` 显式 `align-content: start; grid-auto-rows: max-content;` 且 `.runs-hero { height: auto; overflow: visible; }`。
  3. `select` 显式加 `-webkit-appearance: none; -moz-appearance: none; appearance: none; background-size: 12px 12px;` + `::-ms-expand { display: none; }`，修正聊天输入栏和侧栏 `select` 的右侧 `padding` 避免文字压箭头。
  4. `.v3-workbench-header` 增加 `min-width: 0; overflow: hidden;`，`.v3-workbench-tabs` 增加 `flex: 0 1 auto; max-width: 100%; overflow-x: auto; overflow-y: hidden;`；`< 450px` 折叠 `.v3-workbench-grid` 为单列。
  5. `.v3-sidebar-scroll` 改为 `overflow-x: hidden; overflow-y: auto;`，约束 `#sidebarNav`/`.v3-nav-section` `min-width: 0; max-width: 100%;`。
  6. 技能页 `.skills-page-note` 放宽为 `max-width: 44ch; text-wrap: balance;`、沙箱端点标题 `white-space: nowrap` 且操作区允许折行；审计页移除 `td:nth-child(2)/td:nth-child(5)` 强制 `min-width: 180px` 并将 `.data-table` 改为 `width: 100%; min-width: 720px;` 配合均衡列宽。

### 3.4 V3 顶栏壳层统一与授权术语对齐
- 9 个非聊天 V3 页面移除无功能的 `#v3ContextToggle`、空 `#v3ContextPanel` 与静态 `管` 头像；`workspace.js` 仅在存在 `#v3ContextPanel` 时按需创建 `#v3ContextScrim`。
- V3 `local-client.html` 移除静态误导绿点 `.online-dot` 与“控制台服务已连接”。
- V3 `projects.html` 面包屑改为 `当前工作区 / 项目管理`（分隔符补 `aria-hidden="true"`，同步补齐 `skills.html` 分隔符），`<select id="projectAuthorizationMode">` 与 `local-projects.js` 统一为 `操作前询问 / 高风险时询问 / 完全访问`（V2 `projects.html` 保持原样以兼容 V2 测试）。

### 3.5 （`R1` 新增）二轮令牌深度收敛、V1 样式防渗漏与项目页左栏自适应
- **`compatibility.css` V2 色彩与死规则清零**：移除无用的 V2 顶栏/头像/版本标签/登录卡片海军蓝阴影与聊天蓝色渐变规则；将项目管理页（`#projectsPage`）、本机客户端页（`#localClientPage`）、技能页（`.skills-page-note`、`.skill-release-workspace`、`.skill-resource-link`）、工具表单（`.http-form-field`）与模态框遮罩中全部 V2 蓝灰边框、浅蓝选中底与深海军蓝字色统一替换为 `--v3-border` / `--border-strong` / `--v3-surface` / `--v3-side` / `--v3-hover` / `--v3-ink` / `--v3-muted` / `--accent` / `--v3-focus`；同时修复 `.markdown-code-block .chat-copy-status` 遗留的浅色文字 `#e8eef8` 在 V3 浅底下的低对比度问题。
- **项目管理页左栏短视口修复**：将 `#projectsPage .local-project-list-panel` 从固定 `height: clamp(480px, calc(100dvh - 330px), 680px)` 改为 `height: auto; max-height: calc(100dvh - 150px); padding-bottom: 20px;`，并为 `.project-picker-section .resource-list` 与 `.project-conversation-list` 补充 `align-content: start; grid-auto-rows: max-content;`，彻底解决左侧“项目会话”在短视口下被底部裁切的问题。
- **V1 `styles.css` 渗漏隔离与全站细节统一**：在不修改 `assets/styles.css` 的前提下，于 `workspace.css` 中增加 `--v3-focus: #6b73a3;`，显式覆盖 `.user-actions`、`.stat-card`、`.nav-item.active`、`#runsPage .run-toolbar`、`.run-input-shell`、`#runsPage .resource-item`、`.runs-output-panel .markdown-output`、`.tool-call`、`.chat-execution-step`、`.field-help code` 与 `.field-example pre`；收敛 `workspace.css` / `chat-workspace.css` / `project-file-preview.css` 中非标 `7px`/`9px`/`14px` 圆角到 `8px`/`10px` 体系并收紧 `dialog` 阴影模糊半径（`16px`/`18px`）；同步升级全部 11 个 V3 HTML 的样式缓存版本（`compatibility.css?v=3.2.0`、`workspace.css?v=3.6.0`、`chat-workspace.css?v=3.9.0`、`project-file-preview.css?v=3.6.1`）及 V3 `DESIGN.md` / `.impeccable/design.json`。

## 4. 关键约束与验收标准

- 不引入 `.innerHTML`、`localStorage`、`sessionStorage`；不改变任何后端接口契约与认证安全边界。
- 全部既有 Node.js 单元测试、新增优化回归测试与 JDK 21 `ConsoleResourceTest` 均通过。
- 当前执行状态与验证结果唯一见[进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)。

## 关联文档

- [待办清单](../checklists/2026-11-25-console-v3-frontend-optimization-checklist.md)
- [实施计划](../plans/2026-11-25-console-v3-frontend-optimization.md)
- [执行提示词](../prompts/2026-11-25-console-v3-frontend-optimization-prompt.md)
- [实现说明](../implementation/2026-11-25-console-v3-frontend-optimization-implementation-design.md)
- [进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)
