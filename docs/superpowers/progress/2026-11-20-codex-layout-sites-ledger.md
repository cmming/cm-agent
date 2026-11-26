# Codex 式 Sites 工作区账本

- 日期：2026-11-20；主题：`codex-layout-sites`；修订：R0；工作模式：`mode=default`。
- 工作包归档结论：当前。
- 主仓库基线：`e70d9f869470e073420fccbdc5041eca9046702c`；主仓库本次文档未提交。用户未授权主仓库提交、推送或生产业务部署。
- 用户已明确选择“聊天工作区为主，其余管理页可切换”，对应设计 D1。D2～D5 为任务范围内工程选择；没有将默认选项或未答复作为确认。

## 任务状态

| 编号 | 状态 | 当前证据与限制 |
|---|---|---|
| T0 | 完成 | 主任务先调用 CodeGraph，HTML 未充分覆盖后复核当前 V2；只读调查确认 11 页、项目聊天、文件引用和审批。文档任务复核 `cm-agent-console/pom.xml` 与 `README.md` 控制台段落；设备只表达配对状态 |
| T1 | 完成 | 独立 Site 的 HTML/CSS/JavaScript 已形成；浏览器覆盖聊天生成/停止/刷新恢复、文件上下文、审批允许/拒绝和搜索结果切换 |
| T2 | 完成 | 八个管理页均可切换，逐页搜索空状态和示例资源新建保存有浏览器证据 |
| T3 | 完成 | 语法检查、桌面/窄屏及最终 33 项行为检查均通过；评审列出的对比度、手机导航焦点和两张截图问题已修正，原项复评均为 resolved；验证限制见下文 |
| T4 | 完成 | 独立 Site 精确源码已推送、打包并私有发布，原生工具确认 succeeded；六份工作包及独立 Site 的设计/使用说明齐全；主仓库文档未提交 |

## 基线、命令与结果

- `git rev-parse HEAD`：返回上述主仓库基线。
- `git status --short`：开始时有五个无关修改：`.agents/skills/requirement-workpack/agents/openai.yaml`、`.impeccable/design.json`、`cm-agent-server/src/main/resources/application-local.yml`、`application-mysql.yml`、`application.yml`；本任务保留这些修改且不读取敏感值。
- 当前模块 POM 只有测试依赖；README 说明 V2 十一个独立页面和服务端认证/权限边界。这些是本次分析证据，不等于已运行服务或真实能力验收。
- 未运行 Maven、Java、JDBC、Docker、Testcontainers 或生产接口测试：本次是独立静态 Sites 原型，没有业务、数据库和运行配置变化。
- 工作包 PowerShell 链接/围栏/修订/模式检查：六份文件、31 个相对链接全部存在，代码围栏成对，R0 与 `mode=default` 齐全，错误数为 0。`git status --short` 仅新增本组六份文档，五个原有无关修改仍保留。
- `node --check dist/app.js`、`node --check dist/manage.js`：在独立 Site 目录执行，均通过。
- 本地 HTTP 检查：首页、`style.css`、`app.js`、`manage.js` 均返回 200。
- CUA 应用内浏览器：桌面 1440×1000、窄屏 390×844；`F:/java/cm-agent-sites/cm-agent-codex-20261120/.impeccable/review/checks.json` 最终 33 项全部为 `true`。原 29 项覆盖文件上下文、审批允许/拒绝、搜索空状态及结果切换、生成/停止演示回答、刷新恢复、八个管理页及各页搜索空状态、保存示例资源、手机导航及会话切换后收起、手机输入区可见和整页无横向溢出；新增四项为导航背景隔离、正向 Tab、反向 Tab、ESC 恢复焦点。
- 上下文和手机导航采用模态与 `inert` 背景交互保护；上述四项键盘/隔离检查已运行。控制台 error 日志为 `[]`。真实中文输入法覆盖范围不以这些检查之外的推测补齐。
- 依据主任务的明确技术取舍，T3 清单同步澄清为“具有 composition 防误发代码保护，真实中文输入法未单独验收的限制明确”。源代码有 `event.isComposing` guard；没有声称真实中文输入法已验收。该澄清仅界定静态原型的证据范围，没有裁剪用户要求的功能，也没有将未验证项写为测试通过。
- 发现 `.sr-only` 静态定位造成 2px 整页横向溢出，已在独立 Site 修复；另收敛元数据字阶、动画、模型选择保持、预览重置和深色管理样式。独立评审先提出管理页对比度、手机导航焦点，以及 `desktop.jpg`、`mobile-approval.jpg` 两张无效截图问题。主任务集中修复并重采，旧的这两张不作为最终证据；原检查项复评均为 `resolved`，verdict pass 为 `ship`，该结论仅覆盖所列修复，不代表全量业务或安全验收。
- 最终六张 JPEG 位于独立 Site 的 `.impeccable/review/`。主任务用 System.Drawing 核对：`desktop.jpg`、`desktop-context.jpg`、`desktop-management.jpg` 均为 1440×1000；`mobile.jpg`、`mobile-approval.jpg`、`mobile-management.jpg` 均为 390×844。独立 documenter 已同步 Site 自身的设计、sidecar 与 surface contract，未修改主产品设计。
- Ego 截图两次超时，原生 CDP 截图亦超时；主任务改用 CUA 取得上述截图。此工具限制未阻断整体浏览器检查，不应记为整个页面未验收。
- 主任务运行 `git diff --check` 通过；主仓库仍只有原有五个脏文件与本组六份新增文档，未提交。

