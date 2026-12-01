# V3 普通会话参考资料只读列表与预览（第二期）进度账本

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase2`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`（基于第一期本地未提交改动继续推进）
- 提交状态：代码已随分功能提交落盘（后端 `c1eee02`、前端 `429f275`；文档随后续文档提交落盘；均未推送、未部署至远端测试环境 `192.168.0.159:8080`）
- 归档状态：当前（第二期代码、自动化前后端测试及本地预览实屏核查均已完成；远端环境与 Rocky 容器 JDBC 冒烟待提交/部署后按需执行）
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase2-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase2-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase2.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase2-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase2-implementation-design.md)

## 继承决定与约束

- 承接 [第一期账本](2026-11-30-v3-chat-files-panel-phase1-ledger.md) 中的 `D1`（项目会话额外参考文件归属第三期）与 `D2`（普通会话参考资料首条消息后固定，不允许中途更换；本期所有新增接口均为只读 `GET`）。

## 任务实时状态

| 编号 | 任务摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T1` | 实现后端 `WorkspacePreviewService`（四模式解析、虚拟目录、脱敏 UTF-8 分片、导入租约与审计诊断） | 完成 | `WorkspacePreviewService.java` 已落地；`WorkspacePreviewServiceTest`（3/3）验证通过。 |
| `T2` | 扩展 `WorkspaceSelectionController` 暴露会话与草稿 6 个只读预览接口 | 完成 | `WorkspaceSelectionController.java` 已落地；`WorkspacePreviewControllerTest`（2/2）验证通过。 |
| `T3` | 扩展 `project-file-preview.js/.css` 支持 `source: "workspace"`、`variant: "workspace"` 与独立输入 ID | 完成 | `project-file-preview.js/.css` 已落地；`v3-project-file-preview.test.cjs` 覆盖 reader、panel 与 `410`/`413` 提示。 |
| `T4` | 接入 `chat-workspace.js`、`app.js`，同步 11 页缓存版本与 `DESIGN.md` | 完成 | 11 个 V3 HTML 升级至 `project-file-preview.css?v=3.7.0`、`project-file-preview.js?v=3.8.0`、`chat-workspace.js?v=3.9.0`、`app.js?v=2.0.56`；`DESIGN.md` 已同步。 |
| `T5` | 编写并运行前后端自动化测试与本地预览实屏核查 | 完成 | 前端 306/306、控制台 19/19、服务端 27/27 全部通过；本地预览 1440×900 实屏 3 项核查全部通过。 |
| `T6` | 维护第二期六件套工作包并登记索引 | 完成 | 六份文档与 `docs/superpowers/README.md` 已同步。 |

## 验证命令与结果（当前运行）

| 验证项 | 命令 / 环境 | 结果 | 适用说明 |
|---|---|---|---|
| 全量前端 Node 单测 | `node --test cm-agent-console/src/test/js/*.test.cjs`（Node `v24.11.1`） | **通过**：306 passed, 0 failed, 0 skipped（706ms） | 覆盖第二期新增的 `workspace` reader/panel、`setWorkspaceFiles`、草稿/会话目标切换及样式防回归断言。 |
| 控制台模块 Maven 测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-console test`（JDK `21.0.11`，Maven `3.9.4`） | **通过**：`ConsoleResourceTest` 19 run, 0 failures, 0 errors | 验证全部 11 个 V3 HTML 新版本、V2 共享绑定及静态约束。 |
| 服务端工作区预览与控制台路由测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-server -am "-Dtest=WorkspacePreviewServiceTest,WorkspacePreviewControllerTest,WorkspaceContextServiceTest,ConsoleControllerRoutingTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` | **通过**：27 run, 0 failures, 0 errors（`WorkspacePreviewServiceTest` 3/3、`WorkspacePreviewControllerTest` 2/2、`WorkspaceContextServiceTest` 18/18、`ConsoleControllerRoutingTest` 4/4） | 覆盖四模式解析、脱敏分页、导入 `READ` 租约释放、权限拒绝审计、跨租户 404、`Cache-Control: no-store` 与响应/日志 `errorId` 同号。 |
| 本地预览实屏检查 | 临时 Node 静态预览服务（`http://127.0.0.1:18089/console/v3/chat.html`，已停止），浏览器子代理 `1440×900` 检查 | **通过**：普通已锁定会话卡片下正确渲染「参考文件 · 登记目录」双栏与 `Bearer <已脱敏>` 正文、子目录 `docs/api-contract.md` 预览、工作台新标签页「在当前参考资料中搜索」自动触发搜索并留在 `chat.html`、切入项目 `aihub` 后双栏全铺无普通卡片残留；50 个请求零 4xx/5xx、零 JS 报错 | 使用合成接口响应；仅用于前端渲染与交互链路核对。 |
| PostgreSQL 16 / MySQL 8.4 Testcontainers 集成验证 | 未执行 | **未运行（无数据库变更且本机无容器环境）**：本期未改动数据库迁移与 JDBC Repository；若需在真实数据库上做全量工作区与控制台冒烟，须提交后按规范在 `ssh rocky` 虚拟机执行 | 本机 Docker Desktop 不作为数据库/Testcontainers 验证环境。 |
| 远端测试环境在线复测 | `http://192.168.0.159:8080/console/v3/chat.html` | **未执行**：改动尚未提交、打包并重启远端服务 | 部署后再在线验证真实普通会话（含 `DEFAULT`/`SELECTED`/`IMPORTED`）。 |

## 工作树保护与遗留说明

- 既有本地修改 `cm-agent-server/src/main/resources/application.yml`、`application-local.yml`、`application-mysql.yml` 保持原样未改动。
- 未更新 `docs/release-notes.md`：第一期与第二期改动均尚未提交和发布，待合并/发布前统一整理。
- 后续阶段：第三期（项目会话 `@` 文件路径引用 + 按 `D1` 设计并实现项目会话额外参考文件后端解耦与双槽位同时呈现）。
