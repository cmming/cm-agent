# Superpowers 工作包索引

本索引保留两个长期页面需求组及三组 2026-11-05 合并工作包的摘要。[完整工作包状态目录](WORKPACK-STATUS.md) 记录截至 2026-11-13 的主题、文档集合、显式修订、账本和后续入口；其中 Git 栏为历史快照，不代表实时状态。之后的新主题见下方入口。

工作包遵守六件套职责：清单定义任务、依赖和验收，设计记录方案与决定，计划定义执行方法和顺序，提示词保存某一修订的执行输入，实现说明记录实际改动与设计差异，账本唯一承载实时状态、验证证据、阻塞和提交信息。其他五份不复制状态表，只链接账本。历史主题保留当时的文档集合和状态，不因为新规则自动补齐或改写。

## 2026-11-13 之后的工作包

- [2026-12-16 技能沙箱失败诊断修复](progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)：文件产物模式的脚本失败提示与日志、审计关联。
- [2026-12-15 V3 技能管理页优化点分析](progress/2026-12-15-v3-skills-page-optimization-ledger.md)：完成 `/console/v3/skills.html` 13 项优化点（O1–O13）分析并落地 O1–O11（预检明细与中文枚举、`/api/skills/capabilities` 与宽敞导入弹窗、列表搜索/筛选/分页、多资源分栏过滤预览与竞态保护、窄屏滚动与返回列表、ARIA 与双页签方向键、详情并行加载与状态保留、版本差异对比与统一确认弹窗），零后端额外改动与零迁移，保持 V2 兼容（R1 已归档）。
- [2026-12-15 技能管理支持从 Codex 读取](progress/2026-12-15-skill-codex-import-ledger.md)：完成服务端只读读取本机 Codex 技能目录（配置 `roots` → `$CODEX_HOME/skills` → `~/.codex/skills`）、三态预检（可导入 / 需确认忽略 / 不可导入）、`previewDigest` 防 TOCTOU、符号链接/Windows 联接点阻断与显式确认导入为默认停用候选；仅启动期配置、严格生产 Profile 禁用、零迁移，并与优化包 T2 合并落地 V3 宽敞导入弹窗（R1 已归档）。
- [2026-12-11 项目工具调用轨迹载荷显式开关](progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)：新增可热生效开关 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload`（均默认 `true` 不隐藏，`local` Profile 支持环境变量 `CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD`，V3「系统配置」在任意 Profile 下均可随时热切换关闭或开启），展示时保留基础脱敏与 12,000 字截断。
- [2026-12-11 GitHub Actions 双端客户端产物构建与 Release](progress/2026-12-11-github-client-artifacts-workflow-ledger.md)：新增 `.github/workflows/client-release.yml` 同时构建 `cm-agent-local-client` 可执行 Fat JAR 与默认内嵌 PostgreSQL `16.16-3` 的 `cm-agent-desktop` Windows x64 桌面包，支持 `workflow_dispatch` 手动触发与 `v*` 标签自动发布 GitHub Release（含 `SHA256SUMS.txt`），并同步更新运维说明与发布说明。
- [2026-12-11 全项目活跃文档分析与整体优化](progress/2026-12-11-project-docs-optimization-ledger.md)：对全仓 19 份活跃文档、`mkdocs.yml`、`docs/application-custom-reference.yml` 与 V3 `design.json` 执行系统审计与重构，修复 HTTP Secret 复合键、环境变量拼写、`spring-boot:repackage`、`PRODUCT.md` 坏锚点与 Flyway 数量等 P0 缺陷，消除 V2/V3 定位分裂与模块 README 硬编码计数腐化，并同步 `1a7fee7` 配置分层、V37 上限、DataSize 与 Windows 离线桌面版最新事实。
- [2026-12-11 根 README.md 分析与优化](progress/2026-12-11-readme-optimization-ledger.md)：重构根 `README.md` 信息架构，修复 V3 独立项目管理页已下线及服务端 Profile/配置分层收敛后的文档漂移，补充模块全景、Windows 离线单机桌面版与四类工作区能力边界表，并按 ADR 0001 下沉冗长运维及历史验收细节至专项文档链接。
- [2026-12-09 非 MySQL 环境 `/api/tools/local-examples` 405 修复](progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)：恢复 `LocalToolExampleController` 常驻装配并经 `ObjectProvider<MysqlLocalExampleService>` 降级，避免桌面版（`local` + 内嵌 PostgreSQL）、`test`、`memory` 与生产类 profile 下 `GET /api/tools/local-examples` 落入 `ToolController` `PUT/DELETE /api/tools/{id}` 触发 HTTP 405，同时保持认证与权限审计前置以及非允许环境零执行器、零安装服务边界。
- [2026-12-01 V3 下线独立项目管理页（方案 A 全量能力归位）](progress/2026-12-01-v3-retire-projects-page-ledger.md)：删除 `/console/v3/projects.html` 并将 6 项原独有能力归位至 V3 聊天侧栏设置弹窗与多来源项目登记、右侧工作台脱敏正文搜索、`project-operations.js`（工作台运行记录 Tab + `runs.html` 详情联动 `RunController` 项目上下文）及 `tools.html` 固定 `project_*` 工具目录登记；旧书签兼容 302 跳转至 `/console/v3/chat.html`（严格校验 UUID），保持 V1/V2 兼容与零数据库迁移。
- [2026-12-01 V3 聊天页「文件与资料」第三期改造（项目引用到对话 + 项目外额外参考资料）](progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)：零数据库迁移落地项目文件 `@path` 受控引用（`ProjectFileReferenceValidator` + `<referenced-project-files>` 非权威只读定位块 + `#v3ReferencedFilesBar`）与固定 Agent 项目会话的项目外额外参考资料（默认 `NONE`、支持 `SELECTED`/`IMPORTED` 与 `projectContext` 运行期并存、保留协议 `4`/`5` 与 `D2` 首发锁定、工作台双槽位同时呈现与双分组菜单）。
- [2026-11-30 V3 普通会话参考资料只读列表与预览（第二期）](progress/2026-11-30-v3-chat-files-panel-phase2-ledger.md)：后端新增 `WorkspacePreviewService` 与会话/草稿 6 个只读预览接口（复用安全读取、导入 `READ` 租约、`SensitiveDataRedactor` 脱敏与 `Cache-Control: no-store`），前端复用 `project-file-preview.js` 实现普通会话双栏浏览与页内搜索。
- [2026-11-30 V3 聊天页「文件与资料」第一期改造](progress/2026-11-30-v3-chat-files-panel-phase1-ledger.md)：统一 `body.dataset.chatScope` 作用域、重构右侧工作台「文件与资料」双槽位与普通会话只读卡片（修复 220px 垂直留白及「新会话换目录」误禁用）、输入栏上下文弹出菜单与页内项目文件搜索收口（纯前端第一期，遵循 `D1`/`D2`/`D3`）。
- [2026-11-25 Console V3 前端专项优化](progress/2026-11-25-console-v3-frontend-optimization-ledger.md)：含 `R0` 样式瘦身/交互与实屏视觉修复，以及 `R1` 二轮 `compatibility.css` 残留 V2 蓝灰清零、V1 样式渗漏隔离、项目页左栏短视口自适应与全站焦点/圆角令牌统一（不改后端与 V1/V2）。
- [2026-11-20 本地项目页字阶与会话态收敛](progress/2026-11-20-projects-typeset-refresh-ledger.md)：固定产品字阶，重排真实会话，并把项目会话导航移到左侧项目列表下方。
- [2026-11-20 本地项目页布局优化](progress/2026-11-20-projects-layout-refresh-ledger.md)：重组环境与来源控制带、项目列表/详情层级、窄屏单列和共享样式缓存版本。
- [2026-11-18 桌面项目聊天实施](progress/2026-11-18-desktop-project-chat-delivery-ledger.md)承接 R2 设计，记录前后端实施、三档权限和 Windows x64 试装。
- [2026-11-18 桌面版项目聊天](progress/2026-11-18-desktop-project-chat-ledger.md)：本机安装、选文件夹、项目会话、流式发送及项目操作授权。
- [2026-11-17 docs 可用性复核](progress/2026-11-17-docs-usability-review-ledger.md)：入口、长文导航和配置说明；本主题不在 2026-11-13 历史快照中。

