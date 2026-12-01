# V3 下线独立项目管理页（方案 A）进度账本

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e`（保留本地既有的 `v3-chat-files-panel-phase1/2/3` 及本地配置文件未提交改动）
- 提交状态：代码已随分功能提交落盘（后端 `9f8512b`、前端 `429f275`；文档随后续文档提交落盘；均未推送、未部署至远端测试环境 `http://192.168.0.159:8080`）
- 归档状态：当前（方案 A 全部代码实现、前后端非容器自动化测试与六件套文档已完成；Rocky Linux 容器下的 PostgreSQL 16 / MySQL 8.4 Testcontainers 集成验证与远端部署后浏览器联调待提交后按需执行）
- 关联产物：[待办清单](../checklists/2026-12-01-v3-retire-projects-page-checklist.md) · [设计](../specs/2026-12-01-v3-retire-projects-page-design.md) · [计划](../plans/2026-12-01-v3-retire-projects-page.md) · [执行提示词](../prompts/2026-12-01-v3-retire-projects-page-prompt.md) · [实现说明](../implementation/2026-12-01-v3-retire-projects-page-implementation-design.md)

## 用户决定与假设记录

| 编号 | 议题 | 状态 | 决定 / 自主假设与依据 | 影响 |
|---|---|---|---|---|
| `D1` | V3 是否下线独立项目管理页 | 用户确认 | 用户明确确认「使用方案 A」：删除 `/console/v3/projects.html`，6 项独有能力就地归位至 V3 聊天侧栏、右侧工作台、运行记录页与工具治理页，V1/V2 保持不变 | 删除 `console/v3/projects.html` 及所有 V3 导航入口 |
| `D2` | 旧书签 `/console/v3/projects(.html)` 处理 | 自主工程决定（已落地） | 服务端返回 `302 Found` 至 `/console/v3/chat.html` 且仅透传经 `UUID.fromString` 校验的 `projectId` / `clientProjectId`；前端 SPA 路由同步收敛 | 防止开放重定向/响应头注入，同时避免旧书签 404 |
| `D3` | `runs.html` 自动识别项目 Run 的数据来源 | 自主工程决定（已落地） | 在 `RunController.RunDetailResponse` 增加可选 `projectContext` 字段（须同时通过 `project:read` 权限与租户/所有者精确匹配），保留 2 参、3 参旧构造器 | 无需前端探测项目接口，维持最小权限与多租户隔离 |
| `D4` | 未更新 `docs/release-notes.md` | 自主工程决定 | 当前工作树仍处于本地未提交阶段（且叠加前序三期未提交改动），待统一提交与发布前再合并整理发版说明 | 不影响本次开发与本地验证 |

## 任务实时状态

