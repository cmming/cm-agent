# V3 聊天页「文件与资料」第一期改造进度账本

- 日期：2026-11-30
- 主题：`v3-chat-files-panel-phase1`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`b06c48e07f3cea7065355197d33d6560dda9bab9`
- 提交状态：代码已随分功能提交落盘（前端 `429f275`；文档随后续文档提交落盘；均未推送、未部署至远端测试环境 `192.168.0.159:8080`）
- 归档状态：当前（第一期本地代码与自动化测试/本地预览核查已完成；部署后远端真实环境回归尚未执行）
- 关联产物：[待办清单](../checklists/2026-11-30-v3-chat-files-panel-phase1-checklist.md) · [设计](../specs/2026-11-30-v3-chat-files-panel-phase1-design.md) · [计划](../plans/2026-11-30-v3-chat-files-panel-phase1.md) · [执行提示词](../prompts/2026-11-30-v3-chat-files-panel-phase1-prompt.md) · [实现说明](../implementation/2026-11-30-v3-chat-files-panel-phase1-implementation-design.md)

## 用户决定记录

| 编号 | 事项 | 已确认选择 | 落地情况 |
|---|---|---|---|
| `D1` | 项目会话是否需要额外参考资料 | 需要规划项目会话的额外参考文件能力 | 第一期在 `#v3WorkbenchFiles` 建立双槽位架构，并在项目文件面板底栏与输入栏菜单诚实说明当前使用项目目录、项目外额外参考文件将在后续版本开放；未伪造后端未开放的上传入口。 |
| `D2` | 普通会话资料是否允许中途更换 | 不允许中途更换 | 维持首条消息后固定契约，普通会话锁定态展示“已固定 · 不可更换”徽标、隐藏置灰“选择目录”、修复“新会话换目录”加载后误禁用，输入栏菜单在锁定态不提供任何修改入口。 |
| `D3` | 本次实施范围 | 先做第一期（纯前端） | 仅修改 `cm-agent-console` 前端页面/脚本/样式及对应前端和资源测试、设计文档与工作包；未修改后端 Java 业务代码、数据库迁移或 V1/V2 页面。 |

## 任务实时状态

| 编号 | 任务摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T1` | 统一 `body.dataset.chatScope`、普通会话结构化卡片元数据与 `#chatWorkspaceNew` 解除禁用修复 | 完成 | `assets/app.js`、`console/v3/chat.html` 已落地；`v3-frontend-optimization.test.cjs` 新增单测及本地预览均验证通过。 |
| `T2` | 项目文件预览来源标签、`D1` 边界提示与 `focusSearch(query)` | 完成 | `project-file-preview.js/.css` 已落地；`v3-project-file-preview.test.cjs` 覆盖首次展开前及再次展开后消费 `pendingSearch` 且不发冗余 `LIST`。 |
| `T3` | 右侧工作台「文件与资料」双槽位、消除 220px 留白、页内入口收口与输入栏弹出菜单 | 完成 | `chat-workspace.js/.css`、`chat.html` 已落地；实屏核查发现并修复了 `Escape` 冒泡误关右栏问题（改为捕获阶段拦截），`v3-chat-workspace.test.cjs` 已补回归用例。 |
| `T4` | 同步全部 11 个 V3 HTML 缓存版本与 V3 `DESIGN.md` | 完成 | 11 个 HTML 统一升级至 `chat-workspace.css?v=3.11.0`、`project-file-preview.css?v=3.6.2`、`project-file-preview.js?v=3.7.0`、`chat-workspace.js?v=3.8.0`、`app.js?v=2.0.55`；`docs/design/console-v3/DESIGN.md` 已同步。 |
| `T5` | 补充前端与资源测试并完成本地验证 | 完成 | 304/304 Node 单测、19/19 `ConsoleResourceTest`、4/4 `ConsoleControllerRoutingTest` 全部通过；本地静态预览服务完成桌面（1440×900）与窄屏（390×844）视觉与交互复核。 |
| `T6` | 落盘六件套工作包并登记索引 | 完成 | 六份文档与 `docs/superpowers/README.md` 已同步。 |

## 验证命令与结果（当前运行）

| 验证项 | 命令 / 环境 | 结果 | 适用说明 |
|---|---|---|---|
| 全量前端 Node 单测 | `node --test cm-agent-console/src/test/js/*.test.cjs`（Node `v24.11.1`） | **通过**：304 passed, 0 failed, 0 skipped（655ms） | 在最后一次修改 `project-file-preview.js` 之后执行；覆盖全部新增与既有前端单测。 |
| 控制台模块 Maven 测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-console test`（JDK `21.0.11`，Maven `3.9.4`） | **通过**：`ConsoleResourceTest` 19 run, 0 failures, 0 errors | 验证 11 个 V3 HTML 缓存版本、V2 业务 ID 保留及新增 DOM 契约。 |
| 服务端控制台路由测试 | `JAVA_HOME=F:\java21` 下执行 `mvn -pl cm-agent-server -am -Dtest=ConsoleControllerRoutingTest -Dsurefire.failIfNoSpecifiedTests=false test` | **通过**：4 run, 0 failures, 0 errors | 确认服务端打包并路由更新后的控制台静态资源无回归。 |
| 服务端 Testcontainers 冒烟 | `mvn -pl cm-agent-server -am -Dtest=*Console*Test` 中 `ConsoleSmokeTest` | **未完成（环境限制）**：本机无 Docker 环境，且按仓库规范 Testcontainers 验证应在 `ssh rocky` 虚拟机容器环境执行 | 本次为纯前端改动，未改动后端与数据库；如需容器级全量冒烟，待提交后在 `ssh rocky` 执行。 |
| 本地预览实屏检查 | 临时 Node 静态预览服务（`http://127.0.0.1:18089/console/v3/chat.html`，已停止），浏览器子代理 `1440×900` 与 `390×844` 检查 | **通过**：普通可配置态、普通已锁定态（无 220px 留白、`新会话换目录` 立即可用）、项目会话 `aihub` 双栏预览 + 来源标签 + `D1` 底栏、`Escape` 不误关工作台、窄屏 `390×844` 弹出菜单无溢出/裁切、零 JS 报错 | 使用合成接口数据；其中“再次从新标签页触发工作台搜索自动消费 `pendingSearch`”在最后一次小修后已由 `v3-project-file-preview.test.cjs` 覆盖，未再重开临时预览服务重复截屏。 |
| 远端环境在线复测 | `http://192.168.0.159:8080/console/v3/chat.html` | **未执行**：尚未提交并重启/部署远端服务 | 第一期修改仅在当前本地工作树；部署到远端后再做在线验证。 |

## 工作树保护与遗留说明

- 原工作树中已有的 `cm-agent-server/src/main/resources/application.yml`、`application-local.yml`、`application-mysql.yml` 保持原样未触碰。
- 本次未更新 `docs/release-notes.md`：当前处于未提交的阶段性前端改造，待正式合并/发布或完成后续阶段后统一补录发布说明。
- 后续阶段（不在本期范围）：
  - **第二期**：为普通会话新增只读参考文件列表与片段预览后端接口，前端复用 `project-file-preview.js` 实现普通会话参考资料可视化。
  - **第三期**：项目会话预览区增加 `@` 路径引用到对话；按 `D1` 设计并实现项目会话额外参考文件后端绑定与运行注入，并在已预留的 `#v3WorkbenchFiles` 双槽位中同时承载项目文件与额外参考资料。
