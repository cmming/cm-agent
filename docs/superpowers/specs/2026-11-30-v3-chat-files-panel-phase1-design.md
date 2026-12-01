# V3 聊天页「文件与资料」第一期改造设计

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md) · [实施计划](../plans/2026-11-30-v3-chat-files-panel-phase1.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase1-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase1-implementation-design.md) · [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)

## 1. 背景与现状事实

在当前 V3 统一会话页（`cm-agent-console/src/main/resources/META-INF/resources/console/v3/chat.html`）中，普通会话与项目会话共用输入栏左侧的 `+` 按钮（`#v3ComposerFiles`，提示“打开文件与参考资料”）及右侧工作台的“文件”标签页（`#v3WorkbenchFiles`），但底层承载的是两套完全不同的能力与交互：

1. **模式来源割裂**：`chat-workspace.js` 同时依赖旧式 `isProject()`（检查已隐藏的 `#projectChatWorkspace`）、`#v3UnifiedProjectContext` 可见性以及 `app.js` 直接切换 `#v3OrdinaryWorkspaceContext.hidden`；在统一 V3 聊天页中 `groups.legacyFiles` 成为死分支，而 `groups.referenceFiles` 在项目会话中外层容器未同步隐藏。
2. **入口语义不清**：输入栏 `+` 按钮形似“添加附件”，点击后直接打开右侧工作台标签页，没有区分布局语境，也无法在首条消息前一步直达“服务器登记目录 / 我的电脑导入”，或在项目会话中一步直达“搜索项目文件”。
3. **普通会话参考资料面板体验缺口**：
   - `compatibility.css` 对 `.chat-workspace-bar > div` 设置了水平布局用的 `flex: 1 1 220px`，在 V3 右栏改为 `flex-direction: column` 后导致文字与按钮之间出现约 220px 异常垂直留白。
   - 后端 `WorkspaceSelectionController` 返回的 `Catalog`（`enabled`、`maxFiles`、`maxTotalBytes`）和 `View`（`selection.mode`、`displayName`、`directory`、`editable`、`available`）未被结构化展示；首条消息后锁定状态下仍保留置灰的“选择目录”按钮。
   - `app.js` 的 `loadChatMessages` 在 `state.chatLoading = false` 之后未同步刷新 `#chatWorkspaceNew` 的禁用状态，导致已锁定普通会话加载完成后“新会话换目录”仍误保持 `disabled`，需手动点击“重新读取”才恢复可用。
4. **项目会话入口割裂**：工作台“新标签页”中的“当前项目文件”以及工作台搜索结果均跳往 `/console/v3/projects.html?...#projectSearchForm`，脱离当前聊天上下文；而工作台内已具备项目文件列表与脱敏预览面板（`project-file-preview.js`）。
5. **项目会话额外参考资料的后端现状**：`RunExecutionService.java` 当前写死 `boolean workspaceAttempted = projectContext == null && localAuthorization == null && workspaceContexts != null;`，项目会话尚不支持挂载项目外参考资料。

## 2. 已确认决定

| 编号 | 事项 | 用户决定 | 对本期的约束与影响 |
|---|---|---|---|
| `D1` | 项目会话是否需要额外参考资料 | 需要规划项目会话的额外参考文件能力 | 第一期不伪造尚未落地的后端能力，但在 `#v3WorkbenchFiles` 建立统一的双槽位（`project` / `reference`）骨架，在项目文件工具栏/底栏与输入栏菜单中以克制、诚实的提示说明当前项目会话直接使用项目目录、项目外附加资料将在后续阶段支持，并为后续前后端联动预留架构位置。 |
| `D2` | 普通会话资料是否允许中途更换 | 不允许中途更换 | 严格维持“首条消息后固定不可改”的既有安全与持久化契约；第一期仅优化只读状态表达（明确锁定徽标、隐藏锁定态置灰的“选择目录”、修复“新会话换目录”误禁用问题，并强化规则提示）。 |
| `D3` | 本次实施范围 | 先做第一期（纯前端） | 本次仅改动 `cm-agent-console` 下的 V3 前端页面/脚本/样式及对应前端与资源测试，不修改后端 Java 业务代码、数据库迁移或 V1/V2 控制台；二期（普通会话参考文件只读列表与预览接口）与三期（项目会话文件 `@` 引用及项目会话额外参考文件后端支持）另立后继工作包推进。 |

