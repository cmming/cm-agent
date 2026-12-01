# V3 下线独立项目管理页（方案 A）实施计划

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-12-01-v3-retire-projects-page-checklist.md) · [设计](../specs/2026-12-01-v3-retire-projects-page-design.md) · [执行提示词](../prompts/2026-12-01-v3-retire-projects-page-prompt.md) · [实现说明](../implementation/2026-12-01-v3-retire-projects-page-implementation-design.md) · [进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)

## 实施顺序与步骤

### 阶段 1：后端路由收敛与 Run 项目上下文（对应 `T1`）

1. 修改 `cm-agent-server/src/main/java/com/cmagent/server/web/ConsoleController.java`：
   - 从 `workspaceV3Page` 路径正则中移除 `projects`。
   - 新增 `/console/v3/projects` 与 `/console/v3/projects.html` 处理方法，校验可选 `projectId` / `clientProjectId` 为标准 UUID 后 `302 Found` 重定向至 `/console/v3/chat.html`。
2. 修改 `cm-agent-server/src/main/java/com/cmagent/server/web/RunController.java`：
   - 通过 `@Autowired(required = false)` 可选注入本机与配对设备项目绑定仓储及项目仓储，新增 `ProjectRunContext` record 与 `RunDetailResponse.projectContext` 字段（保留原有 2 参、3 参构造器）。
   - 解析 `projectContext` 时强制检查 `project:read` 权限及 `tenantId` + `ownerId` 与当前认证主体一致。
3. 更新 `ConsoleControllerRoutingTest.java` 并新增 `RunControllerProjectContextTest.java`。
4. 预期验证：在 JDK 21 下运行服务端路由与 `RunControllerProjectContextTest` 及既有项目控制器回归。

### 阶段 2：侧栏项目治理、归档折叠与多来源项目登记（对应 `T2`）

1. 改造 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-navigation.js`：
   - 项目行新增 `...` 设置按钮与 `#v3ProjectManageDialog` 弹窗（先拉取最新版本，支持重命名、挂载 `CmAgentV3ProjectModelConfiguration`、勾选确认归档与 `archiveLocks` 网络未知防重锁）。
   - 默认折叠隐藏已归档项目（当前打开的归档项目除外），存在归档项目时展示 `#v3SidebarArchivedToggle`。
   - 升级 `#v3ProjectRegistration` 支持双来源切换与配对设备目录选择，并在配对设备项目分支启用「新建会话」。
   - 新增 `openProjectManage`、`openProjectById` 与 `onProjectUpdated` 回调。
2. 补充 `console/v3/assets/workspace.css` 对应样式并在 `assets/app.js` 接入深链定位、更新联动与设备项目会话创建。
3. 在 `v3-chat-navigation.test.cjs` 增加归档折叠、项目设置重命名/归档防重锁及配对设备项目登记单测。

### 阶段 3：右侧工作台脱敏正文搜索与页内管理收口（对应 `T3`）

1. 改造 `console/v3/assets/project-file-preview.js` 与 `project-file-preview.css`：
   - `reader.search` 增加 `{content}` 参数透传（本机与配对设备均支持，`workspace` 模式不传）。
   - 项目预览面板新增 `#v3ProjectFileSearchContent` 勾选框，渲染 `正文`/`路径` 标签、两行脱敏摘要与 `scanned`/`skipped`/`partial` 统计；`setProject` 命中同项目重命名时仅刷新标题。
2. 改造 `console/v3/assets/chat-workspace.js` 与 `assets/app.js`：
   - 新增 `setManageProjectHandler`、`getProjectOperationsContainer`、`setRunsLinkHref`。
   - 输入栏菜单、工作台首页、工作台搜索与文件工具栏改用页内「项目设置与管理」触发器，移除 `/console/v3/projects.html` 外部跳转。
3. 更新 `v3-chat-workspace.test.cjs` 与 `v3-project-file-preview.test.cjs`。

### 阶段 4：受控项目操作与 `UNKNOWN` 人工对账组件（对应 `T4`）

1. 新增 `console/v3/assets/project-operations.js`，支持本机项目操作/命令输出刷新/单次停止/`UNKNOWN` 人工对账（归档只读）以及配对设备项目命令状态核对/停止/对账，并补充 `workspace.css` 卡片与状态徽章样式。
2. 在 `chat-workspace.js` 的「运行记录」Tab 预留 `#v3WorkbenchProjectOperations` 挂载点；在 `app.js` 中分别于项目会话切换时同步挂载工作台面板、于 `runs.html` 详情渲染命中 `detail.projectContext` 时挂载运行详情面板，并在跨页/退出时统一释放。
3. 新增 `cm-agent-console/src/test/js/v3-project-operations.test.cjs`。

### 阶段 5：工具治理页固定项目工具目录与下线 `v3/projects.html`（对应 `T5`、`T6`）

1. 在 `console/v3/tools.html` 新增 `#projectToolCatalogSection`、`#installProjectToolsBtn` 与 `#projectToolCatalogStatus`；在 `app.js` 增加 `loadProjectToolCatalog` 与 `installProjectToolCatalog`。
2. 删除 `console/v3/projects.html`，移除剩余 9 个非登录 V3 页面中的「项目管理」导航项，将 `chat.html` 中 `#v3UnifiedProjectFiles` 改为 `<button>`，为全部 10 个 V3 页面新增 `<script src="/console/v3/assets/project-operations.js?v=3.1.0" defer></script>` 并同步升级修改资产的缓存版本号。
3. 在 `app.js` 的 `multiPagePaths` 中移除 V3 `projectsPage`，并在 `loadMultiPage` / `handleMultiPageLink` 对旧 `/console/v3/projects.html` 链接做客户端兼容收敛。
4. 更新 `ConsoleResourceTest.java`、`console-navigation.test.cjs` 与 `v3-frontend-optimization.test.cjs`。

### 阶段 6：文档同步与验证（对应 `T7`）

1. 更新 `docs/design/console-v3/DESIGN.md` 与 `docs/superpowers/README.md`，落地本工作包六份中文文档。
2. 依次执行：
   - `node --test cm-agent-console/src/test/js/*.test.cjs`
   - JDK 21 下 `mvn -q -pl cm-agent-console clean test`
   - JDK 21 下服务端路由、项目上下文及相关控制器回归测试
3. 将实际命令、执行环境、测试结果及未执行的容器集成边界回写至[进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)。