| 编号 | 任务摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T1` | 后端旧入口兼容跳转与 Run 详情项目上下文 | 完成 | `ConsoleController.java`、`RunController.java` 已落地；`ConsoleControllerRoutingTest`（5/5）与 `RunControllerProjectContextTest`（3/3）均通过。 |
| `T2` | 侧栏项目治理弹窗、归档折叠与多来源项目登记 | 完成 | `chat-navigation.js`、`workspace.css`、`app.js` 已落地；`v3-chat-navigation.test.cjs` 新增归档折叠、项目设置重命名/归档防重锁、多来源设备项目登记与发起会话单测全部通过。 |
| `T3` | 右侧工作台正文脱敏搜索与页内管理入口收口 | 完成 | `project-file-preview.js/.css`、`chat-workspace.js`、`app.js` 已落地；`v3-project-file-preview.test.cjs`（含 `content=true`、摘要安全渲染、重命名同步）与 `v3-chat-workspace.test.cjs` 全部通过。 |
| `T4` | 可复用受控项目操作与 `UNKNOWN` 人工对账模块 | 完成 | 新增 `project-operations.js` 并接入工作台「运行记录」Tab 及 `runs.html` 详情；新增 `v3-project-operations.test.cjs` 覆盖本机操作/输出刷新/停止/对账锁、归档只读及配对设备命令对账，全部通过。 |
| `T5` | 工具治理页接入固定 `project_*` 工具目录登记 | 完成 | `tools.html`、`app.js` 已落地；`v3-frontend-optimization.test.cjs` 新增能力静默隐藏、登记刷新与网络未知防重锁测试通过。 |
| `T6` | 下线 `v3/projects.html` 并同步 10 个 V3 页面壳层与缓存版本 | 完成 | 已删除 `console/v3/projects.html` 并同步更新 10 个 V3 HTML（15 份 `defer` 脚本与最新缓存版本）；`ConsoleResourceTest`（19/19）、`console-navigation.test.cjs` 与 `v3-frontend-optimization.test.cjs` 全部通过。 |
| `T7` | 补齐文档、六份工作包产物并执行全套非容器验证 | 完成 | `DESIGN.md`、`docs/superpowers/README.md` 与本工作包六份中文文档已同步落地；Node、Core、Console 与服务端 8 组控制器测试均已通过并记录于下方。 |

## 验证命令与结果（当前运行）

| 验证项 | 命令 / 环境 | 结果 | 适用说明 |
|---|---|---|---|
| 全量控制台前端 Node 单测 | `node --test cm-agent-console/src/test/js/*.test.cjs`（Node `v24.11.1`） | **通过**：315 passed, 0 failed, 0 skipped（687ms） | 覆盖全部 6 项迁移能力、防重锁、脱敏渲染、10 页 V3 静态壳层与 15 份 `defer` 脚本、旧书签 SPA 收敛以及全部一至三期回归。 |
| Core 与 Console 模块全量 Maven 测试 | `$env:JAVA_HOME='F:\java21'; $env:PATH="F:\java21\bin;$env:PATH"; mvn -pl cm-agent-core,cm-agent-console clean test`（JDK `21.0.11`，Maven `3.9.4`） | **通过**：`cm-agent-core` 209/209、`cm-agent-console` 19/19（`BUILD SUCCESS`） | `clean test` 确认 `target/classes` 无残留 `console/v3/projects.html`，且全部 10 个 V3 HTML 壳层、工具目录区与 `project-operations.js` 契约一致。 |
| 服务端路由、Run 项目上下文及项目控制器回归 | `$env:JAVA_HOME='F:\java21'; $env:PATH="F:\java21\bin;$env:PATH"; mvn -pl cm-agent-server -am "-Dtest=ConsoleControllerRoutingTest,RunControllerProjectContextTest,LocalProjectControllerTest,ProjectChatHistoryHttpBoundaryTest,ProjectChatHistoryControllerTest,ProjectChatHistoryListControllerTest,ProjectChatConfigurationControllerTest,ConversationControllerProjectModeTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` | **通过**：37 run, 0 failures, 0 errors, 0 skipped（`BUILD SUCCESS`） | 覆盖 `/console/v3/projects(.html)` 302 白名单 UUID 跳转、非法参数丢弃、`RunController.projectContext` 本机/设备/无权限/跨主体隔离以及既有项目聊天 HTTP 边界回归。 |
| `RunControllerTest` / `ToolControllerTest`（`@SpringBootTest` + `test` profile） | 本机尝试运行 | **环境受阻（未改动用户本地配置）**：用户工作树中既有的本地未提交 `cm-agent-server/src/main/resources/application.yml` 显式启用了 `local-projects` / `workspace-context.imports` 且移除了占位符默认值，导致 `memory` 模式的 `@ActiveProfiles("test")` 上下文初始化在 `localProjectBindings` / `workspaceContextValidator` 失败；按仓库规则未改动该无关脏文件 | 待在干净 `application.yml` 基线（或 CI/Rocky 干净工作区）下复跑全量 `@SpringBootTest`。 |
| PostgreSQL 16 / MySQL 8.4 Testcontainers 集成验证（`cm-agent-persistence`、`ConsoleSmokeTest` 等） | 未执行 | **未运行**：本次方案 A 零数据库 Schema / Flyway 变更；按仓库规范，涉及 Docker/Testcontainers/数据库集成测试须在 `ssh rocky` 虚拟机（`maven:3.9.9-eclipse-temurin-21` 容器）上基于同步后的 Git 提交执行，严禁在本机 Docker Desktop 运行 | 提交并同步代码至 Rocky 后按需执行全量容器回归。 |
| 远端测试服务在线复测 | `http://192.168.0.159:8080/console/v3/chat.html` | **未执行**：当前代码保持本地未提交，未重新打包或重启远端测试环境 | 部署更新至测试机后再进行真实页面端到端交互复核（侧栏设置弹窗、正文搜索、工作台/运行记录操作面板、工具目录登记及旧书签 302 跳转）。 |

## 工作树保护与遗留说明

- 既有本地未提交修改（`application.yml`、`application-local.yml`、`application-mysql.yml` 及 `v3-chat-files-panel-phase1/2/3` 相关文件与工作包）均保持原样、未覆盖或回滚。
- 后续建议：提交前审阅本地全部 diff（区分本工作包与前序三期以及本地 `application*.yml` 调试配置）；提交后在 `ssh rocky` 容器环境补跑 `ConsoleSmokeTest`、`RunControllerTest` 与持久化集成回归，并在测试服务重新部署后完成在线浏览器实测。
