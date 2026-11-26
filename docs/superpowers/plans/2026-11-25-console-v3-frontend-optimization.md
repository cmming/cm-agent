# Console V3 前端专项优化实施计划

- 日期：`2026-11-25`
- 主题：`console-v3-frontend-optimization`
- 修订：`R1`（修订日期：`2026-11-25`；保留 `R0` 历史任务 `T0`~`T5`，新增 `R1` 执行顺序 `T6`~`T8`）
- 工作模式：`mode=default`

> 本计划定义任务执行顺序、涉及文件与预期验证方法；实际执行状态与命令输出唯一见[进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)。

## 执行顺序与任务分解

### 1. `T0` 契约与根因核对
- **依赖**：无
- **操作**：
  1. 核对 `ConsoleResourceTest.java` 与 `console-navigation.test.cjs` 对 V3 HTML 脚本顺序、版本号与 V2 共享业务 ID 的断言。
  2. 核对 6 份 V2 CSS 是否已被 `compatibility.css` 完整覆盖。
  3. 定位登录 401 锁死、Cookie 启动异常、级联 500、跨页参数丢失及 6 项实屏渲染缺陷的精确代码位置。
- **预期验证**：运行基线 `node --test cm-agent-console/src/test/js/*.test.cjs` 确认现有基线测试全部通过。

### 2. `T1` 登录 401、Cookie 启动异常与统一错误/授权常量
- **依赖**：`T0`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/console-core.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/local-projects.js`
- **操作**：
  1. 在 `console-core.js` 扩展 `createApiClient.request`/`stream` 支持 `skipUnauthorizedHandler`，增强 `formatError()` 中文 5xx/401 兜底，并导出 `OPERATION_AUTHORIZATION_LABELS` 与 `operationAuthorizationLabel()`。
  2. 在 `app.js` 修改 `login()`、`logout()` 与 `initializeMultiPage()`。
  3. 在 `local-projects.js` 统一能力提示中的三档授权文案。
- **预期验证**：Node.js 单元测试验证 401 登录恢复、`formatError` 中文化及 Cookie 模式非 401 报错展示。

### 3. `T2` 局部 500 降级、跨页参数保留与运行深链
- **依赖**：`T1`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`
- **操作**：
  1. 在 `state` 中增加各资源列表加载错误标记，并在成功/登出时清理。
  2. 将 `overviewPage`、`agentsPage`、`toolsPage` 与 `#refreshToolsBtn` 改为 `Promise.allSettled`，在 `updateOverview()`、`renderAgents()`、`renderTools()` 中区分失败态与真实空态。
  3. 改造 `loadMultiPage()`、`handleMultiPageLink()`、`handleMultiPageHistory()` 保留 `?search#hash`，支持总览点击最近运行直达 `runs.html?agentId=...&runId=...`，并绑定 `#startModelConfigCreateBtn` 复位编辑态。
- **预期验证**：Node.js 单元测试覆盖 `overviewPage`/`agentsPage`/`toolsPage` 局部 500 降级及 `loadMultiPage`/`handleMultiPageLink` 查询参数与锚点保留。

### 4. `T3` V3 样式瘦身、令牌收敛与 6 项视觉缺陷修复
- **依赖**：`T0`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/workspace.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/workspace.js`
  - `docs/design/console-v3/DESIGN.md`
- **操作**：
  1. 补齐 `workspace.css` 缺失令牌并修复欢迎页双图标、`<select>` 双箭头、`#runsPage` 纵向裁切、侧栏横向滚动条、弹窗阴影及通配符 `prefers-reduced-motion`。
  2. 修复 `chat-workspace.css` 右栏多标签横向滚动与聊天输入栏下拉间距、窄屏单列网格。
  3. 清理 `compatibility.css` 中冲突的 V2 蓝色渐变/焦点/旧壳层规则，修复技能页窄栏折行与审计页桌面宽度适配。
  4. 在 `workspace.js` 中按需创建 `#v3ContextScrim`；同步更新 `docs/design/console-v3/DESIGN.md`。
- **预期验证**：CSS 契约断言与 `impeccable detect --json` 静态扫描。

### 5. `T4` 全部 11 个 V3 HTML 壳层瘦身与统一
- **依赖**：`T1`、`T2`、`T3`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html`（共 11 个文件）
- **操作**：
  1. 11 页统一移除 6 份重复 V2 CSS 链接，升级变更资源 `?v=`，14 个预载脚本保持原顺序并统一添加 `defer`。
  2. 9 个非聊天页移除无效 `#v3ContextToggle`、空 `#v3ContextPanel` 与硬编码静态 `管` 头像。
  3. `local-client.html` 移除静态连接绿点；`projects.html` 修正面包屑并统一三档授权文案；`skills.html` 补齐面包屑 `aria-hidden`；`model-configs.html` 添加 `#startModelConfigCreateBtn`。