## Site 身份与发布

- 独立源码：`F:/java/cm-agent-sites/cm-agent-codex-20261120/`。
- `project_id`：`appgprj_6b005dbc571081919d580c2a42d6fc07`。
- 已确认 `.openai/hosting.json` 文件存在；主任务的注册结果为 `active` 且已落盘身份。
- 已发布 URL：<https://cm-agent-codex-workspace.poetic-lark-9729.chatgpt.site>。Sites 原生发布工具明确返回 `status=succeeded`；该结论依据发布结果，不是仅凭注册地址推断。
- 受众：`get_site` 确认 `current_user_role=owner`，自定义 allowlist 只有一个 owner、零个 group；保持私有，未改变分享权限。
- 独立 Site 源码提交：`32dff888f4cd952aa86eaeae67471fd9f9b9b4b1`，已推送到独立 Site 源码仓库。该提交不属于 CM Agent 主仓库。
- 打包助手输出：`F:/java/cm-agent-sites/cm-agent-codex-20261120.tar.gz`，匹配上述源码提交。首次将归档放在 checkout 内被助手拒绝，改为目录外后打包成功；该可恢复工具限制未改变业务或发布内容。
- 保存版本：`appgprj_6b005dbc571081919d580c2a42d6fc07~appgver_b6f43e0c948c81919c7c71cc4282c172`。
- 部署：`appgdep_6b006609470c8191a105d3be6b3d2889`，结果 `succeeded`。T4 的保存、部署和 URL 均指该匹配版本。

## 遗留与交付边界

T0～T4 在本次静态交互原型范围内结束，没有剩余的本包实施门禁。真实中文输入法未单独验收；静态示例不覆盖真实认证、模型、工具、数据库、文件系统、设备在线或终端执行验收。若后续要求将此布局接入主产品，应独立建立实施范围与验收，不复用静态预览通过结论替代真实链路验证。

未更新 `docs/release-notes.md`：本次没有 CM Agent 产品行为或生产发布变化，仅独立设计预览与过程文档。

关联：[清单](../checklists/2026-11-20-codex-layout-sites-checklist.md) · [提示词](../prompts/2026-11-20-codex-layout-sites-prompt.md) · [设计](../specs/2026-11-20-codex-layout-sites-design.md) · [计划](../plans/2026-11-20-codex-layout-sites.md) · [实现说明](../implementation/2026-11-20-codex-layout-sites-implementation-design.md)
