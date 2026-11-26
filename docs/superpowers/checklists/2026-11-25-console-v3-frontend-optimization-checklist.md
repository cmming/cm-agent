# Console V3 前端专项优化待办清单

- 日期：`2026-11-25`
- 主题：`console-v3-frontend-optimization`
- 修订：`R1`（修订日期：`2026-11-25`，保留 `R0` 基线 `T0`~`T5`，新增二轮视觉与令牌收敛任务 `T6`~`T8`）
- 工作模式：`mode=default`
- Git 基线：`947c986`（工作区原有未提交改动保持原状；本轮明确要求不执行 Git 提交）
- 需求来源：首轮（`R0`）完成并实屏验收后，用户明确指令“继续前端第二轮优化 但是不提交”，在严守纯前端、不改后端与 V1/V2 边界的前提下，完成 `compatibility.css` 残留 V2 蓝灰/海军蓝清零、V1 `styles.css` 渗漏覆盖、项目管理页左栏短视口适配及全站 V3 令牌/圆角统一。

## 当前范围与硬边界

- **纳入范围**：`cm-agent-console` 模块下全部 11 个 V3 HTML 入口、V3 CSS（`compatibility.css`、`workspace.css`、`chat-workspace.css`、`project-file-preview.css`）、`workspace.js`、共享脚本（`console-core.js`、`app.js`、`local-projects.js`）、前端测试（Node.js + `ConsoleResourceTest.java`）及 V3 设计规范（`docs/design/console-v3/DESIGN.md`、`.impeccable/design.json`）。
- **明确排除（非目标）**：不修改任何后端 Java/SQL/Flyway 代码；不修改 V1 `index.html`、V1 `assets/styles.css`、V2 `console/v2/*.html`、V2 样式文件及 V2 `DESIGN.md`；不向生产前端引入 `localStorage` / `sessionStorage` / `.innerHTML`；本轮不执行 `git commit` / `push` / 远端部署。
- **外部前提与未验证项**：`R1` 样式改动保留在本地工作区未提交/未部署，远端服务 `192.168.5.149:8080` 在重新打包重启前不会反映 `R1` 的新样式版本（`v=3.2.0`/`3.6.0`/`3.9.0`/`3.6.1`）。

