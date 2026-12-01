# V3 下线独立项目管理页（方案 A）设计说明

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-12-01-v3-retire-projects-page-checklist.md) · [计划](../plans/2026-12-01-v3-retire-projects-page.md) · [执行提示词](../prompts/2026-12-01-v3-retire-projects-page-prompt.md) · [实现说明](../implementation/2026-12-01-v3-retire-projects-page-implementation-design.md) · [进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)

## 背景与问题

在 V3 控制台演进至统一聊天工作区（`chat.html`）并完成右侧工作台「文件与资料」一至三期改造后，原独立页面 `/console/v3/projects.html` 的核心使用场景（项目列表、项目会话、文件树与脱敏文本预览、路径搜索、项目操作授权与审批）已高度重合于 `chat.html`。保留独立的「项目管理」页面反而带来三项体验割裂：

1. 导航心智重复：用户既可在聊天侧栏使用项目，又在「平台管理」看到「项目管理」，入口职责重叠。
2. 操作跳转打断：重命名、归档、修改项目默认模型、搜索文件正文、查看操作与 `UNKNOWN` 人工对账等低频治理操作被迫跳离聊天上下文。
3. 维护成本冗余：V3 需额外维护一份源自 V2 布局的 `projects.html` 与对应页面分支。

## 目标与非目标

- **目标**：采用经用户确认的**方案 A**，将原 V3 `projects.html` 剩余的 6 项独有能力全部迁移至其最自然归属的 V3 页面与组件中，随后正式下线 `/console/v3/projects.html`，并对旧书签提供安全兼容跳转。
- **非目标**：
  - 不删除或修改 V1、V2 控制台（包括 `/console/v2/projects.html`）及其专属脚本（`local-projects.js`、`client-projects.js`、`project-development.js`、`project-chat.js`）。
  - 不新增数据库表、不变更既有 Flyway 迁移脚本。
  - 不改变后端项目工具授权、审批、租户隔离或设备签名安全模型。

## 关键决定记录

| 编号 | 议题 | 决定 | 来源与依据 | 影响 |
|---|---|---|---|---|
| `D1` | V3 是否保留独立项目管理页 | 正式下线 `/console/v3/projects.html`，将 6 项剩余能力就地归位至聊天侧栏、工作台、运行记录页与工具治理页 | 用户明确确认「使用方案 A」 | 删除 `console/v3/projects.html` 与所有 V3 顶栏/侧栏导航项 |
| `D2` | 旧书签 `/console/v3/projects(.html)` 兼容策略 | 后端返回 `302 Found` 至 `/console/v3/chat.html`，仅透传经 `UUID.fromString` 校验的 `projectId` 或 `clientProjectId`；前端 SPA 路由同步收敛 | 防止开放重定向与响应头注入，同时避免已有链接 404 | `ConsoleController`、`app.js`、`chat-navigation.js`（支持深链自动定位） |
| `D3` | `runs.html` 如何识别项目 Run 并挂载受控操作面板 | 在 `RunController.RunDetailResponse` 增补可选 `projectContext` 字段（仅当主体拥有 `project:read` 且租户与所有者均匹配绑定记录时填充） | 避免浏览器端为普通 Run 猜测或暴力探测项目接口，兼顾最小权限与多租户隔离 | `RunController` 保持 2 参、3 参旧构造器向后兼容 |
| `D4` | 受控项目操作与 `UNKNOWN` 人工对账的复用边界 | 新增独立 V3 组件 `project-operations.js`，同时挂载在 `chat.html` 右侧工作台「运行记录」Tab 与 `runs.html` 详情区 | 兼顾会话内即时排查与跨会话事后审计对账，统一单次停止与防重锁语义 | 所有 10 个 V3 页面统一 `defer` 加载 `project-operations.js` |

## 能力归位映射

| 原 `projects.html` 能力 | 归位位置 | 交互与安全契约 |
|---|---|---|
| 项目重命名、默认模型配置、归档与已归档项目查看 | 聊天侧栏项目行 `...` 设置弹窗 + `#v3SidebarArchivedToggle` | 打开弹窗先 `GET` 核对最新 `version`；重命名携带 `expectedVersion`；默认模型复用 `CmAgentV3ProjectModelConfiguration`；归档强制勾选确认并配备网络未知防重锁（仅 4xx 解锁）；归档项目默认折叠（当前打开者保持可见） |
| 配对设备项目登记与发起会话 | 聊天侧栏 `#v3ProjectRegistration` 来源切换 + 项目分支「新建会话」 | 双来源同时开放时展示「服务端本机 / 已配对设备」切换；设备目录选择经 `/api/client-projects/selections` 与 `CmAgentClientProjects.waitForTask` 核对原 `requestId`；设备项目分支支持按能力发起新会话 |
| 项目文件脱敏正文搜索 | 聊天右侧工作台「文件与资料」`project-file-preview.js` | 项目模式增加「同时搜索脱敏正文」勾选框（默认 `false`），支持本机与配对设备两种来源；使用 `textContent` 安全渲染 `正文`/`路径` 标签、两行脱敏摘要与 `scanned`/`skipped`/`partial` 统计 |
| 项目文件变更、白名单命令输出/停止与 `UNKNOWN` 人工对账 | 聊天右侧工作台「运行记录」Tab + `runs.html` 详情（`project-operations.js`） | 本机项目读取 `GET /api/projects/{id}/operations` 并复用 `CmAgentProjectDevelopment` 精确预览与输出刷新；配对设备项目支持命令编号核对、停止与对账；单次停止与 `UNKNOWN` 人工对账均带显式确认与网络未知防重锁；已归档项目只读 |
| 固定 `project_*` 工具目录手工登记 | 「平台管理 → 工具治理」`tools.html` `#projectToolCatalogSection` | 软探测 `GET /api/projects/capabilities`（403/404 或未启用时静默隐藏）；触发 `POST /api/projects/tools` 成功后自动刷新工具列表，网络未知锁定防止重放 |
| 旧链接 `/console/v3/projects(.html)` 访问 | `ConsoleController` + `app.js` + `chat-navigation.js` | 服务端 302 收敛 + 前端导航收敛 + `chat.html` 读取 `?projectId` / `?clientProjectId` 自动展开并定位项目 |

## 验收标准

1. V3 全部 10 个剩余页面不出现指向 `/console/v3/projects.html` 的导航链接，且 `console/v3/projects.html` 已从静态资源移除。
2. 服务端对 `/console/v3/projects` 与 `/console/v3/projects.html` 返回 `302` 跳转至 `/console/v3/chat.html`，非法查询参数（含 CRLF、外部 URL、非 UUID 字符串）一律丢弃。
3. `GET /api/runs/{runId}` 仅在主体具备 `project:read` 且匹配租户与所有者时返回 `projectContext`，无权限或跨主体一律返回 `null`。
4. 6 项迁移能力均有自动化单元测试覆盖（包含脱敏、防重锁、版本冲突/刷新与归档只读边界），不破坏既有 V1/V2 及 V3 一至三期能力。

> 当前任务状态与实际验证证据见[进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)。
