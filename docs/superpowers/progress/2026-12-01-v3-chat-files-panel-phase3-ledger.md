# V3 聊天页「文件与资料」第三期进度账本

- 日期：2026-12-01
- 主题：`v3-chat-files-panel-phase3`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（基于第一期与第二期本地未提交改动继续推进）
- 提交状态：代码已随分功能提交落盘（后端 `c1eee02`、前端 `429f275`；文档随后续文档提交落盘；均未推送、未部署至远端测试环境 `192.168.0.159:8080`）
- 归档状态：当前（第三期全部代码、前后端自动化测试与本地 1440×900 浏览器实屏验收均已完成；Rocky Linux 容器下的 PostgreSQL/MySQL JDBC 集成验证与远端部署后复测待提交后按需执行）
- 关联产物：[待办清单](../checklists/2026-12-01-v3-chat-files-panel-phase3-checklist.md) · [设计](../specs/2026-12-01-v3-chat-files-panel-phase3-design.md) · [计划](../plans/2026-12-01-v3-chat-files-panel-phase3.md) · [执行提示词](../prompts/2026-12-01-v3-chat-files-panel-phase3-prompt.md) · [实现说明](../implementation/2026-12-01-v3-chat-files-panel-phase3-implementation-design.md)

## 继承决定与约束

- 完整落实 [第一期账本](2026-11-30-v3-chat-files-panel-phase1-ledger.md) 与 [第二期账本](2026-11-30-v3-chat-files-panel-phase2-ledger.md) 确立的三项核心决定：
  - `D1`：项目会话支持项目外额外参考资料（仅限显式指定目录或本机导入快照，默认 `NONE`，与项目文件在工作台双槽位并存）。
  - `D2`：普通会话及项目会话额外参考资料在首条消息发送后均锁定，不允许中途更换；换资料需新建会话。
  - `D3`：零数据库迁移落地第三期，不破坏既有普通会话与项目会话的协议见证（`0`/`3`/`4`/`5`）和安全边界。

## 任务实时状态

| 编号 | 任务摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T1` | 后端支柱 A：实现 `ProjectFileReferenceValidator`、`ConversationPromptComposer` 5 参提示注入与 HTTP/SSE/项目入口预检 | 完成 | `ProjectFileReferenceValidator.java`、`ConversationPromptComposer.java`、`ConversationService.java`、`ConversationController.java`、`ProjectChatHistoryController.java` 已落地；`ProjectFileReferenceValidatorTest`（2/2）与 `ConversationReferenceControllerTest`（2/2）验证通过。 |
| `T2` | 后端支柱 B（`D1`）：解耦 `AgentRunRequest` 与项目额外参考全链路（选择、创建、改绑、冻结、审批恢复、清理与只读预览） | 完成 | `AgentRunRequest.java`、`WorkspaceSelectionService.java`、`WorkspaceContextService.java`、`WorkspacePreviewService.java`、`RunExecutionService.java`、`LocalProjectService.java`、`LocalProjectController.java`、`RunPersistenceService.java` 与内存仓储已落地；`ProjectConversationExtraWorkspaceTest`（3/3）、`ConversationReferenceControllerTest`（2/2）及 15 组既有回归套件全绿。 |
| `T3` | 前端支柱 A：项目文件预览「引用到对话」、输入框 `#v3ReferencedFilesBar` 芯片栏与 `referencedPaths` 发送载荷 | 完成 | `project-file-preview.js/.css`、`chat.html`、`chat-workspace.css`、`chat-workspace.js`、`chat-navigation.js`、`app.js` 已落地；Node 测试与 1440×900 实屏验证通过。 |
| `T4` | 前端支柱 B（`D1`）：启用项目会话工作台双槽位、项目外额外参考卡片/预览、两段式弹出菜单与页内搜索 | 完成 | `console-core.js`、`app.js`、`chat-workspace.js/.css`、`project-file-preview.css` 已落地，彻底清除“将在后续版本开放”文案；Node 测试与 1440×900 实屏验证通过。 |
| `T5` | 缓存版本升级、全模块测试验证、本地实屏视觉巡检与第三期六件套工作包归档 | 完成 | 11 个 V3 HTML 版本号与 `DESIGN.md` 已同步；Node 307/307、`cm-agent-core` 209/209、`cm-agent-console` 19/19、`cm-agent-agentscope-adapter` 188 run（0 失败，5 跳过）、`cm-agent-server` 18 组 82/82 全部通过；1440×900 本地视觉验收通过；六件套与 `docs/superpowers/README.md` 已同步。 |

## 验证命令与结果（当前运行）

