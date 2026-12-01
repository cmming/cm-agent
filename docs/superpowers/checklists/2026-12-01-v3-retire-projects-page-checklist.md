# V3 下线独立项目管理页（方案 A）待办清单

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 需求来源：用户先针对 V3 控制台在线环境评估“项目管理页面是否有存在必要”，经实时检查与全仓库代码盘点后提出方案 A，用户明确确认「使用方案 A」。
- Git 基线：`b06c48e`（保留本地既有的 `v3-chat-files-panel-phase1/2/3` 及本地配置文件修改，不回滚无关脏文件）
- 关联产物：[设计](../specs/2026-12-01-v3-retire-projects-page-design.md) · [计划](../plans/2026-12-01-v3-retire-projects-page.md) · [执行提示词](../prompts/2026-12-01-v3-retire-projects-page-prompt.md) · [实现说明](../implementation/2026-12-01-v3-retire-projects-page-implementation-design.md) · [进度账本（实时状态与证据唯一入口）](../progress/2026-12-01-v3-retire-projects-page-ledger.md)

## 当前范围与前置事实

- **纳入范围**：
  - 将原 V3 `/console/v3/projects.html` 独有的 6 项能力归位至各自最自然的 V3 入口：项目生命周期治理（重命名、归档、默认模型设置、已归档项目折叠）归位聊天侧栏；多来源（本机 + 配对设备）项目登记与设备项目新建会话归位聊天侧栏；项目文件脱敏正文搜索归位右侧工作台「文件与资料」；受控文件变更/白名单命令状态与 `UNKNOWN` 人工对账归位右侧工作台「运行记录」与 `runs.html`；固定 `project_*` 工具目录手工登记归位 `tools.html`；删除 `console/v3/projects.html` 并将旧书签安全 302 跳转至 `/console/v3/chat.html`。
- **不纳入范围**：
  - 不改动 V1（`index.html`）与 V2（`/console/v2/*`）页面、脚本及测试行为。
  - 零数据库 Schema / Flyway 迁移改动。
  - 不修改用户工作树中既有的本地配置文件与前期未提交成果。
- **关键假设与未验证项**：
  - 后端本地项目、配对设备项目及工具目录 REST API 均已完整存在（`LocalProjectController`、`ClientProjectController`），仅需补充旧入口兼容跳转与 `RunController` 只读项目上下文解析。
  - Rocky Linux 容器下的 PostgreSQL 16 / MySQL 8.4 Testcontainers 与远端测试服务部署后联调不在此本地未提交阶段执行，具体验证边界统一以[进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)为准。

## 任务列表

> 本清单只定义任务编号、范围、依赖与验收标准；实时进度、验证结果与阻塞统一见[进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)。

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T1` | 后端旧入口兼容跳转与 Run 详情项目上下文 | `ConsoleController.java`、`RunController.java`、`ConsoleControllerRoutingTest.java`、`RunControllerProjectContextTest.java` | 无 | `/console/v3/projects` 与 `/console/v3/projects.html` 返回 302 到 `/console/v3/chat.html` 且仅透传合法 UUID；`GET /api/runs/{runId}` 在主体具备 `project:read` 且租户/所有者精确匹配时返回 `projectContext`，否则为 `null` 且兼容旧构造器 | 服务端控制器单测与路由测试 |
| `T2` | 侧栏项目治理弹窗、归档折叠与多来源项目登记 | `chat-navigation.js`、`workspace.css`、`app.js`、`v3-chat-navigation.test.cjs` | `T1` | 项目行提供设置弹窗（拉取最新版本后重命名、默认模型配置、勾选确认归档与网络未知防重锁）；已归档项目默认折叠可切换；支持本机与配对设备双来源项目登记与发起设备项目会话；支持 `?projectId`/`?clientProjectId` 深链打开 | Node 前端单测 |
| `T3` | 右侧工作台正文脱敏搜索与页内管理入口收口 | `project-file-preview.js`、`project-file-preview.css`、`chat-workspace.js`、`app.js`、`v3-project-file-preview.test.cjs`、`v3-chat-workspace.test.cjs` | `T2` | 项目文件面板支持「同时搜索脱敏正文」开关并安全渲染 `正文`/`路径` 标签、摘要及计数；重命名后即时同步标题；输入栏菜单与工作台移除外部 `projects.html` 跳转并改用页内设置弹窗 | Node 前端单测 |
| `T4` | 可复用受控项目操作与 `UNKNOWN` 人工对账模块 | `project-operations.js`、`workspace.css`、`chat-workspace.js`、`app.js`、`v3-project-operations.test.cjs` | `T1` | `project-operations.js` 同时支持本机与配对设备项目的操作/命令预览、输出刷新、单次停止与带确认勾选/防重锁的 `UNKNOWN` 人工对账（归档项目只读），并接入聊天工作台「运行记录」Tab 与 `runs.html` 详情 | Node 前端单测 |
| `T5` | 工具治理页接入固定 `project_*` 工具目录登记 | `tools.html`、`app.js`、`v3-frontend-optimization.test.cjs` | 无 | `tools.html` 软探测 `/api/projects/capabilities`，无权限或未开启时静默隐藏；开放时可手工登记固定项目工具目录，成功后刷新列表，网络未知时锁定按钮防止重复提交 | Node 前端单测与控制台资源测试 |
| `T6` | 下线 `v3/projects.html` 并同步 10 个 V3 页面壳层与缓存版本 | `console/v3/*.html`（删 `projects.html`）、`ConsoleResourceTest.java`、`console-navigation.test.cjs`、`v3-frontend-optimization.test.cjs` | `T2`–`T5` | 删除 `console/v3/projects.html`；全部 10 个 V3 页面无 `/console/v3/projects.html` 导航链接，均按序以 `defer` 加载 15 份脚本（含 `project-operations.js?v=3.1.0`）并同步升级缓存版本；前端跨页导航兼容旧链接收敛至 `chat.html` | 控制台资源测试与 Node 静态壳层测试 |
| `T7` | 补齐文档、六份工作包产物并执行全套非容器验证 | `DESIGN.md`、`docs/superpowers/README.md`、本工作包 6 份文件 | `T1`–`T6` | V3 设计文档与工作包索引同步更新；六份工作包遵循单一状态源契约；全部 Node 单测、控制台与服务端相关测试执行结果完整回写账本 | `node --test`、Maven JDK 21 测试与 `git status` 检查 |

## 门禁要求

- **安全与权限门禁**：后端重定向严禁开放跳转或头注入（仅放行标准 UUID）；`RunController` 必须验证 `project:read` 权限与租户/所有者隔离；所有前端渲染避免未转义 HTML 拼接敏感文本；不泄露任何密钥、堆栈或敏感凭据。
- **兼容性门禁**：V1/V2 控制台入口和资产保持完整；`RunDetailResponse` 保留旧 2 参、3 参构造器；既有 `v3-chat-files-panel-phase1/2/3` 改动无回归。
- **测试门禁**：前端 Node 全量单测、控制台模块 Maven 测试与服务端受影响控制器测试均需在账本留下实际命令与结果；涉及容器/数据库的集成测试严禁在本机 Docker Desktop 运行。