## 3. 目标与非目标

### 目标（第一期）
1. **统一会话模式单一事实来源**：`app.js` 在 `updateUnifiedProjectContext()` 中同步写入 `document.body.dataset.chatScope`（`ordinary` / `project-local` / `project-client`），并在离开聊天页时由 `chat-workspace.js` 的 `dispose()` 清理；`chat-workspace.js` 以此驱动右侧工作台与输入栏菜单的显隐与状态。
2. **统一右侧工作台“文件与资料”双槽位结构**：
   - 标签页名称统一为“文件与资料”，内部明确划分 `data-files-slot="project"`（项目文件）与 `data-files-slot="reference"`（本会话参考资料）；统一 V3 模式下不再展示旧式 `legacyFiles` 死分支，项目会话隐藏普通参考资料容器。
   - 普通会话卡片结构化展示真实服务端字段：当前选择名称、状态徽标（`首条消息前可配置` / `已固定 · 不可更换` / `资料不可用` / `读取失败`）、资料来源、绑定状态及读取预算（来自 `catalog.maxFiles` 与 `catalog.maxTotalBytes`）；消除 220px 垂直留白；锁定态隐藏无效的“选择目录”按钮并确保“新会话换目录”在消息加载结束后立即可用。
   - 项目文件预览面板在工具栏增加来源标签（`本机项目` / `配对设备`），在底部增加克制的单行说明条记录 `D1` 当前边界，并暴露 `focusSearch(query)` 供工作台搜索和输入栏菜单直接触发项目内检索（避免在配对设备上产生多余的根目录拉取请求）。
3. **输入栏文件入口升级为上下文弹出菜单**：
   - 将 `#v3ComposerFiles` 图标调整为文件夹线框图标，补充 `aria-haspopup="menu"`、`aria-expanded`、`aria-controls="v3ComposerFilesMenu"`，避免“添加附件”的误导语义。
   - 普通会话可编辑态提供“选择服务器登记目录”“从我的电脑导入快照”“在工作台查看资料状态”；普通会话锁定态提供“在工作台查看资料状态”“新会话换目录”并注明不可中途更换；项目会话提供“浏览项目文件”“搜索项目文件”“打开项目管理页”及当前作用域说明。支持 `Escape`（且不误关右侧工作台）、方向键、`Home`/`End` 与点击外部关闭。
4. **工作台搜索与常用资源收口至聊天页内**：
   - 工作台新标签页“常用资源”的“当前项目文件”改为页内按钮，点击直接切到右侧“文件与资料”标签页而不离开聊天页。
   - 工作台搜索框在项目会话中输入关键词时，首选项为“在当前项目文件中搜索”（回车或点击直接在工作台“文件与资料”面板中执行项目文件检索）；保留“前往项目管理页搜索”作为次级外链（支持完整项目管理与正文搜索），并在切出项目时一并移除。
5. **保持 V1/V2 零回归与资产缓存版本一致**：
   - 保留 V2/V3 共享的全部业务控件 ID，不修改 V1/V2 页面与脚本行为；同步更新全部 11 个 V3 HTML 页面的变更静态资源查询版本号与对应测试断言。

### 非目标
- 不新增或修改任何后端 Controller、Service、Repository、权限码、审计事件或 Flyway 迁移。
- 不开放普通会话首条消息后的资料修改能力（遵循 `D2`）。
- 不在第一期伪造普通会话参考资料正文预览或项目会话额外参考资料上传交互（分别归属二期/三期）。
- 不修改现有 `application*.yml` 本地脏文件，不执行 Git 提交、推送或远程部署。

