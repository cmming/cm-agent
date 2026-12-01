# V3 普通会话参考资料只读列表与预览（第二期）设计

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（承接未提交的第一期本地改动，前序工作包见 [第一期设计](2026-11-30-v3-chat-files-panel-phase1-design.md)）
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase2.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase2-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase2-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)

## 1. 背景与问题

第一期完成了 V3 聊天页「文件与资料」的双槽位结构、普通会话状态卡片和输入栏菜单，但普通会话的参考资料本身仍是黑盒：用户只能看到所选目录名称、来源与预算，无法确认当前绑定的参考集具体包含哪些文件，也无法在页面内只读核对文件内容；在已确认 `D2`（普通会话参考资料首条消息后锁定、不允许中途更换）的前提下，首条消息前的草稿态和首条消息后的锁定态都需要直观的只读文件浏览与脱敏正文预览能力。

## 2. 目标、范围与非目标

### 目标
1. **后端新增只读参考资料列表、文件名检索与脱敏文本片段预览接口**：
   - 支持**已建普通会话**（`/api/agents/{agentId}/conversations/{conversationId}/workspace/{files,search,text}`）：严格依据服务端持久化绑定（覆盖 `DEFAULT`、`SELECTED`、`IMPORTED`、`NONE` 四种模式），不信任客户端传入的目录或模式。
   - 支持**未建会话草稿态**（`/api/agents/{agentId}/workspaces/{files,search,text}`）：允许用户在发送首条消息锁定之前，先预览所选 `DEFAULT` 或 `SELECTED` 登记目录的声明文件与脱敏正文（`IMPORTED` 绑定即自动建会话，草稿接口显式拒绝 `IMPORTED`）。
   - 返回结构与既有 `LocalProjectService.Tree` / `Search` / `Text` 保持一致，全部响应附加 `Cache-Control: no-store`。
2. **复用全部现有安全、预算、脱敏、审计与诊断边界**：
   - `tenantId` 与 `principalId` 仅来自已认证 `PrincipalRef`，绝不信任请求参数。
   - `files` 与 `search` 仅基于管理员声明清单或持久化导入清单做内存虚拟目录分组与子串匹配，绝不扫描磁盘未声明文件。
   - `text` 仅允许精确命中声明清单内的文件；服务器登记目录通过既有 `WorkspaceContextFiles.read(...)` 读取（保留受保护根、ACL/POSIX 私有根、符号链接/硬链接校验、字节与耗时预算）；`IMPORTED` 通过 `WorkspaceImportRepository` 申请短期 `READ` 租约并经 `WorkspaceImportStorage.readVerified(...)` 解密核验，读后擦除字节数组并复核撤销/租约窗口。
   - 所有返回正文先经 `SensitiveDataRedactor` 脱敏（屏蔽 JWT/Bearer、密钥赋值、JDBC URL 与 HTTP(S) URL），再按 UTF-8 码点边界分页切片，避免泄露凭据或切断多字节字符。
   - 所有受控拒绝与内部异常统一关联 `errorId` 与稳定 `ApiErrorCode`，记录结构化日志与元数据审计，不泄露绝对路径、密文、堆栈或正文。
3. **前端复用 `project-file-preview.js` 实现普通会话双栏预览**：
   - 扩展 `createReader` 支持 `source: "workspace"`（兼容会话路径与草稿查询参数），扩展 `createPanel` 支持 `variant: "workspace"`（工具栏标题“参考文件”、来源标签、空态提示、隐藏项目专属 `D1` 提示，并补齐 HTTP `410`/`413` 错误文案）。
   - 在 `#v3WorkbenchFiles` 的 `data-files-slot="reference"` 槽位（`.v3-reference-card` 下方）挂载普通会话只读预览面板；选择目录切换、导入快照绑定或点击“重新读取”时自动刷新预览；切往项目会话或离页时中止在途请求并清空预览。
   - 保持 `project-file-preview.css` 仅在项目文件槽位激活时移除 `#v3ContextBody` 内边距，普通会话卡片与预览面板共享统一留白与 1px 细边框风格。
   - 工作台新标签页搜索在普通会话具备可预览参考资料时提供「在当前参考资料中搜索」，输入栏菜单锁定态文案更新为「浏览参考文件与资料状态」。

### 非目标
- 不放开普通会话首条消息后的资料修改（严格维持 `D2`）。
- 不新增或修改数据库表结构与 Flyway 迁移。
- 不在本期实施项目会话 `@` 文件引用或项目会话额外参考资料后端支持（仍归属第三期）。
- 不修改 V1/V2 页面功能，不提交/推送/部署远端环境。

## 3. 接口与调用链设计

### 3.1 REST 接口（`WorkspaceSelectionController`，基础路径 `/api/agents/{agentId}`）

| 路径 | 权限与归属门禁 | 允许来源 | 响应体 |
|---|---|---|---|
| `GET /conversations/{conversationId}/workspace/files` | `agent:read` + `conversations.get(principal, agentId, conversationId)` + 非项目会话检查 + `IMPORTED` 必须为原 owner | 服务端持久化 `WorkspaceBinding`（无绑定视为 `DEFAULT`） | `WorkspacePreviewService.Tree` (`items`, `nextCursor`) |
| `GET /conversations/{conversationId}/workspace/search` | 同上 | 同上 | `WorkspacePreviewService.Search` (`matches`, `partial`, `scanned`, `skipped`) |
| `GET /conversations/{conversationId}/workspace/text` | 同上 | 同上 | `WorkspacePreviewService.Text` (`path`, `sha256`, `totalBytes`, `offset`, `nextOffset`, `hasMore`, `redacted`, `content`) |
| `GET /workspaces/files` | `agent:read` + `agent:run` + Agent 属于当前租户 | 查询参数 `mode`（`DEFAULT`/`SELECTED`/`NONE`）+ 可选 `workspaceId` | `WorkspacePreviewService.Tree` |
| `GET /workspaces/search` | 同上 | 同上 | `WorkspacePreviewService.Search` |
| `GET /workspaces/text` | 同上 | 同上 | `WorkspacePreviewService.Text` |