## 2026-11-13 状态目录

- [打开 2026-11-13 工作包状态快照](WORKPACK-STATUS.md)
- [六件套职责与单一状态源契约](../../.agents/skills/requirement-workpack/references/artifact-contract.md)
- 状态目录中的修订只来自文档显式声明；没有声明时显示“未声明”，不根据文件名推测。
- “最新账本”为空时表示该历史主题没有进度账本，不用其他文档补造。
- “后续入口”优先指向提示词、计划或账本。提示词只代表形成时的执行输入，不构成新的执行授权。
- Git 栏保留 2026-11-13 的历史快照；实际状态用 `git status` 核对，不随每次工作树变化更新目录。

## 工作包归档导航

先从[归档导航](WORKPACK-STATUS.md#归档导航)区分当前、待续、已归档和归档状态待核实的主题，再进入原账本查看依据。分类是账本记录的导航投影，不是第二份任务状态或验证结果。

2026-11-13 的[全量整理快照](progress/2026-11-13-docs-full-review-ledger.md#逐组核定快照)覆盖全部历史主题及 docs 文件，包含无账本主题的依据不足说明。不能用目录中的已归档组证明其他待续组的业务验收完成。

工作包采用保留原路径的逻辑归档；依据责任范围完成、明确取消或剩余事项逐项移交，而非日期、提交或发布状态。恢复同一需求时追加恢复记录和修订，独立需求另建工作包；详细条件与历史纠错要求统一见[产物契约](../../.agents/skills/requirement-workpack/references/artifact-contract.md#工作包归档与恢复)。重要取舍见[文档治理 ADR](../adr/0001-documentation-governance.md)，概念含义见[术语表](../../GLOSSARY.md)。

## 页面需求基线组

以下两组是按页面重组的需求基线，均使用 `mode=default`。R0 不代表功能未实施；后续修订分别补全授权模式、权限、配对生命周期、设备管理状态和首次连接指引。跨页面实施和当前修订以[状态快照](WORKPACK-STATUS.md)中的原账本及其后续修订为准，不能只凭本节的基线日期判断业务当前状态。

### 本地项目页

页面：`/console/v2/projects.html`
主题：`2026-11-03-projects-page`

| 文档 | 入口 |
|---|---|
| 清单 | [本地项目页清单](checklists/2026-11-03-projects-page-checklist.md) |
| 设计 | [本地项目页设计](specs/2026-11-03-projects-page-design.md) |
| 计划 | [本地项目页计划](plans/2026-11-03-projects-page.md) |
| 提示词 | [本地项目页提示词](prompts/2026-11-03-projects-page-prompt.md) |
| 实现说明 | [本地项目页实现说明](implementation/2026-11-03-projects-page-implementation-design.md) |
| 账本 | [本地项目页账本](progress/2026-11-03-projects-page-ledger.md) |

范围：本地文件夹登记、项目列表/详情、文件树/搜索/预览、项目会话、固定 `project_*` 工具、手工工具目录登记兼容入口、三种项目内授权模式、审批/撤销/命令、异步未知状态和响应式页面。

### 本机客户端页

页面：`/console/v2/local-client.html`
主题：`2026-11-03-local-client-page`

| 文档 | 入口 |
|---|---|
| 清单 | [本机客户端页清单](checklists/2026-11-03-local-client-page-checklist.md) |
| 设计 | [本机客户端页设计](specs/2026-11-03-local-client-page-design.md) |
| 计划 | [本机客户端页计划](plans/2026-11-03-local-client-page.md) |
| 提示词 | [本机客户端页提示词](prompts/2026-11-03-local-client-page-prompt.md) |
| 实现说明 | [本机客户端页实现说明](implementation/2026-11-03-local-client-page-implementation-design.md) |
| 账本 | [本机客户端页账本](progress/2026-11-03-local-client-page-ledger.md) |

范围：签名配对包、本机确认、RBAC、设备密钥存储、客户端最终落盘、设备列表/详情、二次撤销、三种 Run 授权模式边界、可独立运行的 fat JAR 分发、Windows/Linux/macOS 客户端和远程 Server 后续门禁。页面本身不执行文件、网络或命令。

## 跨组边界

| 能力 | 本地项目页 | 本机客户端页 |
|---|---|---|
| 文件根 | Server 所在电脑上的已登记项目目录 | 选定配对设备上客户端用户账号可访问的范围 |
| 执行位置 | Server 运行账号 | 配对设备上的用户账号 |
| `FULL_ACCESS` | 当前项目、Agent、Run 的固定 `project_*` 工具 | 当前 Run 内已授权设备类别，受设备身份和服务端约束 |
| 页面职责 | 项目登记、文件工作台、项目会话和审批 | 配对包、设备列表/详情、撤销和授权边界说明 |

两组可互相引用，但不能用一个页面的验收结果证明另一个页面的能力。

### 2026-11-05 合并工作包

当日五个过程主题已按页面和共享运行边界合并为三组，不再保留单文件总记录或原五个独立工作包。

| 范围 | 合并来源 | 六件套入口 |
|---|---|---|
| 本机客户端页 | `local-client-tool-input-fix` R1 | [清单](checklists/2026-11-05-local-client-page-checklist.md)、[设计](specs/2026-11-05-local-client-page-design.md)、[计划](plans/2026-11-05-local-client-page.md)、[提示词](prompts/2026-11-05-local-client-page-prompt.md)、[实现](implementation/2026-11-05-local-client-page-implementation-design.md)、[账本](progress/2026-11-05-local-client-page-ledger.md) |
| Projects 页 | `project-layout-refinement` R0、`local-project-non-loopback-switch` R1 | [清单](checklists/2026-11-05-projects-page-checklist.md)、[设计](specs/2026-11-05-projects-page-design.md)、[计划](plans/2026-11-05-projects-page.md)、[提示词](prompts/2026-11-05-projects-page-prompt.md)、[实现](implementation/2026-11-05-projects-page-implementation-design.md)、[账本](progress/2026-11-05-projects-page-ledger.md) |
| 共享运行环境 | `local-runtime-script` R3、`lan-console-listening` R0 | [清单](checklists/2026-11-05-shared-runtime-checklist.md)、[设计](specs/2026-11-05-shared-runtime-design.md)、[计划](plans/2026-11-05-shared-runtime.md)、[提示词](prompts/2026-11-05-shared-runtime-prompt.md)、[实现](implementation/2026-11-05-shared-runtime-implementation-design.md)、[账本](progress/2026-11-05-shared-runtime-ledger.md) |

## 历史来源

原 2026-10-29 本地项目工作区、2026-11-02 智能体操作授权和 2026-11-02 项目页样式工作包已按页面合并到上述长期工作包；原 2026-11-05 的五组过程文档和中间单文件记录已删除。历史来源名称、关键决定和证据适用范围保留在三个合并工作包中。

### 关联主题导航

以下只提供追溯入口，不表示一个主题的验收可替代另一个主题；账本中的旧状态和测试结论仍以形成时的版本、日期和环境为限。

- 工作区目录选择：[需求分析账本](progress/2026-10-27-workspace-directory-selection-ledger.md) → [独立实施账本](progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)，分别查看原需求与实际实施及剩余门禁。
- 技能沙箱与文件产物：[沙箱账本](progress/2026-09-30-skill-sandbox-ledger.md) → [文件产物账本](progress/2026-10-08-skill-artifacts-ledger.md)。文件产物是后续独立需求，不覆盖沙箱历史。
- 项目页：[长期项目页账本](progress/2026-11-03-projects-page-ledger.md)与[后续页面及非回环调整账本](progress/2026-11-05-projects-page-ledger.md)分别记录各自范围。

这些主题继续保留原日期和路径；需要了解最新业务条件时先查[文档总入口](../README.md)中的专项生产说明，再核对对应账本。