## 4. 关键调用链与兼容边界

```text
app.js#updateUnifiedProjectContext()
  ├─ 写入 document.body.dataset.chatScope = "ordinary" | "project-local" | "project-client"
  ├─ 切换 #v3UnifiedProjectContext / #v3OrdinaryWorkspaceContext
  └─ 调用 CmAgentV3Chat.setFilesProject(project, access)
        ├─ project-file-preview.js#setProject(project, access)
        └─ chat-workspace.js#sync()
              ├─ 按 chatScope() 切换 data-files-slot="project" / "reference"
              ├─ 隐藏统一模式下的 legacyFiles
              ├─ 更新新标签页“当前项目文件”按钮与搜索结果
              └─ 同步输入栏 #v3ComposerFilesMenu 内容与可用性

app.js#renderWorkspaceChoice() / updateChatSendAvailability()
  ├─ 保留 V2 原有摘要、状态与按钮禁用逻辑
  ├─ 填充 V3 结构化只读元数据（来源、绑定状态、读取预算）及 dataset.workspaceState
  └─ 在 updateChatSendAvailability() 同步 #chatWorkspaceNew.disabled，修复加载结束后按钮卡死禁用
```

- **安全与隐私边界**：前端不新增本地存储，不伪造未授权接口调用，不展示主机绝对路径或敏感凭据；所有目录、预算、可编辑性与文件预览结果仍完全由服务端权威返回。
- **兼容性边界**：`chat-workspace.js` 在未设置 `body.dataset.chatScope` 的旧式单测夹具中保留回退判断，确保既有生命周期与节点借出/归还契约全部通过。

## 5. 后续阶段路线（规划留痕，不在本期实施）

- **第二期（普通会话参考资料可视化）**：后端在 `WorkspaceSelectionController` 下新增只读列表与文本片段预览接口，遵循租户隔离、`agent:read` 权限、既有预算与脱敏规则；前端扩展 `project-file-preview.js` 的 `createReader` 支持 `source: "workspace"` 复用双栏预览。
- **第三期（项目会话 `@` 文件引用 + 项目会话额外参考文件）**：
  - 项目文件预览区提供“引用到对话”按钮，仅向输入框注入安全相对路径引用，正文仍由 Agent 经既有 `project_read_file` 工具授权链路读取。
  - 后端设计项目会话附加参考资料绑定与冻结机制（遵循 `D1`），在 `RunExecutionService` 中解耦项目目录工具与只读参考快照的互斥约束，明确审批、租户、配额与审计边界后，前端直接在已预留的 `#v3WorkbenchFiles` 双槽位中同时渲染“项目文件”与“额外参考资料”。

## 6. 验收标准

1. 普通会话与项目会话切换时，`document.body.dataset.chatScope` 与右侧“文件与资料”标签页内容完全一致，不再出现空容器或 220px 垂直留白。
2. 普通会话卡片展示来源、绑定状态与真实预算；首条消息前可从卡片或输入栏菜单直达服务器目录选择或本机快照导入；首条消息后锁定且不可中途更换，隐藏置灰“选择目录”按钮，“新会话换目录”在消息加载完成后立即可用。
3. 项目会话在输入栏菜单可一步直达“浏览项目文件”“搜索项目文件”“打开项目管理页”，并诚实提示项目外参考资料将在后续版本开放；工作台“当前项目文件”与搜索均在聊天页内直接打开项目文件面板，不强制跳离会话。
4. 全量前端单元测试（`node --test cm-agent-console/src/test/js/*.test.cjs`）及 `cm-agent-console` Maven 测试（JDK 21 下 `mvn -pl cm-agent-console test`）全部通过。

当前任务实时状态与验证证据统一见 [进度账本](../progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)。