### 3.2 错误码与状态映射（复用既有 `ApiErrorCode` 与 `ApiExceptionHandler`）

| 场景 | `ApiErrorCode` | HTTP 状态 |
|---|---|---|
| 非法目录/文件路径、非法 `offset`/`maxBytes`、空 `query`、草稿传 `IMPORTED` | `WORKSPACE_SELECTION_INVALID` | `400` |
| 缺少 `agent:read`/`agent:run` 权限，或非 owner 读取他人 `IMPORTED` 快照 | `FORBIDDEN` | `403` |
| Agent 不存在、登记目录不在可见范围、请求文件不在声明集合中或子目录不存在 | `WORKSPACE_NOT_FOUND` | `404` |
| 原登记目录已停用/摘要已变化、项目会话误调普通预览接口、协议 3 元数据缺失 | `WORKSPACE_UNAVAILABLE` / `WORKSPACE_CONTEXT_SNAPSHOT_UNAVAILABLE` | `409` |
| 导入快照已撤销/过期、功能开关已关闭或默认映射摘要已变化 | `WORKSPACE_CONTEXT_REVOKED` | `410` |
| 单文件或总字节超出预算 | `WORKSPACE_CONTEXT_LIMIT_EXCEEDED` | `413` |
| 磁盘不可读、ACL/UTF-8 校验失败、私有存储或读取租约不可用、审计不可用 | `WORKSPACE_CONTEXT_INVALID` / `WORKSPACE_CONTEXT_UNAVAILABLE` / `AUDIT_UNAVAILABLE` | `503` |

### 3.3 前端数据流

```text
app.js#renderWorkspaceChoice()
  └─ unifiedChat() && !state.chatProject
       ├─ 构造 target（含 id 签名、source:"workspace"、endpoint、baseParams、modeLabel、displayName）
       │   - NONE / loading / error / !available / (DEFAULT && !catalog.enabled) -> target = null
       │   - conversationId 非空 -> /api/agents/{agentId}/conversations/{conversationId}/workspace
       │   - conversationId 为空 -> /api/agents/{agentId}/workspaces + baseParams(mode, workspaceId)
       └─ CmAgentV3Chat.setWorkspaceFiles(target, {request: api.request, headers: {}, valid})
             ├─ chat-workspace.js 将 target 交给第二份 panel 实例 workspacePreview
             ├─ sync() 按 view === "files" && scope === "ordinary" && !contextPanel.hidden 驱动 setVisible
             └─ 工作台首页搜索与输入栏菜单联动 workspacePreview.focusSearch(query)
```

## 4. 关键约束与安全假设

- **禁止前端越权与路径穿越**：后端只接受 `WorkspaceContextResource.safePath(path)` 与 `WorkspaceContextProperties.safeRelative(directory)` 校验通过的相对路径，且文件必须精确属于当前解析出的声明集合。
- **零缓存与内容隔离**：预览接口响应一律设置 `Cache-Control: no-store`；`Text#toString()` 与 `Match#toString()` 不输出正文；后台日志与审计只记录 `errorId`、操作、错误码、可信租户/主体、资源 ID、模式和字节统计，严禁记录正文、密钥、绝对路径或异常原始路径消息。
- **MySQL/PostgreSQL 兼容**：本期不改动数据库表结构，复用既有 `WorkspaceSelectionRepository` 与 `WorkspaceImportRepository`；在无容器本机环境执行单元测试与 MockMvc（memory store），容器级 JDBC 回归如涉及提交后在 `ssh rocky` 另行复核。

## 5. 验收标准

1. `WorkspacePreviewService` 单元测试覆盖 `DEFAULT`/`SELECTED`/`IMPORTED`/`NONE` 四种模式、虚拟子目录浏览、文件名搜索、UTF-8 码点分页续读、敏感内容脱敏、路径穿越与未声明文件拒绝、非 owner 读取 `IMPORTED` 拒绝、撤销/过期/变更检测及错误日志 `errorId` 关联且不泄露敏感信息。
2. `WorkspacePreviewControllerTest`（`@SpringBootTest` + `@AutoConfigureMockMvc` + `@ActiveProfiles("test")`）覆盖认证、RBAC 权限拒绝审计、跨租户隔离、会话与草稿两套端点、`Cache-Control: no-store`、错误码与日志同号校验。
3. 前端单元测试覆盖 `project-file-preview.js` 的 `source: "workspace"` 读取与 `variant: "workspace"` 面板、`chat-workspace.js` 的 `setWorkspaceFiles` 生命周期与工作台参考资料搜索、`app.js` 切换目录/会话时自动同步预览目标。
4. 全量前端测试（`node --test`）、`cm-agent-console` Maven 测试及 `cm-agent-server` 新增与既有工作区测试在 JDK 21 下全部通过，并在本地预览服务完成实屏核查。

当前任务实时状态与验证证据统一见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)。