| 验证项 | 命令 / 环境 | 结果 | 适用说明 |
|---|---|---|---|
| 全量前端 Node 单测 | `node --test cm-agent-console/src/test/js/*.test.cjs`（Node `v24.11.1`） | **通过**：307 passed, 0 failed, 0 skipped（728ms） | 覆盖第三期引用芯片栏、去重/8 条上限、`requestPayload`、双槽位并发显示、两段式弹出菜单、项目默认 `NONE` 契约及一/二期防回归断言。 |
| Core / Console / Adapter 模块全量测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-core,cm-agent-console,cm-agent-agentscope-adapter test`（JDK `21.0.11`，Maven `3.9.4`） | **通过**：`cm-agent-core` 209/209、`cm-agent-console` 19/19、`cm-agent-agentscope-adapter` 188 run / 0 fail / 0 error / 5 skipped（`BUILD SUCCESS`） | 验证 `AgentRunRequest` 解耦未破坏核心领域与适配器契约，且全部 11 个 V3 HTML 缓存版本与 `#v3ReferencedFilesBar` DOM 约束一致。 |
| Server 18 组第三期与核心回归测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-server -am "-Dtest=ProjectFileReferenceValidatorTest,ProjectConversationExtraWorkspaceTest,ConversationReferenceControllerTest,LocalProjectReservedAccessTest,WorkspaceContextServiceTest,WorkspacePreviewServiceTest,WorkspacePreviewControllerTest,WorkspaceSelectionServiceTest,WorkspaceImportAccessClientProjectTest,WorkspaceImportNativeProjectTest,LocalProjectServiceTest,LocalProjectRunServiceTest,LocalProjectControllerTest,ConsoleControllerRoutingTest,RunPersistenceServiceTest,ConversationServiceTest,ConversationControllerProjectModeTest,ProjectChatHistoryControllerTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` | **通过**：82 run, 0 failures, 0 errors, 0 skipped（`BUILD SUCCESS`） | 端到端覆盖：普通/非法路径同步 400 + 响应/日志 `errorId` 一致脱敏；项目会话默认 `NONE`、拒绝 `DEFAULT`、绑定 `SELECTED`/`IMPORTED` 保留协议 `4`、首发锁定、运行期并存 `projectContext` + `workspaceContext` + `<referenced-project-files>`、干净 USER 消息持久化、旧 3 参降级保护及全套既有项目/工作区回归。 |
| 本地预览 1440×900 视觉与交互验收 | 临时 Node 静态预览服务（`http://127.0.0.1:18089/console/v3/chat.html`，验证后已停止），浏览器子代理 `1440×900` 验收并核验宿主截图 `final_step_107.png` | **通过**：0 console errors、0 个 4xx/5xx（50 个请求全绿）；`#v3ComposerFilesMenu` 呈现「项目文件 + 项目外额外参考资料」双分组；`#v3WorkbenchFiles` 同时清晰呈现项目文件浏览器（`pom.xml` 预览与「已引用到对话」按钮，无“将在后续版本开放”文案）和「项目外额外参考资料」卡片（`产品设计规范`、`已固定 · 不可更换`）+ 只读参考文件列表；`#v3ReferencedFilesBar` 位于 `#chatInput` 上方呈现 `@README.md`、`@pom.xml` 芯片且 `#chatInput` 保持空串；无页面元素重叠或横向裁切 | 使用本地合成接口响应；仅用于前端渲染、布局与交互链路验收。 |
| PostgreSQL 16 / MySQL 8.4 Testcontainers 集成验证 | 未执行 | **未运行（零数据库迁移变更且本机无远程容器验证条件）**：第三期未新增/修改 Flyway SQL 或 JDBC 表结构；按仓库规范，若需在 PostgreSQL 16 / MySQL 8.4 上回归 `cm-agent-persistence` 与服务端 `@Testcontainers` 套件，须先提交并同步代码后在 `ssh rocky` 虚拟机使用 `maven:3.9.9-eclipse-temurin-21` 容器执行 | 本机 Windows Docker Desktop 不作为数据库/Testcontainers 验证环境。 |
| 远端测试环境在线复测 | `http://192.168.0.159:8080/console/v3/chat.html` | **未执行**：三期改动均保持本地未提交，未打包部署或重启远端测试服务 | 提交并部署到远端测试机后再做真实本机项目 + 额外参考目录/本机导入端到端联调。 |

## 工作树保护与遗留说明

- 既有本地修改 `cm-agent-server/src/main/resources/application.yml`、`application-local.yml`、`application-mysql.yml` 保持原样未改动。
- 未更新 `docs/release-notes.md`：一、二、三期全部改动当前仍处于本地未提交状态，待统一提交与发布前合并整理发版说明。
- 后续建议：提交前审阅三期全部 diff；提交并同步至 `ssh rocky` 后使用 `maven:3.9.9-eclipse-temurin-21` 容器补跑 PostgreSQL 16 / MySQL 8.4 持久化与服务端 `@Testcontainers` 集成回归；部署测试环境后完成真实项目会话端到端复测。