## 任务清单

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T0` | 核对 V3/V2 样式重复率、脚本预载与 DOM ID 契约及缺陷根因 | `cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java`、`cm-agent-console/src/test/js/console-navigation.test.cjs`、共享脚本与 V3 CSS | 无 | 明确 6 份 V2 CSS 已被 `compatibility.css` 完整覆盖、11 页需保持一致的 14 脚本预载顺序与 V2 共享 ID 零丢失边界 | 脚本核对 + 基线 `node --test` |
| `T1` | 修复登录 401 按钮锁死与 Cookie 模式启动报错静默吞没，统一中文 5xx/401 兜底与三档授权常量 | `cm-agent-console/src/main/resources/META-INF/resources/assets/console-core.js`、`cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`、`cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/local-projects.js` | `T0` | 登录 401 不触发 `onUnauthorized()` / `logout()`，按钮复位可重试且清空密码；Cookie 模式刷新非 401 异常显示在 `#globalStatus`；原始英文 `"Internal Server Error"` 转为可读中文并保留 `errorCode`/`errorId` | Node.js 单元测试 |
| `T2` | 实现总览/Agent/工具页局部 500 降级、跨页查询参数/锚点保留、总览运行直达详情与模型配置新建复位 | `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js` | `T1` | `/api/tools` 500 时总览展示“加载失败”而不显示伪造 `0` 且仍加载运行记录，Agent 页正常渲染列表，工具页提示加载失败而非“暂无 Tool”；`loadMultiPage` 与链接拦截保留 `?search#hash`；总览点击最近运行直达运行详情 | Node.js 单元测试 |
| `T3` | 清理 V3 样式冲突与令牌缺口，修复 6 项实屏视觉与布局缺陷 | `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css`、`workspace.css`、`chat-workspace.css`、`workspace.js`、`docs/design/console-v3/DESIGN.md` | `T0` | 消除欢迎页双 `</>` 图标、运行页 `.runs-hero` 纵向裁切、`<select>` 双箭头、工作台多标签挤出加宽按钮、侧栏横向滚动条、技能页窄栏折行与审计页 1440px 横向溢出；补齐 `--v3-hover`/`--error`/`--border-control` 并移除通配符 `prefers-reduced-motion` | 静态契约测试 + `impeccable detect` |
| `T4` | 瘦身并统一全部 11 个 V3 HTML 壳层（移除 6 份重复 V2 CSS、14 脚本加 `defer`、清理 9 页无效顶栏控件与统一术语） | `cm-agent-console/src/main/resources/META-INF/resources/console/v3/*.html` | `T1`、`T2`、`T3` | 11 个 V3 页面零引用 V2 CSS、14 脚本顺序完全一致且带 `defer`、V2 共享业务 ID 零丢失；9 个非聊天页移除 `#v3ContextToggle`/`#v3ContextPanel`/静态 `管` 头像；本机客户端页移除静态绿点；项目管理页统一面包屑与“操作前询问/高风险时询问/完全访问”三档口径 | 静态脚本校验 + `ConsoleResourceTest` |
| `T5` | 补充前后端契约回归测试并完成全量前端验证与工作包同步（`R0`） | `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`、`cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java`、本工作包六件套 | `T1`、`T2`、`T3`、`T4` | Node.js 全量测试与 JDK 21 `mvn -pl cm-agent-console test` 全部通过；未改动后端与 V1/V2；文档与索引齐全 | `node --test` + `mvn -pl cm-agent-console test` + `impeccable detect` |
| `T6` | （`R1` 新增）收敛 `compatibility.css` 残留 V2 蓝灰/深海军蓝硬编码、死规则与海军蓝阴影，并修复项目管理页左栏短视口裁切 | `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css` | `T3`、`T5` | 清除 V2 顶栏/头像/登录壳层死规则与海军蓝阴影；`compatibility.css` 零残留 V2 蓝底选中态、蓝灰边框与深海军蓝字色（仅保留语义绿/琥珀/红及 `#fff`）；项目管理页左栏采用 `height: auto; max-height: calc(100dvh - 150px);` 与 `grid-auto-rows: max-content` 消除短视口“项目会话”裁切；花括号配平 | 正则与契约测试 + `impeccable detect` |
| `T7` | （`R1` 新增）消除 V1 `styles.css` 向 V3 的样式渗漏，统一全站 V3 焦点令牌、圆角与阴影并升级 11 页样式版本号 | `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/workspace.css`、`chat-workspace.css`、`project-file-preview.css`、全部 11 个 `console/v3/*.html`、`docs/design/console-v3/DESIGN.md`、`docs/design/console-v3/.impeccable/design.json` | `T6` | 新增 `--v3-focus: #6b73a3`；在 `workspace.css` 中按 `body[data-console-version="v3"]` 覆盖 V1 `.user-actions`/`.stat-card`/`.nav-item.active`、`#runsPage` 工具条/输入框/列表/输出区、`.tool-call`/`.chat-execution-step`/`.field-help code`/`.field-example pre`；收敛非标 `7px`/`9px`/`14px` 圆角到 `8px`/`10px` 体系与紧凑弹窗阴影；11 个 V3 HTML 同步升级 CSS `?v=` 至 `3.2.0`/`3.6.0`/`3.9.0`/`3.6.1`；同步规范文档 | 契约测试 + `impeccable detect` |
| `T8` | （`R1` 新增）补充二轮契约回归测试、执行全量本地验证并修订工作包至 `R1`（严守不提交） | `cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs`、本工作包六件套、`docs/superpowers/README.md` | `T6`、`T7` | 新增 `R1` 契约测试并随全量 Node.js 测试与 JDK 21 `ConsoleResourceTest` 全部通过；`impeccable detect` 告警较 `R0` 显著下降；`git status` 确认未触碰后端与 V1/V2 且未执行 `git commit` | `node --test` + `mvn -pl cm-agent-console test` + `impeccable detect` + `git status` |

## 门禁与关联产物

- **必需门禁**：Node.js 前端测试全通过；JDK 21 下 `mvn -pl cm-agent-console test` 全通过；`app.js`/`console-core.js`/`workspace.js`/`chat-workspace.js` 不包含 `.innerHTML`、`localStorage`、`sessionStorage`；V1/V2 HTML、V1/V2 CSS 及后端代码保持未改动；本轮不得执行 `git commit` / `push` / 部署。
- **后续建议（未纳入本轮范围）**：待确认需要提交并重新构建部署服务端后，在 `http://192.168.5.149:8080/console/v3/` 对 `projects.html`、`runs.html`、`skills.html`、`local-client.html`、`tools.html` 与 `chat.html` 进行 `R1` 实屏抽检。
- **关联文档**：
  - [设计说明](../specs/2026-11-25-console-v3-frontend-optimization-design.md)
  - [实施计划](../plans/2026-11-25-console-v3-frontend-optimization.md)
  - [执行提示词](../prompts/2026-11-25-console-v3-frontend-optimization-prompt.md)
  - [实现说明](../implementation/2026-11-25-console-v3-frontend-optimization-implementation-design.md)
  - [进度账本（当前状态与验证证据唯一入口）](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)
