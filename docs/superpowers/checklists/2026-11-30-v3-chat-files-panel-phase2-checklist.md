# V3 普通会话参考资料只读列表与预览（第二期）待办清单

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（承接第一期未提交改动）
- 需求来源：用户指令“启动第二期任务”（承接 [第一期设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) 规划的第二期目标及已确认决定 `D2`）
- 关联产物：[设计](../specs/2026-11-30-v3-chat-files-panel-phase2-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase2.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase2-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase2-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)

## 当前事实与假设

- **已核实事实**：
  - `WorkspaceSelectionController` 当前仅提供 `/workspaces`、`/conversations/{id}/workspace`（GET/PUT）和 `/conversations/{id}/runs/{runId}/workspace`，缺少文件列表、搜索与文本片段预览接口。
  - `WorkspaceContextFiles` 已实现受保护根、POSIX 私有根 / Windows ACL、防符号链接/硬链接、字节与耗时预算及 UTF-8 校验；`SensitiveDataRedactor` 已作为 Spring `@Component` 提供令牌/密钥/URL 脱敏；`ApiExceptionHandler` 已统一映射 `WorkspaceContextException`。
  - 前端 `project-file-preview.js` 已实现目录浏览、有界搜索与字节分片续读，仅需扩展 `source: "workspace"` 与 `variant: "workspace"` 即可被普通会话复用。
- **假设与限制**：
  - 本期不新增数据库表或 Flyway 迁移，不改动 V1/V2 页面，不执行 Git 提交、推送或远端部署。
  - 仓库工作树中既有未提交的 `cm-agent-server/src/main/resources/application*.yml` 修改继续保持不动。

## 任务清单

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T1` | 实现后端 `WorkspacePreviewService` 只读列表、搜索与脱敏分片预览服务 | `cm-agent-server/.../runtime/WorkspacePreviewService.java`、`WorkspaceSelectionService.java`（如需要包内可见方法） | 无 | 覆盖 `DEFAULT`/`SELECTED`/`IMPORTED`/`NONE` 四种模式及会话/草稿两类来源；虚拟目录不扫盘；文本复用 `WorkspaceContextFiles` 与 `WorkspaceImportStorage`+`READ` 租约；经 `SensitiveDataRedactor` 脱敏并按 UTF-8 码点边界分页；所有失败含 `errorId`、结构化脱敏日志与严格审计；全部新增类/record/方法/安全边界含中文 JavaDoc/注释 | `WorkspacePreviewServiceTest` |
| `T2` | 在 `WorkspaceSelectionController` 暴露会话与草稿两组只读预览接口 | `cm-agent-server/.../web/WorkspaceSelectionController.java` | `T1` | 新增 `GET /conversations/{id}/workspace/{files,search,text}` 与 `GET /workspaces/{files,search,text}`；强制认证主体、权限校验（拒绝审计）与 `Cache-Control: no-store` | `WorkspacePreviewControllerTest` |
| `T3` | 扩展 `project-file-preview.js/.css` 支持 `workspace` 数据源与嵌套预览样式 | `console/v3/assets/project-file-preview.js`、`project-file-preview.css` | `T2` | `createReader` 支持 `source: "workspace"` 及 `baseParams`；`createPanel` 支持 `variant: "workspace"`（标题/空态/隐藏项目 `D1` 底栏）；补充 HTTP `410`/`413` 提示；`project-file-preview.css` 仅对项目槽位去内边距，普通槽位展示带 1px 边框的紧凑预览面板 | `v3-project-file-preview.test.cjs` |
| `T4` | 接入 `chat-workspace.js`、`app.js` 并同步 11 个 V3 HTML 缓存版本与 V3 设计文档 | `console/v3/assets/chat-workspace.js`、`chat-workspace.css`、`assets/app.js`、`console/v3/*.html`（11 页）、`docs/design/console-v3/DESIGN.md` | `T3` | `chat-workspace.js` 在 `reference` 槽位创建 `workspacePreview` 并暴露 `setWorkspaceFiles(target, access)`，支持工作台搜索“在当前参考资料中搜索”及锁定态菜单引导；`app.js` 在 `renderWorkspaceChoice`/`chooseChatScope` 精确同步并支持重读刷新；11 页缓存版本同步 | `v3-chat-workspace.test.cjs`、`v3-frontend-optimization.test.cjs`、`ConsoleResourceTest` |
| `T5` | 补充后端单测/MockMvc 集成测试与前端测试并执行全量验证 | `WorkspacePreviewServiceTest.java`、`WorkspacePreviewControllerTest.java`、`ConsoleResourceTest.java`、`src/test/js/v3-*.test.cjs` | `T1`, `T2`, `T3`, `T4` | 后端覆盖权限拒绝、跨租户隔离、路径穿越、脱敏、分页、`IMPORTED` owner 隔离与日志 `errorId` 一致；前端覆盖 `workspace` reader/panel、`setWorkspaceFiles` 与缓存版本；JDK 21 Maven 测试、全量 Node 测试与本地预览实屏核查通过 | 命令与结果记入账本 |
| `T6` | 维护第二期六件套工作包与索引 | `docs/superpowers/*/*2026-11-30-v3-chat-files-panel-phase2*`、`docs/superpowers/README.md` | `T5` | 六份文档职责清晰、链接有效、实现说明记录实际改动与差异、账本为唯一状态与证据入口 | 人工核对与状态检查 |

## 门禁

- 严禁修改无关脏文件（`application*.yml`）。
- 严格遵守 `AGENTS.md` Java 注释与 JavaDoc 规范（record 组件逐项 `@param`、安全边界、生命周期与异常转换注释）。
- 严格遵守“错误诊断、日志与前端提示规范”，补齐响应 `errorId` 与后台日志一致、敏感信息不外泄断言。
- Java 编译与测试在 JDK 21 下执行。

当前实时状态与验证证据见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)。
