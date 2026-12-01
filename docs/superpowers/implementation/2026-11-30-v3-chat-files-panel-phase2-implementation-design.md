# V3 普通会话参考资料只读列表与预览（第二期）实现说明

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（承接未提交的第一期本地改动）
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase2-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase2.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase2-prompt.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)

## 1. 实际代码与文档改动

### 1.1 后端只读参考资料预览服务（`T1`）
- 新增 `cm-agent-server/src/main/java/com/cmagent/server/runtime/WorkspacePreviewService.java`：
  - 定义 `Item`、`Tree`、`Match`、`Search`、`Text` 五个只读返回 `record`（与 `LocalProjectService` 响应契约一致，`Match#toString()` 与 `Text#toString()` 显式屏蔽正文与路径，所有字段补齐中文 `@param` JavaDoc）。
  - **已建普通会话解析**：拒绝 `LOCAL_PROJECT`/`CLIENT_PROJECT` 来源及项目协议；校验协议 3 与 `IMPORTED` 元数据一致性；分别处理 `NONE`、`DEFAULT`、`SELECTED`、`IMPORTED` 四种绑定模式，其中 `SELECTED` 严格校验 `mappingDigest` 未变更，`IMPORTED` 强制原创建者/原导入主体一致、未撤销/未过期、清单摘要一致与预算上限。
  - **未建会话草稿态解析**：核验当前认证租户内的 Agent 归属，仅接受 `DEFAULT`/`SELECTED`/`NONE`，对非法模式、畸形 UUID 或草稿传 `IMPORTED` 返回结构化 `400 WORKSPACE_SELECTION_INVALID`。
  - **列表、搜索与脱敏分片读取**：`list*` 与 `search*` 仅对有限声明集合做内存虚拟目录分组与不区分大小写路径匹配，不扫描磁盘；`read*` 对服务器目录构造单文件受控映射复用 `WorkspaceContextFiles.read(...)`，对导入快照申请 `WorkspaceImportLease.Kind.READ` 短期租约并经 `WorkspaceImportStorage.readVerified(...)` 解密校验（读后复核未撤销并续约，在 `finally` 清零字节数组并释放租约）；正文先经 `SensitiveDataRedactor.redact(...)` 脱敏，再按 UTF-8 码点边界分页切片，并在返回前记录仅含元数据的成功审计。
  - **错误诊断与审计**：所有拒绝和基础设施故障均生成稳定 `errorId`，写入不含路径/正文/密钥的结构化日志，调用 `claimDiagnostic()` 防止 `ApiExceptionHandler` 重复打栈，安全拒绝与审计异常均按 fail-closed 原则处理。

### 1.2 后端控制器只读端点（`T2`）
- 修改 `cm-agent-server/src/main/java/com/cmagent/server/web/WorkspaceSelectionController.java`：
  - 构造器注入 `WorkspacePreviewService`。
  - 新增会话只读预览端点：`GET /api/agents/{agentId}/conversations/{conversationId}/workspace/files`、`/search`、`/text`（`agent:read` + `conversations.get(...)` 归属核验 + `Cache-Control: no-store`）。
  - 新增草稿只读预览端点：`GET /api/agents/{agentId}/workspaces/files`、`/search`、`/text`（`agent:read` + `agent:run` + `Cache-Control: no-store`）。

### 1.3 前端复用双栏预览组件与工作台接入（`T3`–`T4`）
- 修改 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/project-file-preview.js` 与 `project-file-preview.css`：
  - `failureText` 补齐 HTTP `410`（已撤销/过期）与 `413`（超读取预算）中文脱敏提示。
  - `createReader` 新增 `project.source === "workspace"` 分支，支持 `endpoint` 与草稿 `baseParams`。
  - `createPanel` 新增 `variant = "project" | "workspace"` 参数：参考资料变体使用独立搜索框 ID `#v3WorkspaceFileFilter`（避免与项目面板 `#v3ProjectFileFilter` 同页重名）、标题“参考文件”、动态来源标签（`默认配置` / `登记目录` / `已导入快照`），并省略项目专属 `D1` 底栏；新增 `hasActive()` 暴露激活态。
  - `project-file-preview.css` 将 `#v3ContextBody` 去内边距规则收敛到 `.v3-workbench-project-files`，新增 `.v3-file-browser[hidden] { display: none; }` 与 `.v3-workbench-reference-files .v3-file-browser[data-file-variant="workspace"]` 细边框卡片样式。
- 修改 `cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/chat-workspace.js`：
  - 在 `groups.referenceFiles` 中创建第二份面板实例 `workspacePreview`（`variant: "workspace"`），新增 `setWorkspaceFiles(target, access)`，在 `sync()` 与 `dispose()` 同步生命周期。
  - 工作台新标签页搜索在普通会话具备可预览参考资料时提供「在当前参考资料中搜索」；输入栏菜单在可预览时展示「浏览参考文件与资料状态」与「搜索参考文件」。
- 修改 `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js`：
  - 新增 `syncWorkspaceFilesPreview(choice)` 并在 `renderWorkspaceChoice()` 中自动同步已建会话与草稿态的参考资料预览目标（`NONE`/加载中/不可用/项目会话均传 `null` 及时卸载）；点击 `#chatWorkspaceReload` 时递增刷新序号 `state.workspacePreviewReloadToken` 触发参考文件面板重新加载。
- 同步全部 11 个 V3 HTML 页面的变更静态资源版本号（`project-file-preview.css?v=3.7.0`、`project-file-preview.js?v=3.8.0`、`chat-workspace.js?v=3.9.0`、`app.js?v=2.0.56`）及 `docs/design/console-v3/DESIGN.md`。

### 1.4 测试补充（`T5`）
- 新增后端单元测试 `cm-agent-server/src/test/java/com/cmagent/server/runtime/WorkspacePreviewServiceTest.java`。
- 新增后端 MockMvc 集成测试 `cm-agent-server/src/test/java/com/cmagent/server/web/WorkspacePreviewControllerTest.java`。
- 更新与扩展前端及资源测试：`ConsoleResourceTest.java`、`v3-frontend-optimization.test.cjs`、`v3-project-file-preview.test.cjs`、`v3-chat-workspace.test.cjs`。

## 2. 与原设计的差异说明

- 无实质架构偏差。实现中额外注意到两点细节并直接落地：
  1. 当项目文件面板与参考文件面板同页共存于 `#v3WorkbenchFiles` 时，为参考文件面板分配独立筛选输入框 ID `#v3WorkspaceFileFilter`，避免与 `#v3ProjectFileFilter` 冲突。
  2. 为 `.v3-file-browser[hidden]` 显式声明 `display: none`，避免被 `.v3-file-browser { display: flex; }` 覆盖导致普通会话无参考资料时仍显示空边框。

当前任务状态、实际命令结果、实屏核查与提交状态统一记录在 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)。