- **预期验证**：全量 11 页 V2 共享 ID 零丢失校验、`console-navigation.test.cjs` 与 `ConsoleResourceTest.java`。

### 6. `T5` 回归测试、契约验证与工作包同步（`R0`）
- **依赖**：`T1`、`T2`、`T3`、`T4`
- **涉及文件**：
  - `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`
  - `cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java`
  - `docs/superpowers/` 六件套与 `docs/superpowers/README.md`
- **操作**：
  1. 新增 `v3-frontend-optimization.test.cjs` 覆盖全部行为与静态契约。
  2. 同步 `ConsoleResourceTest.java` 的 V3 资源版本号与瘦身/壳层断言。
  3. 在 Node.js 与 JDK 21 Maven 下执行验证并回填权威账本。

### 7. `T6`（`R1` 新增）`compatibility.css` V2 蓝灰清零与项目管理页左栏修复
- **依赖**：`T3`、`T5`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css`
- **操作**：
  1. 移除 V2 遗留顶栏、头像、版本标签、登录卡片海军蓝阴影与旧版聊天蓝色渐变规则。
  2. 收敛项目管理页、本机客户端页、技能页、工具表单及全局残留的 84 个 V2 蓝灰/深海军蓝硬编码色值到 V3 语义令牌，并修复 `.markdown-code-block .chat-copy-status` 浅色对比度缺陷。
  3. 将 `#projectsPage .local-project-list-panel` 调整为 `height: auto; max-height: calc(100dvh - 150px); padding-bottom: 20px;` 并为左栏列表补充 `grid-auto-rows: max-content`，统一残留 `7px`/`9px`/`12px` 圆角到 `8px`/`10px`。
- **预期验证**：CSS 花括号配平校验、残留色值扫描与 `impeccable detect`。

### 8. `T7`（`R1` 新增）V1 样式渗漏覆盖、全站细节打磨与缓存版本同步
- **依赖**：`T6`
- **涉及文件**：
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/workspace.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.css`
  - `cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html`（共 11 个文件）
  - `docs/design/console-v3/DESIGN.md`、`docs/design/console-v3/.impeccable/design.json`
- **操作**：
  1. 在 `workspace.css` 新增 `--v3-focus: #6b73a3`，显式覆盖 V1 `styles.css` 向 V3 渗漏的 `.user-actions`/`.stat-card`/`.nav-item.active`、`#runsPage` 各块、`.tool-call`/`.chat-execution-step` 与 `.field-help code`/`.field-example pre`。
  2. 清理 `workspace.css`、`chat-workspace.css`、`project-file-preview.css` 的散落硬编码色值、冗余 `var()` 回退色与 `7px`/`9px`/`14px` 非标圆角，收紧 `dialog` 阴影。
  3. 同步升级 11 个 V3 HTML 的样式版本（`v=3.2.0`/`3.6.0`/`3.9.0`/`3.6.1`）并更新 V3 `DESIGN.md` 与 `.impeccable/design.json`。
- **预期验证**：Node.js 契约断言、`ConsoleResourceTest` 与 `impeccable detect --json`。

### 9. `T8`（`R1` 新增）二轮契约回归测试、全量验证与 `R1` 工作包修订
- **依赖**：`T6`、`T7`
- **涉及文件**：
  - `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`
  - `docs/superpowers/` 六件套与 `docs/superpowers/README.md`
- **操作**：
  1. 在 `v3-frontend-optimization.test.cjs` 追加 `R1` 契约测试（验证零残留 V2 蓝/海军蓝色值、项目管理页自适应左栏、V1 渗漏覆盖、焦点令牌、圆角统一与 11 页最新 CSS 版本号）。
  2. 执行全量 Node.js 测试、JDK 21 Maven `cm-agent-console` 测试、`impeccable detect --json` 与 `git status` 范围核对（严禁 `git commit`）。
  3. 同步修订六件套工作包至 `R1` 并在唯一权威账本记录恢复、差异、结果与限制。

## 关联文档

- [待办清单](../checklists/2026-11-25-console-v3-frontend-optimization-checklist.md)
- [设计说明](../specs/2026-11-25-console-v3-frontend-optimization-design.md)
- [执行提示词](../prompts/2026-11-25-console-v3-frontend-optimization-prompt.md)
- [实现说明](../implementation/2026-11-25-console-v3-frontend-optimization-implementation-design.md)
- [进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)
