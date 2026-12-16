# 发布说明

> 本文件按时间倒序记录尚未正式发版的变更（顶部）与历史基线版本（中部 `0.1.0-SNAPSHOT` 阶段 3 里程碑及底部早期增量归档）。各条目保留形成时范围与验证边界，不能替代实时配置核查或生产验收。

## 2026-12-16（未发布）：保留技能沙箱的安全失败提示

- 文件产物模式区分脚本失败与回传协议损坏。DOCX 输入校验、产物目录和写入失败使用对应的中文提示，对外沿用 `SKILL_SANDBOX_FAILED` 和同一错误编号。执行日志提供可检索的安全原因，脚本原始输出不进入诊断日志。详见[实施账本](superpowers/progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)。

## 2026-12-15（未发布）：V3 技能管理支持从本机 Codex 读取与体验全面优化

- **支持从本机 Codex 目录受控读取并导入候选技能**：新增启动期只读配置 `cm-agent.skills.codex-import.{enabled,roots,max-listed-skills}`（Java 默认关闭、`local` Profile 默认开启，严格生产 Profile 启用即拒绝启动，不纳入热生效）；解析顺序为显式 `roots` → `$CODEX_HOME/skills` → `${user.home}/.codex/skills`。新增 `GET /api/skills/codex-source/skills` 与 `POST /api/skills/codex-source/imports`（统一要求 `skill:write` 权限与拒绝审计），复用 `SkillPackageParser#parseEntries` 保持与 ZIP 导入同源校验，阻断符号链接与 Windows 重解析点/联接点，对含不支持附属文件的技能执行三态预检（`IMPORTABLE`/`NEEDS_CONFIRMATION`/`BLOCKED`）与 `HIGH/LOW` 影响提示，导入时校验 `previewDigest` 防 TOCTOU 并写入无绝对路径的 `SKILL_CODEX_IMPORT` 来源审计。详见[实施账本](superpowers/progress/2026-12-15-skill-codex-import-ledger.md)。
- **V3 技能管理页（`/console/v3/skills.html`）体验与治理增强（零后端额外接口改动、零数据库迁移，保持 V2 兼容）**：
  - 将「导入技能」提升至首屏显眼主按钮与宽敞原生 `<dialog>` 弹窗（双页签承载“上传 ZIP 包”与“从 Codex 读取”），接入 `GET /api/skills/capabilities` 展示真实扩展名与大小上限、客户端拦截超限 ZIP 并在写入关闭时降级；
  - 技能列表支持搜索、启用状态筛选与分页（透传 `q`/`enabled`/`page`/`size`）；
  - 详情页改为并行拉取依赖与版本历史、操作后保留试运行输入/折叠/预览态并增加就近反馈；渲染完整结构预检明细并统一中文状态映射（消除 `NOT_TRIGGERED`/`FAILED` 等枚举原文）；
  - 接入 `GET /api/skills/{id}/versions/diff` 提供纯文本安全版本差异对比视图；以 V3 统一确认弹窗替代原生 `window.confirm` 并展示 `boundAgentCount` 影响提示；
  - 受控资源区重构为可筛选、限高滚动目录 + 分栏预览，默认直接渲染 `SKILL.md` 并显示文件大小与复制按钮，增加点击预览竞态保护与候选/正式版本资源切换；补充窄屏选中自动滚入详情与返回列表入口、资源按钮 `aria-pressed` 及双页签键盘方向键切换。详见[实施账本](superpowers/progress/2026-12-15-v3-skills-page-optimization-ledger.md)。

## 2026-12-11（未发布）：GitHub Actions 双端客户端产物构建与自动 Release

- **新增项目工具调用轨迹载荷显式开关**：新增可热生效配置 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload`（均默认 **`true`**，即默认不隐藏项目工具入参与返回 JSON；`local` Profile 支持环境变量 `CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD`；V3「系统配置 → 本机客户端与项目」在任意 Profile 下均支持随时在线热切换关闭或开启）。展示时仍经 `SensitiveDataRedactor` 基础脱敏与 12,000 字符截断，HIGH 审批摘要维持原有定位字段边界。实施与验证详情见[实施账本](superpowers/progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)。
- **新增双端客户端构建与发布工作流**：新增 [`.github/workflows/client-release.yml`](../.github/workflows/client-release.yml)，支持 **手动触发（`workflow_dispatch`）** 与 **推送 `v*` 标签自动发布 GitHub Release**，同时产出 `cm-agent-local-client-<version>-all.jar`（经单元测试与主类 `MANIFEST.MF` 校验）及 `cm-agent-desktop-<version>-win-x64-standalone.zip`（默认内嵌经 SHA-256 校验的 EDB PostgreSQL `16.16-3` Windows x64 运行时，也支持手动开关改为外置数据库包 `*-external-db.zip`），并在 Release 汇总发布 `SHA256SUMS.txt`。完整实施与验证限制见[实施账本](superpowers/progress/2026-12-11-github-client-artifacts-workflow-ledger.md)。

## 2026-12-10（未发布）：服务端配置与 Profile 分层收敛、DataSize 单位支持

- **Profile 与配置文件收敛（`1a7fee7`）**：服务端内置 YAML 收敛为 `application.yml`（已并入技能沙箱配置，默认通过 `${CM_AGENT_PROFILE:local}` 激活 `local`）、`application-local.yml`（自动可选加载仓库根目录 `.env`，切换 MySQL/PostgreSQL 仅改 `CM_AGENT_JDBC_*`）、`application-test.yml` 与 `application-production.yml`（`prod`/`supabase` 经 `spring.profiles.group` 映射）。彻底移除冗余的 `mysql`/`postgres`/`supabase`/`skill-sandbox` 独立 Profile 文件及历史 `cm-agent.config.*` 桥接变量；非生产内置 LOCAL 示例工具改为由 `cm-agent.local-examples.enabled` 控制并兼容 MySQL 与 PostgreSQL。
- **Spring `DataSize` 单位统一（`9220b1d`）**：7 个配置类的大小类属性统一支持 `16KB`、`256KB`、`4MB`、`1GB`（1024 进制）写法并向下兼容纯字节数；V3 系统配置页同步优化文件大小数值与单位编辑体验。

## 2026-12-09（未发布）：V3 双栏运行记录工作台、本机项目工具分级授权与 Windows 离线单机桌面版

- **V3 运行记录双栏排障工作台（`eb31f7f`）**：将 `/console/v3/runs.html` 精简为左侧筛选列表 + 右侧排障详情双栏布局，集中呈现错误诊断、Run Token 用量、工具调用及项目上下文操作对账。
- **本机项目工具能力分级授权（`6ad6513`）**：新增 `GET/PUT /api/projects/tools/agents/{agentId}` 分级授权接口（`NONE`/`READ_ONLY`/`READ_WRITE`/`FULL`），V3 聊天页支持一键为所选 Agent 开启本机项目工具能力，并同步优化工具治理页布局。
- **Windows 离线单机桌面版与 Electron 独立窗口外壳（`541bdc2`）**：新增 `cm-agent-desktop`（Electron 35 + Java 21 + 内嵌 PostgreSQL 16）与 `scripts/package-windows-desktop.ps1`；支持免外部数据库配置自动 `initdb` 并执行全部 Flyway 迁移、Windows 凭据管理器自动管理随机主密钥与初始密码、一次性回环免密登录直达 V3 控制台与优雅停机，同时保留兼容既有外部 JDBC 的试装模式。
- **修复非 MySQL 环境下工具治理页 `/api/tools/local-examples` 405 报错（`01a22b8`）**：恢复 `LocalToolExampleController` 常驻装配并通过 `ObjectProvider<MysqlLocalExampleService>` 延迟判定服务可用性，修复桌面客户端（`local` + 内嵌 PostgreSQL 16）、`test`、`memory` 及生产类 profile 打开工具治理页时因端点缺失落入 `ToolController` `PUT/DELETE /api/tools/{id}` 而返回 `405 Method Not Allowed` 的问题。认证、权限校验（`tool:read`、`tool:grant`）与拒绝审计维持前置；非启用或生产类 profile 返回 `200 []`、安装返回统一脱敏 `404`。详细变更与验证记录见[实施账本](superpowers/progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。

## 2026-12-02（未发布）：V37 工作区与本机导入上限统一、配置元数据补齐与全量参考文档

- **配置元数据完整性与参考模板（`ef47b50`）**：修复 Spring Boot 配置元数据生成并补齐完整性测试（`ConfigurationMetadataCompletenessTest`），新增全量中文注释配置参考模板 [docs/application-custom-reference.yml](application-custom-reference.yml)。
- **V37 全层统一放宽工作区与本机导入硬上限（`191abd5`）**：PostgreSQL 16 与 MySQL 8.4 新增 Flyway `V37`，由 `WorkspaceImportLimits` 全层统一放宽上限至 16 文件 / `256KB` 单文件 / `512KB` 累计、`read-timeout` 最高 `10s`、主体配额 `128` 批 / `16MB`、租户配额 `1024` 批 / `256MB`、`ready-ttl` 最长 `90d`。

## 2026-12-01（未发布）：V3 下线独立项目管理页、文件工作台三期与 V3 系统配置页面

- **下线 V3 独立项目管理页并全量能力归位（`9f8512b` / `429f275`）**：删除 `/console/v3/projects.html`（旧书签 `/console/v3/projects(.html)` 由后端白名单校验 UUID 后兼容 302 跳转至 `/console/v3/chat.html`），项目管理、脱敏正文搜索、受控操作对账与固定 `project_*` 工具目录登记分别归位至侧栏项目菜单、聊天右侧工作台、运行记录页与工具治理页；详见[实施账本](superpowers/progress/2026-12-01-v3-retire-projects-page-ledger.md)。
- **V3 聊天文件工作台增强与本机单/多文件直选及中途补绑（`c1eee02` / `e4f4bb6` / `4ff2bea` / `7b9b5aa`）**：支持普通与项目会话只读预览参考资料、项目文件 `@path` 定位引用（不粘贴正文）、本机单文件与多文件直接选择导入，以及项目会话在未附加参考资料时开放一次中途延迟补绑并锁定；详见[第三期账本](superpowers/progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)。
- **会话软删除与 Run Token 用量（V35，`c059c2f`）**：新增 Flyway `V35` 支持会话软删除与 Run Token 用量持久化统计。
- **V3 系统配置页面（白名单热生效 + 只读诊断，`2d79236`）**：
  - 新增默认 V3 控制台「系统配置」页面（`/console/v3/settings.html` 及短路径 `/console/v3/settings`）与后端接口 `GET/PUT /api/system-settings`；V1/V2 不新增入口。
  - 支持 6 大配置域白名单运行策略（AgentScope 超时/重试/审批、HTTP 工具与模型目录发现出站策略、MCP 来源/主机白名单、技能容量/扩展名/沙箱预算、工作区参考资料与导入预算/配额/TTL、本机客户端与项目超时/TTL）在线热修改与一键恢复部署默认值；在途 Run 冻结原策略，变更立即作用于后续新建请求与运行。
  - 提供 8 大分组的脱敏只读诊断与独立只读 `cm-agent.agentscope.execution-mode` 排空计数卡（非终态 Run / TEST / 检查点聚合计数）；JWT 密钥、全部 AES-256 主密钥、JDBC 凭据、宿主机私有路径与命令工具链绝不在页面回显或开放编辑，严格生产 Profile 强制锁定明文 HTTP 开关。
  - 引入独立平台级权限 `settings:read` 与 `settings:write`；非生产环境新增可选白名单属性 `cm-agent.security.bootstrap-admin-settings-permissions`（生产 Profile 禁止配置）。每次在线保存均要求原生 `<dialog>` 差异复核、必填变更原因、乐观锁校验（409 冲突引导刷新）与严格审计同事务协同。
  - 新增 Flyway `V36` 的 PostgreSQL 16 与 MySQL 8.4 双库迁移（`platform_settings_meta`、`platform_setting_overrides` 及权限字典项），并修复 `WorkspaceImportConfiguration` 对空 `root-directory` 占位符的误匹配问题。详细变更与验证范围见[实施账本](superpowers/progress/2026-12-01-v3-system-settings-page-ledger.md)。

## 未发布：会话按轮选择 Agent

- V3 统一列出项目和独立会话。同一会话可以选择下一轮 Agent，当前运行、停止和审批继续指向原 Run。
- V3 登录后默认打开「会话聊天」。独立的本地项目页面入口移入「平台管理 → 项目管理」，旧页面地址和会话中的项目文件入口仍可使用。
- V3 侧栏沿用参考工作区的项目树、普通会话、搜索浮层和底部工作区菜单。管理页与聊天页共用导航，可以从管理页直接打开原会话。
- V3 聊天中央使用单行会话标题、独立消息滚动区与底部输入栏。下一轮 Agent、文件资料和本轮操作集中在输入框下方。统一会话恢复快捷发送、正文与代码复制及消息跟随。
- V3 侧栏的“新建项目”弹窗按项目名称和目录分区，提供右上角关闭及底部取消、确认。目录状态显示在目录区域。
- V3 服务端本机项目的“项目操作方式”移到聊天输入框下方，与下一轮 Agent 相邻。
- V3 聊天右侧工作台支持新建、切换和关闭标签，宽屏可加宽。通过新标签页可查找入口、打开网址，以及访问资料、文件、变更与审批和运行记录。
- V3 项目会话可在右侧直接浏览、筛选和搜索项目文件，预览带行号的脱敏内容并继续读取下一片段。文件标签支持服务端本机与配对设备项目。
- 新增 Flyway V34 的 MySQL 与 PostgreSQL 迁移，保存每轮固定的执行范围。服务端本机项目可在原项目目录和已配对设备之间按轮选择。验收范围见[实施账本](superpowers/progress/2026-11-22-chat-agent-turn-implementation-ledger.md)。

## 未发布：V3 项目聊天

- 本机和配对设备项目使用项目路径创建会话、发送消息、停止、审批和恢复。新会话使用项目所选模型，运行时固定项目工具与凭据版本。普通聊天、V2 和历史项目会话继续沿用原访问规则。
- 聊天侧栏按项目展开会话，可查找已加载的项目会话，并打开真实项目管理入口。
- 配对设备可预览并审批新建文件和目录，创建前的空摘要保留设备原始协议语义。设备确认恢复代次后，结束旧 Run 并取消待审批，原会话可继续发送。
- 新增 Flyway V32 和 V33 的 PostgreSQL、MySQL 迁移。数据库、浏览器及运行链路的实测范围记录在[实施账本](superpowers/progress/2026-11-21-v3-project-owned-chat-ledger.md)。

## 未发布：V3 聊天工作区

- 新增 `/console/v3/` 的十一项页面入口，沿用已确认的 Sites 布局，以项目与会话导航、中央聊天和按需展开的上下文组织日常工作。
- V3 复用现有真实 API、会话与项目模块，保留流式响应、停止、审批、文件参考、本机能力及模型、Agent、工具、技能、运行和审计管理；登录后默认进入聊天。
- `/`、`/console` 和 `/console/` 默认跳转至 V3 登录页。`/console/v2/` 继续跳转至 V2 登录页，`/console/v3/` 可直接访问 V3。部署与验证范围见[实施账本](superpowers/progress/2026-11-21-console-v3-workspace-ledger.md)。

## 未发布的 Windows x64 桌面试装

- V2 聊天页接入原生文件夹选择、项目内会话和 SSE 首条消息，可在聊天页完成项目工具审批及续跑。
- 项目聊天默认「高风险时询问」，授权随 Run 固定。改文件、运行白名单命令及在线模型接收项目片段按当前模式判断，文件和命令继续受项目绑定与现有执行校验约束。
- Windows x64 MSI 随包提供 Java 21，启动本机回环服务，使用试装环境已配置的 JDBC。打包、启动与验证范围见[实施账本](superpowers/progress/2026-11-18-desktop-project-chat-delivery-ledger.md)。
- 0.1.2 预提交候选已在本机完成普通用户升级安装。演示项目验证了高风险询问下模型片段批准后继续 SSE、操作前询问下拒绝片段外发不发正文，以及完全访问下实际文件创建和白名单命令成功；结束进程再启动后项目绑定与消息历史可读取。提交对应的最终安装包须从推送后的干净源码重新构建，哈希记录在 `target/desktop-r2-evidence`，不随仓库内容自引用。安装版继续仅在 `127.0.0.1:18180` 监听。

## 未发布：已配对设备项目文件变更与命令纵切

- 本机客户端和服务端取消远端服务必须使用 HTTPS 的限制；配对来源、代次握手和 Server audience 接受部署显式配置的规范 HTTP 或 HTTPS 来源。HTTPS 仍使用 JVM 默认证书链与主机名校验，HTTP 仍受固定 audience、来源精确匹配、设备签名、根身份和持久见证约束。
- 通用本机客户端与设备项目保持独立开关；设备项目端点未装配时返回 `404`，客户端将其视为该队列为空并继续通用任务轮询。已用 Rocky Linux JDK 21 经 `http://192.168.0.159:8080` 完成真实配对、签名任务领取和 `local_client_network` Run。
- 修复通用本机操作超时后迟到结果回执被拒（HTTP 409）导致客户端退出的问题。客户端现在保留“不自动重试”提示并继续轮询后续任务；旧操作继续由服务端标记 `UNKNOWN`，不会重放。
- 增加设备选择前的本机来源及请求编号确认、Windows 系统目录窗口和有界超时；服务端在已签名请求中检查客户端能力，旧客户端升级前须先排空已领取的选择任务。
- 客户端连接中断时保留执行器并退避轮询，结果未确认时不自动重发；服务端接收重启后不带输出序号的终态回执时保留已核验输出与序号。
- 命令终态后重复停止改为设备状态查询，领取门禁只允许该只读任务，仍禁止重新启动或再次派发停止。
- 修复设备项目任务的一次性 `taskId` 解码、目录选择幂等登记和结果回报路径；列表/读取允许未使用的空搜索字段，搜索仍拒绝空词与 NUL。V29 会话外键列顺序与既有唯一约束保持一致。
- 补齐协议 5 Run 的首次持久化与消息/审批/历史派生入口的专用来源校验；设备项目页面沿用通用路由时仍发送专用行动头，缺失来源、功能关闭或来源降级继续拒绝。修复检查点升级测试的过期迁移数量断言，并增加双库命令版本竞争、唯一任务领取与 UNKNOWN 隔离验收。
- 设备项目来源时间统一为微秒，避免 JDBC 往返后快照误报来源不一致；历史读取使用长期来源见证，允许原主体在归档和运行快照清理后读取历史。审批页面使用实际 SSE 恢复接口，断流后保留错误编号并禁止重复提交。
- 项目页新增“服务端电脑 / 已配对电脑”来源切换；后者由目标 Windows 电脑上的用户确认目录，浏览器和 Server 不接收绝对路径。
- 协议 5 使用独立任务版本头；V29 增加设备项目、任务、加密变更操作、会话和 Run 来源表，任务队列保存固定 Run/会话及一次应用许可。
- 固定工具扩展为有界目录、脱敏文本、搜索、变更提案、HIGH 审批后的条件应用、条件撤销提案和状态查询；Apply 只接受 `operationId/version/digest`，不接受模型直接提交补丁或批准布尔值。
- 客户端在当前 OS 用户范围使用跨进程根锁、Windows 目录/文件对象身份和父子根冲突拒绝；变更按对象身份与原文 SHA-256 条件执行，写前保存私有 RUNNING 日志，部分成功保持 UNKNOWN，不自动重放。
- 脱敏预览若掩盖实际文件差异，后端审批提交会拒绝批准；项目页要求逐项读取精确预览后才能允许本次调用。
- 增加显式固定工具链命令的提议、精确 HIGH 审批、条件启动、有界输出、状态、停止和 UNKNOWN 人工对账；命令计划冻结可执行文件、argv、工作目录、环境及主要构建配置摘要，不继承客户端启动环境，并拒绝 Shell 和疑似凭据参数。
- Run 完成屏障在模型结束后继续等待所有已启动命令收敛，不占用 JDBC 事务或 HTTP 请求线程；可证明未创建的启动失败记 FAILED，可能已启动但无法确认记 UNKNOWN，超时先登记停止再保留根隔离，重复停止只查询权威状态。客户端以已观察进程树作为退出证据，重启把孤立运行回执收口为 UNKNOWN；无输出恢复回执保留服务端最后输出及序号。累计输出轮询不重复追加，JDBC 正确保留运行中空退出码，过期调度按原 Run 主体清理临时授权。
- T9/T17 补充验收：客户端缺见证时现在停止轮询并明确提示先执行 `init-fence-store`，不再只显示通用握手故障；真实强制终止客户端会随 Job Object 结束受管进程树，跨进程重启保留 `UNKNOWN` 且不重放。隔离 MySQL 上两个在线 Server 竞争同一过期归属时，仅一个实例取得恢复代次并把已确认 Run 安全收口。
- Rocky V29 双库、真实 glm-5.3 命令链、Windows 已观察进程树停止、客户端重启 UNKNOWN 恢复与对账隔离已有历史通过证据；R5 又在同一共享 MySQL 上验证两个在线 Server 的恢复代次竞争。Windows 原生选择与超时已有部分真实验证，生产 TLS/负载均衡多节点、实际注销/物理断电、完整文件竞争和浏览器窄屏矩阵仍未完成，功能默认关闭。

## 未发布：本机运行管理脚本

- 新增 `scripts/manage-local-runtime.ps1` 和 `scripts/manage-local-runtime.sh`，支持 `start`、`status`、`stop`、`restart`，默认管理 8080 服务端和本机客户端。
- Linux 脚本支持 `--client-state-dir` 和 600 权限 `--client-password-file`，使用 Python PTY 在客户端关闭终端回显后输入口令；已在 Rocky Linux 9.3、JDK 21、MySQL 8.4 上完成真实 `restart --build`、Flyway v28、设备配对和客户端签名挑战轮询验收。
- 已在目标 Linux 上用真实 DashScope `qwen-plus` 完成 `local_client_read_files` 业务链路：Run、单轮授权、操作排队/派发/完成、工具调用和客户端文件正文均核对成功。
- PowerShell 支持 `-Target server|client` 与 `-Build`；Bash 对应支持 `--target server|client` 与 `--build`。启动服务端后等待健康检查，停止时先关闭客户端且不删除配对身份。
- 已实测客户端 start/stop/restart、服务端幂等启动、构建重启和默认双端重启；脚本不输出密钥或数据库凭据。

## 未发布：本机客户端工具输入与网络审批修复

- `local_client_read_files` 不再使用 `oneOf` Schema；数字或模型适配器产生的数字字符串均可通过校验，客户端继续执行范围和动作校验。
- `local_client_change_files` 同步移除 `oneOf`；`expectedSize` 数字字符串可用于追加，客户端继续按动作校验必需字段和当前文件大小。
- 已通过 8080 真实 Run 验证一次本机追加审批和派发：测试文件从 `abc` 变为 `abcdef`，本机操作成功返回。
- 本机客户端 Run 的当前输入保留原始 URL 等精确工具参数交给模型，持久化消息、审批摘要、进度和日志仍脱敏；审批 URL 显示 `<已脱敏>` 而不是空值。
- 已在 8080 真实 Run 验证目录列举成功，以及本机客户端访问健康端点返回 HTTP 200 和 `{"status":"UP"}`；回归测试已补充。

## 未发布：本机客户端可执行 fat JAR

- `cm-agent-local-client` 的 `package` 现在同时生成普通薄 JAR 和 `cm-agent-local-client-<版本>-all.jar`；后者内嵌运行依赖并声明 `Main-Class`，可直接执行 `java -jar ... pair|run`。
- 本机客户端页已改为单文件分发：构建电脑需要 JDK 21 与 Maven 3.9+，目标电脑只需 JDK 21，不再复制 `target/classes`、`target/lib` 或源码。
- 已在 Windows JDK 21 验证 22 项客户端测试、16 项控制台资源测试、12 项 Node 页面回归及 fat JAR `help` 启动；真实配对、跨平台实机、远程 TLS 和生产安装包签名仍未验收。

## 未发布：项目会话三种本轮授权方式

- `projects.html` 选中项目后可创建会话并每轮选择“请求批准”“帮我自动批准”或“完全访问”；模式只绑定当前项目、Agent 和 Run，审批恢复沿用原 Run 快照。
- 项目文件应用、命令执行和命令停止在实际副作用前统一复核同一权威模式；完全访问自动授权单独审计，普通工具和未知操作不继承该模式。
- 修复运行正常成功时只删除项目授权检查点、未记录撤销审计的问题；成功、停止、拒绝、过期和失败现在统一幂等撤销。独立本机客户端仍用于远程 Server，与项目会话保持互斥。
- 已通过定向 Java/Node、真实 DashScope ReAct/Harness 三模式、Windows 浏览器项目页、实际文件/`javac` 与远端 MySQL 8.4 联合验收；Linux/macOS 桌面和远程 TLS/多实例仍未验收。Linux、macOS 实机缺口保留在工作包。
- 项目页现在直接列出 11 个固定 `project_*` 工具；当前 `8080` 实例已用 `测试Qwen` 和 `opencode-glm5.3-falsh` 在真实项目新会话中完成 `project_list_files`、`project_read_file` 的 `HELP.md` 读取，两个 Run 均成功并产生成对授权撤销与工具审计。

## 未发布：会话运行失败可见反馈

- 修复会话聊天将 FAILED 终态提示为“回答已完成”的问题；发送、轮询和审批恢复统一按真实业务状态显示结果，只有 SUCCEEDED 显示成功。
- 失败没有 assistant 正文时，消息区仍展示失败反馈与运行编号；刷新后保留失败标记，可按需读取服务端安全原因，读取失败可重试查询，不自动重发消息或工具。已有 errorCode/errorId 时沿用，未提供时不伪造。
- v2 全入口同步共享脚本版本；部署后刷新已打开页面。仅修改控制台，无 API、数据库或配置变更；模拟浏览器与实际登录验证边界见[账本](superpowers/progress/2026-10-26-chat-failure-feedback-ledger.md)。
- R1：后端模型 HTTP 失败不再统一替换成“Agent 运行失败”，现在返回并保存 HTTP 状态及结构化错误说明的脱敏、限长摘要，支持即时问答与“查看失败原因”读取相同内容。失败的即时结果及历史 Run 增加派生 errorCode/errorId；不新增数据库列。Server 屏蔽第三方传输 logger 中携带原始响应的 WARN，保留适配器安全诊断。此项需重启后端生效，旧记录无法恢复上游原文；R0 的“仅前端改动”边界至此调整。

## 未发布：Agent 模型名称跟随绑定配置

- 修复模型配置修改模型名称后，Agent 列表与详情仍展示创建时旧名称的问题；读取时按当前租户和配置 ID 解析最新名称，已有 Agent 无需重新保存。
- Server 准备运行时同步使用当前绑定配置的模型名称，避免页面与实际调用不一致；不回写历史 Agent 记录、不增加数据库迁移，保留嵌入式 SDK 显式指定模型名称的合同。需重新构建并重启 Server 后刷新页面，验证范围见[账本](superpowers/progress/2026-10-15-agent-model-name-sync-ledger.md)。

## 未发布：v2 全页面样式统一优化

- 统一登录与八个业务页的导航图标、标题、间距、控件、反馈和响应式规则；保留前轮Agent/模型页与1920宽屏适配。工具长地址与技能状态可读，运行引导更紧凑，聊天输入保持可见，审计新增局部滚动提示与键盘焦点。
- 新增同源workbench.css与SVG图标，九个入口共同加载；需要完整部署静态资源并刷新已打开页面。未改变API、权限、租户、审计、工具授权、技能发布或运行状态协议。实际测试和边界见[账本](superpowers/progress/2026-10-15-v2-console-polish-ledger.md)。

## 未发布：1920×1080 宽屏适配

- 模型配置页与Agent页新增1680px起的宽屏布局，内容上限1600px、列表320px；模型详情和表单并列，1920×1080首屏可完成配置，较小尺寸沿用原布局。
- 全部v2入口更新CSS版本2.3.4；仅前端样式变化，无API、数据库或凭据处理变更。当前验证见两页原工作包R1账本。

## 未发布：模型配置页样式优化

- 优化v2模型配置列表、详情、服务地址、模型发现及凭据说明分组，适配桌面、中屏与手机；编辑/删除移至标题区，既有业务回调不变。
- 修复同页表单锚点被跨页导航重载的问题，保留未保存输入；所有v2入口同步静态资源版本，更新后刷新页面。验证与边界见[账本](superpowers/progress/2026-10-15-model-config-page-polish-ledger.md)。

## 未发布：Agent 管理页样式优化

- 优化v2 Agent列表长名称、详情层级、提示词、技能绑定与表单布局，支持桌面、中屏和手机；编辑与删除移至详情标题旁，既有业务回调不变。
- 所有v2入口同步共享资源版本，保留v1、API、权限、租户、审计及数据库。静态资源更新后刷新已打开页面；证据与边界见[工作账本](superpowers/progress/2026-10-15-agent-page-polish-ledger.md)。

## 未发布：Harness 相关改动整体提交

- 2026-10-14按用户要求纳入受控Harness实现、V21、只读上下文、对应测试、实验源码、部署脚本及阶段工作包；AgentScope保持2.0.2、默认react，未推送或部署生产。
- 各阶段条目保留形成时的状态，包括当时“未提交”、V20/旧Run及待验收记录；最新采用范围见[模块说明](harness-module.md)和[接续账本](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)，不把历史快照当作当前排空证明。

## 未发布：Windows 本机 Harness 运行

- 用户改为本机运行；Windows JDK21/mysql开发profile、真实Harness及回环8080启动，数据库经独立SSH转发连接Rocky MySQL。沿用既有管理员和密钥，关闭不可达的可选Studio；Java/POM/YAML/迁移及默认react未修改。
- 健康、登录及现有DeepSeek无工具真实Run通过；前两次失败及审计保留，3个临时Agent停用。原库经正常V21启动门禁切为harness，173Run/22TEST全终态、检查点/待审批0；一项GLM配置上游余额不足，未证明全部模型或技能容器可用。
- 新增scripts/start-local-harness.ps1前台复现与CheckOnly，更新同路径R1工作包及运维说明。当前本机运行不等于Rocky生产部署完成；原生产任务移出当前范围、七Secret及真实恢复历史阻塞保留，未提交/推送。详见[接续账本R1](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)。

## 未发布：Rocky 生产装配准备

- 用户选择Rocky生产目标；新增scripts/rocky-harness非敏感配置、前置检查、启动脚本及说明。仅production、显式MySQL驱动、真实AgentScope，默认react，禁用bootstrap/dev fallback/fake/Studio，首次回环18086，不自动开放流量。
- 同一已验收候选包与5个旧CMA1密文已暂存/home私有目录，避开空间紧张的根分区；密文备份23096字节、两端摘要一致，尚未认证解密或验证独立密钥恢复。非rootJDK21/只读包/Docker组访问实测通过，Maven入口显式改为java，不依赖root缓存初始化。
- 前置检查缺七个生产Secret时拒绝，实际负例及排空SQL通过；未创建生产容器、应用账号、JWT或主密钥，未切换模式。不是生产启动或正式发布完成；源码仍未提交/推送，真实Secret供给与恢复/入口验收见[接续账本](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)。

## 未发布：已确认中断测试 Run 的受控收口

- 用户确认Rocky MySQL中8条历史RUNNING为中断测试；新增V21私有备份并实际副本验证审计阶段故障回滚、重复NOOP及排空后的模式往返。
- 使用现有Run/Audit仓储、精确ID/归属/原状态、模式/Run行锁与同一短事务，原库8条收口为FAILED，新增8条终态及8条修复审计；不重放模型/工具，原始输入输出消息、旧审计、其他Run与业务表不变。数据库已全部排空，模式仍react。
- 原库第一次操作因本机IDE的10个连接被拒绝而零写入；通过Spring Admin正常关闭上下文、释放入口和数据库连接后完成修复。IDE JVM未完全退出，未强杀或自动重启，未按mysql/bootstrap配置冒充生产部署；Harness启用仍等待应用目标及配置。无Java生产代码、依赖、YAML或迁移脚本修改，未提交、未推送，见[接续账本](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)。

## 未发布：Rocky MySQL 备份还原与 V21 迁移接续

- 用户明确正式数据集为Rocky MySQL `cm_agent`；私有V20逻辑备份已实际隔离还原，全表数据匹配。副本验证V21迁移及8条非终态阻止Harness切换，模式react保留。
- 原库使用既有Flyway正常补齐V21，全部业务表数据迁移前后相同；170条Run/22条TEST保留，8条历史RUNNING未强制终结。未修改迁移脚本、Java生产代码、依赖、YAML或默认react。
- 数据库还原证明不包含密文产物卷与独立密钥；旧Run安全收口、全部部署实例及正式配置仍待确认，未启动应用或启用Harness。未提交、未推送，证据和继续条件见[接续账本](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)。

## 未发布：时钟校准与 Harness 受控启用评估

- 2026-10-12恢复Rocky原chronyd离线时间源，取得新鲜NTP样本后校准系统与UTC RTC；系统显示已同步，waitsync校正量约1毫秒，chronyd active/enabled。没有变更时间源配置、重启虚拟机或停止无关容器。
- 补充运维时间校准和只读排空核查步骤，同步T6已完成事实。当前候选MySQL仍有8条RUNNING且迁移V20，PostgreSQL仅V1；正式目标、入口、全部实例和生产备份恢复尚未核实，因此暂不启用Harness。
- 无代码、依赖、接口、迁移或默认react改动，无业务记录修复或生产部署；未提交、未推送。当前结果和继续条件见[评估账本](superpowers/progress/2026-10-12-harness-controlled-enablement-ledger.md)。

## 未发布：T6 真实验收与旧包回退

- 关闭T5剩余Rocky验收，新增显式启用的真实Provider与实际二进制合同，不改变业务运行默认值。ReAct/Harness、DashScope原生及其OpenAI兼容接口8项真实协议合同通过；双策略/装配72项、控制台JS46项、双库迁移/模式3项与实际旧包回退2项通过。
- Harness中文控制台验证续聊、消息与审批SSE、HIGH审批恢复、实际停止、两协议Skill TEST与DOCX下载。TEST不修改正式发布或绑定；HTTP测试目标被Rocky解析为本地地址，安全策略按HTTP_TARGET_REJECTED拒绝。
- 新旧包显式repackage后在临时PostgreSQL16/MySQL8.4执行策略往返与Git基线6752bf8旧包回退，运行历史及V21保留。修正README中不支持审批/取消的过时说明，补充端点与打包/排空边界。
- 修复完整拒绝审批后表单残留“运行已暂停”的提示，按服务端终态显示拒绝/停止/失败/成功或新审批等待，保留主体/会话复核与一次写入门控；v2会话页使用app.js资源版本2.0.32，5项新回归与实体包浏览器复测通过。
- 默认仍react，AgentScope2.0.2、MCP与数据库结构未改变。未提交、未推送、未部署生产；证明范围及Rocky时钟偏差见[T6账本](superpowers/progress/2026-10-12-harness-t6-ledger.md)。

## 未发布：T5 只读工作区上下文

- 新增默认关闭的`cm-agent.workspace-context`，以管理员tenant/Agent映射读取显式私有文本，限制路径、编码、数量与字节；首次Run冻结并加密至现有检查点，审批恢复不重读源文件。
- 新增SDK可选参考快照和默认关闭的能力声明，保留旧构造器；两种策略把资料作为用户消息JSON数据，不授予工具权限或开放原生文件系统。HTTP/SSE有安全中文原因、稳定错误码与原Run编号。
- ASK保留原快照，终态/失败/停止在成功与文件发布前清理，严格失败不回退重跑；新增本地Windows、实际Harness/协议、身份/预算/注入/错误合同，两库/Linux验收已完成。
- 全模块打包、本地合同与Rocky双库/Linux安全目录验收通过；两库各29项、0失败/错误、Windows专属1项跳过。不替代真实Provider/浏览器/回退。依赖、迁移和默认react不变；未提交、未推送、未部署。当前证据见[T5账本](superpowers/progress/2026-10-12-harness-t5-ledger.md)。

## 未发布：T4 Harness 技能沙箱与产物合同

- 修复用户停止在途脚本时被误判为致命沙箱超时：只有同一可信 Run 已进入 `CANCELLING`、线程实际中断且关闭未附加失败时记录严格取消审计，待资源退出后交付 `CANCELLED`；普通超时、审计/状态读取及清理故障继续失败。
- 新增实际 Spring Harness、回环模型、固定 Python Docker、JDBC、AES-GCM 文件与 Web 下载集成合同，覆盖固定版本审批恢复、撤销、依赖授权、预算、防重、候选 TEST、成功发布、下载归属、密文损坏和停止清理。实测结果见 [T4 账本](superpowers/progress/2026-10-11-harness-t4-ledger.md)。
- 无新增接口、配置键、依赖或迁移；AgentScope 保持 2.0.2、默认 react，Skill/沙箱/文件开关仍由部署者显式启用。本轮不替代真实 Provider、浏览器、强杀进程或生产多实例验收，未提交、未推送、未部署。

## 未发布：T3 Harness 审批恢复、状态与停止合同

- 首次 ASK 的审批创建失败、决定通知失败和独立运行恢复前置失败进入统一补偿；关闭活动 Run 并清理同一发起主体的加密检查点，JDBC 使用共享运行短锁及短事务，严格清理失败保留原原因为 suppressed。
- 审批恢复先直接读取原检查点，避免 AgentScope 2.0.2 读取异常回退空状态掩盖数据库或密文损坏；ASK 后资源关闭失败也删除状态。默认槽只读探测返回空，匿名写入与删除继续拒绝。
- 以生产 Harness、回环模型协议桩、真实治理网关和加密 Store 验证多轮/重复/部分批准/撤权、对象重建、过期竞态与停止实际工具退出；JDBC 同时验证 PostgreSQL 16 和 MySQL 8.4。命令、结果与边界见 [T3 账本](superpowers/progress/2026-10-10-harness-t3-ledger.md)。
- HTTP/SSE、数据库结构、依赖和默认 react 不变；独立 Run/TEST 的非交互 HIGH 拒绝合同保持。单实例停止句柄、提交决定后崩溃无自动重放、真实外部 Provider/浏览器验收等限制仍需遵循现有运维说明。本轮未提交或部署。

## 未发布：T2 受控 Harness 执行策略与模式装配

- 新增生产隔离对象及 Harness 执行器，复用 ReAct 治理循环、审批/停止/固定 Skill 契约；私有工作区、拒绝型宿主能力与最终工具白名单关闭默认 `wait_async_results` 和原生宿主能力。
- 新增 `cm-agent.agentscope.execution-mode`，默认 `react`；可显式选择 `harness`，未知值启动失败，自定义 Runtime 仍优先。Adapter 的 Harness 依赖为 optional，Server 显式装配，全部 AgentScope 保持 2.0.2。
- 新增 PostgreSQL/MySQL V21 系统模式表及中文原生注释；模式改变须排空非终态 Run、TEST 和所有检查点，短事务行锁串行切换。相同模式重启可恢复审批，旧模式实例在凭据解析前拒绝，不自动重跑工具。
- 不改现有 HTTP/SSE、前端和 MCP 版本。旧二进制须全部停用；本轮代码交付不替代 T3–T6 的真实模型及完整生产验收。当前命令和证据见[交付账本](superpowers/progress/2026-10-10-harness-t2-ledger.md)。

## 未发布：无审批入口的高风险工具拒绝修复

- 开启 `cm-agent.agentscope.permission-enabled` 时，有持久化会话的 HIGH 工具继续按次审批；无会话 Run/TEST 的 HIGH 调用显式拒绝，避免 `DONT_ASK` 下显式 ASK 仍暂停且无人恢复。
- 原生拒绝发生在工具桥接器之前，适配器补充未授权工具记录并把 Run 映射为 `DENIED`；返回固定中文原因，清理检查点，拒绝日志关联 Run 编号，不记录原始参数或凭据。
- 该轮准入修复保持 AgentScope 2.0.2，生产当时仍使用 ReAct；Harness 最终白名单、空消息查询和私有工作区在独立实验验证。该轮没有新增配置键或数据库迁移，默认 `permission-enabled=false` 保持兼容；后续生产策略接入见上方 T2 条目。该轮证据见[实施账本](superpowers/progress/2026-10-10-harness-entry-hardening-ledger.md)。

## 未发布：会话聊天页面均衡优化

- v2 聊天采用独立消息滚动区与紧凑输入区，手机通过“会话与 Agent”展开历史列表；支持已加载标题过滤、时间分组、完整标题查看、正文与代码复制。
- 向上阅读暂停跟随，点击“回到最新”恢复；输入支持 Enter 发送、Shift+Enter 换行及中文组合输入保护。未确认输入只在当前页面内存保留；网络/5xx 结果未知先查询核对，不自动重发写请求。
- 空审批历史收为一行，历史读取失败自动展开具体错误；保留待审批、只读权限、停止等待与发送锁。其他 v2 入口仅同步共享资源版本，v1 与后台接口、数据库、配置不变；已打开页面需刷新一次。
- 自动化与模拟浏览器验收结果、真实输入法/模型验收边界见[实施账本](superpowers/progress/2026-10-10-chat-page-ux-delivery-ledger.md)。本次变更纳入本地提交，未部署。

## 未发布：会话聊天停止本轮

- v2 聊天新增停止及查询状态入口，`CANCELLING` 保持发送锁；实际退出后 `CANCELLED` 保留脱敏正文和中断提示，可继续新一轮，不续跑原回答。刷新通过权威查询找回原 Run，SSE 断开不等于停止。
- 原发起主体与 `agent:run` 授权后才能停止；等待审批时取消 PENDING、递增版本并清理检查点，旧批准不能恢复工具。批准后的原 Run 恢复 `RUNNING`，已接受决定保留只读历史。
- 独立停止信号阻止后续业务工具、技能读取和沙箱准入；已进入调用必须实际退出后才结束，严格基础设施失败不得降级为正常取消。已发生的外部副作用不回滚。
- 无配置键或 schema 迁移；需要整体更新服务端及控制台。首版仅支持单实例活跃句柄，无跨实例接管、重启自动补偿或独立 TEST 停止入口。新行为取代历史版本“不支持手动取消”的限制；验证与部署边界见[交付账本](superpowers/progress/2026-10-10-chat-stop-delivery-ledger.md)。

## 未发布：Windows 技能沙箱引导参数修复

- 服务端固定 Python 引导程序通过 Base64 包裹后交给 Docker CLI，修复 Windows Java 命令参数中的双引号被破坏、文件产物引导代码在输出 `CMA1` 前触发语法错误的问题。
- 覆盖 Windows → SSH 账号密码 → Rocky Docker 的非空 stdin 与 DOCX 文件帧回传；技能脚本和输入仍经 stdin，权限、隔离参数、输出预算、超时与清理策略保持原约束。
- 部署更新后的 Server 并重启后生效，无技能 ZIP、配置键或数据库迁移。实际验证和用户现场复验边界见[修复账本](superpowers/progress/2026-10-09-windows-sandbox-bootstrap-ledger.md)。

## 未发布：问答文件生成检查点容量修复

- 新增 PostgreSQL/MySQL V20：MySQL 的 `runtime_checkpoints.encrypted_payload` 扩为 `LONGTEXT`，PostgreSQL 保留 `TEXT` 并同步中文注释，修复大运行状态在检查点保存阶段触发字段长度超限的问题。
- 保留完整 AES/GCM 密文、旧数据及租户边界，不截断状态或关闭保存；JDBC 部署必须按流程应用 V20 后重试。文件下载仍需运行成功与既有授权，不因扩容提前放行。
- 双库升级、状态往返及 TXT 交付的实际结果见[修复账本](superpowers/progress/2026-10-09-checkpoint-payload-capacity-ledger.md)；真实模型原请求的复验与部署状态单独记录。

## 未发布：技能容量配置同步

- 纳入手工调整的容量值：ZIP 默认 4 MiB/硬上限 16 MiB，文件数默认 256/硬上限 512，单资源默认 256 KiB/硬上限 1 MiB，单 Run 累计读取及沙箱准备预算 16 MiB。
- 解压总大小 4 MiB、Run 快照准备 8 MiB、累计读取尝试 32 次保持；导入、准备和累计读取预算仍分别检查。同步默认/硬边界测试、沙箱累计预算回归及配置表；不增加配置键或数据库迁移。

## 未发布：数据库诊断日志修正

- 数据库失败日志新增 SQLState、厂商错误编号、原始 JDBC 异常类型与固定中文原因，保留脱敏后的原因链、附加异常及 JDBC 后续异常。
- 长度超限、唯一/非空/外键约束等按编号分类；SQL、参数、重复值、失败行与凭据不进入日志。未知原因保持固定脱敏说明，异常图设有循环与体积限制。
- 不改变前端错误响应、配置或数据库结构。验证证据见[诊断修正账本](superpowers/progress/2026-10-08-jdbc-diagnostic-ledger.md)。

## 未发布：技能长描述导入修复

- 新增 PostgreSQL/MySQL V18，将 `skill_versions.description` 从 500 扩为 1024 个字符，对齐 ZIP 解析器的描述约束，修复部分原版文档技能解析通过后版本写入失败的问题。
- 保留既有版本、摘要、资源和候选/发布指针；没有修改历史迁移或截断技能描述。JDBC 发布需按流程应用新迁移，修改资源大小配置不能替代数据库升级。
- 验证与生效边界见[修复账本](superpowers/progress/2026-10-08-skill-import-description-ledger.md)。

## 未发布：控制台技能版本升级

- v2 技能详情新增“上传新版本”，复用已有 multipart 双指针候选接口。ZIP 内技能名称保持一致，新内容形成递增候选版本；相同摘要复用，上传不自动试运行或发布。
- 区分列表栏“导入新技能”和详情内升级；显示真实版本号、中文历史状态、候选与正式版本。新增权限复核、重复/迟到保护、冲突与断线恢复提示，保留沙箱端点视图。
- 修复从其他页面进入技能页缺少沙箱页签、返回技能页复用旧组件导致内容与刷新不同；统一入口依赖，导航时释放旧实例，清空未提交凭据并拒绝迟到响应更新新页面。
- 无接口、数据库或部署配置变更；更新控制台静态资源后生效。验证及浏览器原生文件上传限制见[本轮账本](superpowers/progress/2026-10-08-skills-version-console-ledger.md)。

## 未发布：远程 Docker SSH 账号密码认证

- SSH新增可选`sshAuthType=PASSWORD`，旧省略仍为`KEY`；主机用户名/密码与严格known_hosts配套，不支持Registry或daemon HTTP Basic认证。
- 密码通过JSch 2.28.7内存会话到固定Docker Unix socket，不进入子进程参数、环境或生成文件；不回退私钥、本地或重试旧密码。保留既有私钥/TLS传输。
- 控制台增加认证选择与掩码只写输入，类型切换需完整新材料及凭据写权限；凭据省略仅同类型保留，轮换失效探测，在途连接仍固定。
- PostgreSQL/MySQL新增V17认证类型及中文注释，V16旧端点升级默认KEY。混合版本实例不能管理PASSWORD端点，应统一升级后启用；主密钥、租户、审计与既有隔离限额保持。
- 实际验证与平台证据见[账号密码认证账本](superpowers/progress/2026-10-01-remote-docker-password-auth-ledger.md)。本轮未部署。

## 未发布：R1 租户沙箱端点与远程 Docker

- 新增无 Spring/JDBC 的后端 SPI、统一限额注册器和固定连接生命周期。Docker 支持显式 LOCAL、SSH 严格主机身份验证与双向 TLS；当前调用执行/清理固定原主机，不自动重放或回退。
- 新增本租户端点 API、独立读/写/删除/探测/凭据权限与严格审计。默认选择要求当前配置版本探测通过；轮换或更新后重新探测，停用/删除在交付阶段复核。
- SSH/TLS 材料使用独立部署主密钥 AES/GCM 加密，绑定租户、端点及凭据版本；响应不回显明文/密文。V16 两库新增端点及默认表、中文原生注释、tenant 组合外键和 CAS/租户锁。
- v2 技能页增加端点列表—详情—操作视图，支持保存→测试→默认、轮换、删除、失败保留普通表单与错误编号。原技能导入、发布、Run/TEST 治理与容器隔离保持兼容。
- 显式连接不读取全局 Docker/SSH 配置。旧远程 DOCKER_HOST 须迁移为 SSH/TLS；缺失沙箱主密钥拒绝管理写入。部署前需授予管理角色新增权限、准备可信镜像和目标允许列表；没有跨主密钥自动重加密、跨实例执行接管或非 Docker 后端。实际验收见[本轮账本](superpowers/progress/2026-09-30-skill-sandbox-ledger.md)。

## 未发布：技能 Python 容器沙箱

- 新增默认关闭的 `cm-agent.skills.sandbox` 策略和受治理 `run_skill_script` 工具；仅执行当前 Run 固定版本中已登记的 Python 脚本，支持同版本文本资源与有界 stdin。开启后导入白名单自动补入 `.py`，能力接口新增执行开关、语言与限额字段。
- 执行前后校验可信租户、主体、运行状态、快照与撤销权限，复用读取预算与准备记录；同一调用标识拒绝重复执行。准备记录表示资源交付沙箱，执行终态通过 `SKILL_EXECUTE` 审计与 Run 状态确认。容器在短数据库事务之外运行，严格审计失败不会继续执行或交付成功输出。
- 容器默认禁网、非 root、只读根文件系统、无宿主挂载，限制 CPU、内存、PID、时间和输出；失败包含稳定错误码和 `errorId`，不返回 Python traceback。Linux 部署需要 Docker CLI、可用 daemon 和预拉取的可信 Python 镜像；不回退宿主解释器。共享宿主内核，处理不可信代码时应采用强化 runtime 或独立执行主机。
- 资源准备使用独立 `SANDBOX_PREPARED` 状态，不计作成功模型读取或放行 TEST 发布门禁。V15 分别维护 PostgreSQL/MySQL 的状态字段中文原生注释，不改变表结构；旧服务无法解析该新状态，写入沙箱准备记录后应使用同版本实例，回退旧版本前需评估兼容性。

## 未发布：A 批次审批主动过期

- 增加会话与独立 TEST 过期扫描，默认开启、间隔 30 秒、批次 50；V14 添加扫描索引，不升级依赖。系统主体不借用用户权限，不调用 Runtime 或外部工具。
- 统一过期条件竞争和 JDBC 短事务：EXPIRED、等待 Run DENIED、检查点清理、关联 TEST FAILED 与严格审计同成同败。memory 复用技能工作单元但不提供跨仓储回滚。已批准或已恢复运行不被扫描误收口；失败候选有脱敏诊断并在后续遍历重试。
- TEST 控制台提交失败后先锁定旧入口，通过只读查询恢复权威结果；新增刷新试运行状态，终态不能继续决定，保留 v1/v2 兼容。
- 修复发布/回滚路径参数对编译元数据的依赖、新 TEST 沿用旧发布按钮，以及 MySQL 秒级时间舍入造成快速 Run 完成失败；均由本轮端到端或双库验收发现并补回归。
- 跨实例执行租约、已批准未知结果的自动恢复、外部副作用恰好一次仍未提供。实际验证与未执行项以[本轮账本](superpowers/progress/2026-09-30-approval-expiry-a-ledger.md)为准。

## 发版状态（截至 2026-09-28）

父 POM 版本仍为 `0.1.0-SNAPSHOT`，本文件仍是待发布草案，尚未标记正式版本。基于代码提交 `8fb2c15` 并补齐三处测试上下文后，Rocky Linux 上使用 Maven 3.9.9、JDK 21 和 Testcontainers 执行 `mvn -q test` 通过：80 个 Surefire 测试报告共 497 项，失败 0、错误 0、跳过 0。首次运行暴露的 9 个夹具错误已由 `AgentScopeRuntimeConfigurationTest`、`ApplicationProfileConfigurationTest` 和 `ConsoleSmokeTest` 的测试配置修正；该结果不替代真实模型、浏览器及发布流程验收。

本轮运行验证了 PostgreSQL 16 与 MySQL 8.4，并成功执行 V1–V13 迁移；Flyway 对 MySQL 8.4 输出高于已测试支持版本 8.1 的提示。依赖树另确认 MCP 示例解析为 AgentScope Core/Redis 扩展 2.0.2 与 MCP SDK 0.17.0；Testcontainers BOM 声明 2.0.5，但实际解析版本为 1.21.0，本轮测试通过的是 1.21.0。发正式版本前仍需确定版本号，并完成真实模型、浏览器和发布流程的验收；Testcontainers BOM 与实际解析版本差异也应由维护者确认预期。

## 未发布：Skill 候选发布、依赖预检与 TEST Run

- 技能版本改为候选与正式发布双指针；上传不会改变正式 Run，发布与回滚均追加不可变事实。新绑定默认 `FOLLOW_PUBLISHED`，可用乐观锁修订切换为固定曾发布版本；已有 Run 继续使用自己的版本和依赖快照。
- 新增工具依赖声明、租户内逻辑映射、结构/Agent/发布预检、`POST /api/skills/{skillId}/trials` 指定版本试运行，以及发布和回滚接口。`TEST` Run 不创建会话或消息，但沿用真实模型、工具授权、风险审批和审计，因此可能产生外部副作用；只有目标技能实际读取且映射修订未漂移的试运行能满足发布门禁。
- V13 为 PostgreSQL/MySQL 增加发布、依赖、预检、试运行与快照所需结构及中文注释。v2 技能详情新增候选、依赖映射修复、结构预检、试运行、版本历史和回滚；Agent 详情可选择跟随正式发布或固定历史版本。控制台只展示服务端脱敏结果、错误码与 errorId，不自动授权工具或自动发布。
- 修复 TEST Run 高风险工具审批恢复：控制台可按 Run 读取并逐项处理待审批请求；审批创建失败或过期时服务会关闭 Run、删除加密检查点并记录审计。审批恢复前重新复核必需依赖工具的启用与授权状态，且关闭 `cm-agent.skills.enabled` 时不能再创建试运行。
- 修复技能发布工作区的预检状态展示字段不匹配，并显式指定试运行控制器 UUID 路径参数名称，避免运行时因编译参数元数据缺失而返回 400。test profile 浏览器复验确认预检通过、试运行进入 Fake Runtime 并以 `NOT_TRIGGERED` 保持发布门禁关闭；不代表真实模型或正式发布验收。
- 技能管理页的指定版本试运行将“目标 Agent ID”改为 Agent 下拉选择，只展示当前租户中已启用且具有有效 ID 的 Agent，并显示名称与模型；页面按 `agent:read`、`agent:run` 权限及加载结果给出可操作提示。仍使用既有 Agent 列表与试运行接口，服务端继续负责最终权限和状态校验，不改变 API、数据库或授权语义。
- 试运行接口在原有 `runId`、门禁状态与审批信息之外新增脱敏 `preview`，包含 Run 状态、最终输出/错误、时间和最小化工具调用摘要；开始试运行、审批恢复后的响应及有权读取的试运行详情均返回该预览。v2 技能页安全展示状态、输出、错误和工具调用摘要，恢复页面时可重新加载结果；原始工具输入、租户/主体标识及工具调用 ID 不进入预览，不改变 TEST Run 的真实执行与发布门禁语义。

## 未发布：OpenCode Go 消息协议兼容

- 修复 AgentScope 2.0.2 默认发送消息级 `name` 导致 OpenCode Go 返回 HTTP 400 的问题。仅在
  `OPENAI_COMPATIBLE` 基础地址精确匹配 `opencode.ai` 的 `/zen/go/v1`（可带末尾 `/`）时省略该字段；
  工具名称、参数、正文、原始消息和既有运行会话头保持不变。其他网关与 OpenCode Zen 不受影响。
  无依赖升级、配置项、API 或数据库变更，部署后需重启服务。

## 未发布：Skill 受治理加载

- 新增文本型 Skill：ZIP 接受 `SKILL.md` 与配置开放的文本资源，默认停用；定义、不可变版本、资源、Agent 绑定、Run 快照和读取记录在 memory/JDBC 合同中保持 tenant 隔离。新 Run 固定版本，停用、解绑或访问纪元变化会阻止旧 Run 继续读取或审批恢复。
- 新增技能管理和绑定 API，以及控制台“技能管理”页面。页面支持 ZIP 导入、详情、启停和固定版本资源预览；Agent 详情支持绑定已启用技能，运行详情只显示读取元数据与错误编号，不展示正文。`skill:read`、`skill:write` 与既有 `agent:*` 权限由服务端共同校验，绑定不授予业务工具权限。
- AgentScope 2.0.2 原生 SkillBox 使用只读内存映射与受治理读取桥接。模型只能按 Run 快照读取登记路径，读取前后均核验预算和撤销状态；原生加载器、审计或持久化基础设施失败会中止运行，不能伪装成普通工具文本。
- 新增 PostgreSQL/MySQL 方言 V12 技能表与历史 Run 空快照回填。部署前先备份并完成 Flyway 迁移；生产以 `cm-agent.skills.enabled=false` 起步，完成权限、容量和模型上下文验证后再显式开启。完整配置和排障步骤见 `docs/configuration.md` 与 `docs/operations.md`。

## 0.1.0-SNAPSHOT：阶段3真实 AgentScope Runtime

本快照在阶段2生产持久化与安全收口基础上，接入 AgentScope Java 2.0.2 真实 Runtime。第一阶段底座和阶段2的 JDBC/Flyway、安全、多租户、权限与严格审计边界继续保持。

- 新增消息一等公民的持久化会话：Core 提供 Conversation、ConversationMessage 和有序内容块合同，文本、工具调用与工具结果以脱敏快照保存。新增 `/api/agents/{agentId}/conversations` 会话/消息分页、同步发送和 SSE 发送接口；续聊使用最近 40 条、最多 60,000 字符的完整消息窗口，原 Run API 与 `AgentRunResult` 保持兼容。
- 新增 PostgreSQL/MySQL 方言 V10，扩展 `conversations.updated_at` 与消息 sequence、发送方、内容块 JSON、关联 runId，补齐中文数据库注释、租户索引、会话内 sequence 唯一约束和 Run 外键。memory 模式同步提供仅用于本地和测试的会话仓储。
- AgentScope Adapter 从最终 `Msg` 映射安全的 TEXT/TOOL_USE/TOOL_RESULT 块，会话使用 conversationId 作为 sessionId；会话 SSE 使用 `started`、`message-started`、`delta`、`completed/error` 生命周期事件。控制台运行页新增会话选择、新建会话、历史回放和连续发送。

### 本次变更

- 修复 OpenCode Go 的真实运行兼容性：当 `OPENAI_COMPATIBLE` 基础地址主机精确为 `opencode.ai` 时，模型传输层自动携带供应商必需的 `x-opencode-session`，值绑定服务端已创建的 `runId`，同 Run 重试保持一致；不新增可由客户端提交的自定义 Header 配置，其他兼容网关不受影响。同时将 AgentScope 2.0.0 在可信 `RuntimeContext` 绑定前的无用户默认状态槽读取视为未命中，继续拒绝所有无可信身份的检查点写入、删除和非空非法身份访问，消除误导性运行告警而不放宽租户边界。

- 模型配置 v2 页面新增显式“获取模型列表”：服务端新增草稿和已保存配置两条发现接口，统一返回去重、排序且受上限约束的模型 ID，页面支持候选选择和手工输入回退。发现请求仅由服务端发起，已保存密钥只可用于原配置地址；请求禁止重定向，默认仅放行 OpenAI 与 DashScope 官方主机，并受 5 秒、128 KiB、200 项限制。新增 `MODEL_DISCOVERY_*` 错误码、审计事件和同一 `errorId` 的诊断日志，不新增数据库迁移或目录缓存。

- 补齐会话审批历史回显：新增 `GET /api/agents/{agentId}/conversations/{conversationId}/approvals/history`，按决定时间/审批 ID 游标分页，要求 `agent:read` 并隔离 tenant、Agent、会话。前端把待审批和只读历史分开；同 Run 多轮决定按消息关联，未匹配当前消息窗口的记录在历史区展示，支持重新进入回显、加载更早和失败重试。历史不提供批准按钮，也不触发工具执行或自动过期处理。复用既有 V11，无新增迁移或配置；跨重启保存要求 JDBC。Node 历史回归及 Rocky PostgreSQL/MySQL 专项测试通过，真实浏览器及进程重启验收仍待完成。

- 优化聊天页人工确认：增加仅本次授权和参数核对说明、逐项决定汇总及结果明确的提交按钮；批量按钮明确只改变选择，单项不显示批量操作。提交、接受、恢复和未知结果分别提示，终态详情折叠；内存草稿绑定审批版本/调用快照，退出或快照变化失效。新增只查询的“刷新审批状态”入口，保留错误编号、防重复提交及纯文本参数展示。仅前端变化，不调整权限、API 或数据库；真实浏览器视觉和焦点验收待完成。

- 新增 AgentScope Permission System 在线审批：桥接工具统一继承 `ToolBase`，`cm-agent.agentscope.permission-enabled=true` 时 HIGH 工具按具体 `toolId + toolCallId + 输入哈希` 在治理网关前进入 ASK，Run 状态变为 `WAITING_APPROVAL`；聊天 SSE 发送 `approval-required`，审批接口按全部明细原子接收允许/拒绝决定，并使用原发起主体从加密 AgentState 恢复。审批者必须是运行发起人且同时拥有 `agent:run` 和新增 `agent:approve`；恢复执行仍重新校验 tenant、ToolGrant 和工具启用状态，同名替换工具不能继承旧批准。每轮 ASK 前已执行的工具记录会保存，恢复预检失败尝试终结 Run、清理检查点并审计；接口与日志使用相同错误编号，受控拒绝和内部故障分别记录脱敏 WARN/ERROR。控制台支持刷新恢复、纯文本参数、多工具决定、旧会话响应隔离和异常后的权威状态查询。新增 PostgreSQL/MySQL V11；功能默认关闭，有效期默认 15 分钟、最大 24 小时。主动过期扫描、崩溃自动接管和完整浏览器端到端验收尚未交付，详见运维说明。

- 会话聊天页新增类似 AgentScope Studio 的可折叠“执行过程”：实时展示模型实际产生的完整思考块以及工具调用准备、执行和终态；工具桥接器以实际进入治理网关的调用为唯一来源，即使 AgentScope 最终消息未保留工具块，历史消息和 SSE `progress` 仍会关联展示入参、返回值（或受控错误）及服务端耗时。所有展示载荷均由服务端脱敏、限长后才会持久化或发送到浏览器，绝不传递原始参数、原始结果或凭据；思考块只用于可观察性展示，不会作为后续轮次提示词重新注入模型。原有 Runtime 实现通过默认重载保持兼容，不新增数据库迁移；已写入 `THINKING` 内容块后，回滚到不认识该枚举值的旧版本前应先确认历史消息兼容策略。

- v2 控制台新增独立“会话聊天”页：可按 Agent 创建、切换和继续持久化会话，历史消息、受控工具摘要和模型回答以聊天形式呈现；发送通过既有会话 SSE 实时追加文本，完成后以服务端持久化消息为准刷新。该页面复用现有认证、租户隔离、`agent:read`/`agent:run` 权限、审计和错误编号，不新增 API、数据库迁移或消息编辑/删除能力；原运行记录页继续用于运行调试、历史和工具调用回看。

- 新增可选的 AgentScope Studio 开发期调试集成：`cm-agent.agentscope.studio.enabled=true` 时，服务通过 AgentScope 2.0.2 的进程级系统 Hook 将 Agent 消息转发至 Studio。Studio 地址、项目和服务实例 Run 名称均可配置；严格生产 profile 会拒绝启用，且不改变 CM Agent 的 Run、审计、权限或租户隔离语义。

- v2 运行记录页改为流式输出：新增 `POST /api/agents/{agentId}/runs/stream` 同源 SSE 接口，依次发送 `started`、已脱敏的 `delta`、`completed` 或包含稳定错误码和 `errorId` 的 `error` 事件。AgentScope Runtime 转发最终回答的文本块增量，不发送思考过程、工具参数或工具原始输出；连接断开不取消后端运行，运行记录、工具调用和审计仍按既有终态流程落库。原 `POST /api/agents/{agentId}/runs` 保持不变，以兼容现有 API 调用方。
- Agent 管理新增 `PUT /api/agents/{id}` 与 `DELETE /api/agents/{id}`：创建和编辑请求使用当前租户的 `modelConfigId`，服务端仅接受已启用配置并从配置读取实际模型名称；删除需要新增的 `agent:delete` 权限，会自动移除无历史 Agent 的工具授权并写入严格审计。已有会话或运行历史的 Agent 返回明确 `409 Conflict`，不可级联删除历史，应通过编辑接口停用。v2 控制台新增模型配置下拉选择、编辑、删除确认和冲突提示；v1 旧请求的 `modelName` 仅在当前租户唯一匹配一个已启用配置时暂时兼容。
- 新增租户级模型配置管理 API 与 v2 控制台页面：`GET/POST /api/model-configs` 和 `GET/PUT/DELETE /api/model-configs/{id}` 分别使用 `model:read`、`model:write`、`model:delete` 权限，创建、更新、删除写入严格审计；删除仍被 Agent 引用的配置返回明确 `409 Conflict`，启动初始化器维护的系统默认配置不可删除但可停用或更新。创建请求必须写入 API Key，更新可轮换 API Key；服务以 AES/GCM 加密后写入数据库，所有响应均不回显密钥。新增 PostgreSQL/MySQL 方言 Flyway V9，仅更新密文字段的中文数据库注释。
- 新增 Flyway V8 数据库注释迁移，为现有 18 张业务表和 135 个字段补齐中文原生注释；PostgreSQL 与 MySQL 使用同版本方言脚本，由统一 Flyway 配置按 JDBC 元数据选择，迁移测试逐表、逐字段阻止后续注释遗漏。
- 新增示例模块 `cm-agent-examples/dashscope-mcp-agent`：演示 AgentScope Java 智能体使用内置 `McpClientBuilder` 以 Streamable HTTP 协议连接外部 MCP 服务（示例地址 `http://localhost:8088/api/mcp`）、注册其时间查询等工具，并由阿里云百炼 DashScope `qwen3.7-plus` 模型驱动 `ReActAgent` 自动决策调用。示例通过独立 `main` 方法运行，不依赖 CM Agent Server，也不经过其租户隔离、权限与审计链路；模型 API Key 从 `DASHSCOPE_API_KEY` 环境变量读取，本项不改变生产 API、数据库 Schema 或现有工具治理语义。该模块单独锁定 `io.modelcontextprotocol.sdk:mcp-core`/`mcp-json-jackson2` 为 `0.17.0`（与 `agentscope-core:2.0.2` 当前构建中的 MCP 客户端依赖一致），避免与父 POM 为 `cm-agent-server` 自身 MCP Streamable HTTP Server 管理的 `2.0.0` 版本发生二进制不兼容（`McpSchema.Tool#inputSchema()` 返回类型不同导致的 `NoSuchMethodError`）；不修改父 POM 的 `mcp.version`，不影响 `cm-agent-server` 现有 MCP 端点。
- 新增面向开发者的 LOCAL 与 HTTP 工具开发指南；完善可运行的 LOCAL `echo`/`add` 多工具示例，并新增通过公开 REST API 创建和调试 HTTP 工具的客户端示例。本项不改变生产 API、数据库 Schema 或现有工具治理语义。
- 新增动态 HTTP 工具：支持 GET/POST、嵌套 JSON Schema、本地引用、JSON Pointer 参数映射、缺失/null 默认值、PATH/QUERY/HEADER/BODY 目标及 `secret/...` Header 引用；创建与配置保存保持原子性和租户内工具名称唯一。
- 动态 HTTP 工具统一使用扁平 `parameters` 定义：由 `id + parentId` 表达对象和数组关系，顶层 `requestLocation` 直接声明 PATH、QUERY、HEADER、BODY 或 BODY_ROOT，服务端自动生成输入 Schema；不再接收或执行 `inputSchema + parameterMappings`、`sourcePointer`、`targetPointer` 或 `nodeRole`，并通过 `BODY_ROOT` 支持 `[{"p1":"v1"}]` 一类根数组请求。
- HTTP 工具允许提交空 `parameters: []`，用于没有 PATH、QUERY、HEADER 或 BODY 输入的接口；服务端为其生成禁止额外字段的空对象 Schema，调用输入固定为 `{}`。
- 新增受治理 HTTP 执行器，默认关闭并要求主机白名单；执行时校验 SSRF 风险地址、同源重定向、总超时和响应上限，输出经过结构化脱敏。部署仍需以 egress 防火墙、受控 DNS 或代理防御 DNS TOCTOU。
- 新增默认关闭的 MCP 2.0 Streamable HTTP 服务端点。启用时必须配置 Origin/Host 白名单，端点保持 JWT 认证、`tool:mcp:invoke` 授权、多租户目录隔离和严格 MCP 调用审计；每个请求无状态构建并在完成后关闭 transport/server。
- 新增 MCP 发布/取消发布与 HTTP/LOCAL 单工具调试。调试需要 `tool:debug`，HIGH 风险工具要求完全匹配的名称确认；发布管理需要 `tool:grant`。取消发布、禁用或配置漂移会在下次 MCP 调用立即生效。
- 工具调试失败响应不再统一隐藏为“工具调试失败”：控制台显示经过脱敏的具体原因、稳定错误码和错误编号；服务端使用同一错误编号记录租户、工具、状态及脱敏诊断信息，未分类异常只在后台保留脱敏堆栈。
- REST 失败响应统一新增 `errorId`，并通过 `X-Request-Id` 回传调用关联编号；控制台在 `5xx` 响应含有结构化消息时展示消息、错误码和错误编号。Agent 运行、受治理工具调用及 MCP 工具调用失败也统一写入脱敏诊断日志，便于按运行、工具调用和租户上下文定位。
- 新增工具编辑、删除与 Agent 解除关联：编辑和解除关联需要 `tool:grant`，删除需要 `tool:delete`；仍被 Agent 引用的工具返回明确的 `409 Conflict` 且无副作用，必须先在 Agent 详情确认解除关联。已有调用历史的工具返回另一条明确的 `409 Conflict`，保留工具定义、运行历史、调用记录和审计链路，控制台不会将其误判为可解除的关联冲突。
- 工具编辑保持工具 ID、租户、类型和创建人不变，LOCAL 工具不可改名。HTTP 工具编辑必须提交有效 HTTP 配置，其他类型拒绝 HTTP 配置；已发布 LOCAL 工具可保持或取消原 MCP 发布状态，未发布 LOCAL 工具仍通过独立发布操作管理。
- 工具更新接口直接返回本次写命令提交的定义、HTTP 配置与发布状态快照，不再在成功审计后重新查询，因此同一工具的并发更新不会互相污染响应，也不会因随后删除而把已成功更新误报为 `500`。
- 成功删除采用安全软删除：管理面立即不可见并释放原名称，但保留工具定义墓碑作为 `tool_calls` 外键锚点。删除前已开始的调用即使在解除关联和删除后才持久化，仍会完整进入运行历史；已有调用历史的删除 `409` 语义保持不变。
- 非生产 MySQL 固定目录的内置 LOCAL 示例删除后可按固定租户、固定 ID、原名称和类型受控原位恢复，安装与审计保持同一事务；普通工具保存不能复活墓碑，PostgreSQL、MySQL 与 memory 的主键语义保持一致。
- Agent 工具关联的内存更新采用原子变更，JDBC 更新在同一事务内锁定 Agent 行；授权、撤销和审计共享事务边界，避免同一 Agent 的不同工具在多实例并发下发生丢失更新。工具更新与删除统一锁定工具行，更新命中零行时返回明确的不存在响应。
- 轻量控制台升级为面向使用者的可操作管理控制台，采用独立登录页、左侧导航、能力总览和分模块管理布局。
- 控制台新增版本化多页面入口：根路径默认跳转到 `/console/v2/login.html`，v2 将登录、总览、Agent、模型配置、Tool、运行和审计拆为七个独立 HTML 页面；原始 `index.html` 不删除，并继续通过 `/console/v1/` 提供。v2 使用仅作用于 `/api` 的 `HttpOnly`、`SameSite=Strict` 会话 Cookie 恢复刷新认证，并在当前文档内加载独立 HTML 以兼容嵌入式浏览器；JWT 只短暂保留在当前页面内存，不写入浏览器存储或 URL。修复了 `body[data-page]` 被误绑定为导航按钮、点击登录时未认证概览请求与登录请求竞争并回跳的问题；退出接口会立即清除 Cookie，用户名和密码不落地。
- 控制台覆盖当前用户、Agent 列表/详情/创建、Tool 列表/创建/编辑/删除/授权与解除关联、Agent 执行、运行历史/详情/工具调用和审计游标分页；健康检查与 OpenAPI 作为辅助入口。
- HTTP Tool 注册与编辑表单改为树形参数编辑器，支持在 OBJECT/ARRAY 节点内直接添加子参数并按层级缩进展示；页面根据 `parentId` 还原树，提交时自动转为扁平参数数组。表单同时提供类型、请求位置、默认值、示例值及包含 PATH、QUERY、BODY_ROOT 根数组的完整示例，并已移除旧版 Schema 与映射入口。
- v1 控制台继续使用页面内存令牌；v2 使用前端不可读取的会话 Cookie 恢复刷新认证，并只在当前文档内存中保留登录令牌。两个版本复用统一 `401` 失效处理和纯文本 DOM 渲染，不使用 `localStorage` 或 `sessionStorage` 持久化 JWT、用户名或密码；补充窄屏响应式布局和键盘焦点样式。
- 控制台仍不提供手动取消、消息编辑/删除、会话归档、自动摘要、无人值守暂停、长期审批规则或独立审批中心。
- `agentscope.version` 升级到 `2.0.0`，接入 OpenAI Compatible 与 DashScope Provider，提供同步单轮 ReAct 运行。
- 通过 `tenantId + modelConfigId` 调用 `ModelCredentialProvider` 获取模型凭据；默认实现从数据库读取 AES/GCM 密文并在运行时解密，`model_configs` 不保存明文 API Key。
- 生产 profile 使用 `fake-runtime-enabled=false` 与 `agentscope-enabled=true`；fake runtime 继续仅服务本地和测试。
- 工具每次调用重新授权并记录严格审计，endpoint 元数据不自动执行；模型、工具 timeout 和 Provider 故障按固定结果语义收口。
- 非生产 `mysql` profile 为固定 bootstrap 示例租户 `00000000-0000-0000-0000-000000000001` 新增固定 `echo`、`add` LOCAL 示例目录与控制台显式安装入口；其他 tenant 的目录为空且安装返回 `404`。启动只在当前 JVM 注册固定 Java 执行器，示例租户中具有 `tool:grant` 权限的主体操作后才写入 MySQL；工具摘要新增仅表示注册快照的 `runtimeReady`，实际调用仍重新执行治理校验。该入口不支持动态代码，正式业务 LOCAL 工具仍须在同一 Server JVM 中注册 `ToolExecutor`；不新增数据库 Schema 或 Flyway 迁移，`prod`、`production`、`supabase` 不启用此能力。

- Run、ToolCall、Audit 接入 JDBC Repository，并保持每次读写的 tenant 隔离。
- 通过 Flyway 新增 `V2__add_runtime_query_indexes.sql` 和 `V3__add_tool_calls_created_at_index.sql`，为运行、工具调用和审计查询增加租户范围索引。
- Run 启动与完成采用两段式持久化：启动阶段记录 `RUNNING` 与启动审计，完成阶段更新结果、写入 ToolCall 并记录完成/失败审计。
- Run 和 Audit 查询支持有界 cursor 分页；Run 详情返回同 tenant 的 ToolCall。
- 审计写入失败保持严格语义，API 返回 `503 Service Unavailable`；错误、输入、输出和日志经过敏感信息脱敏。
- 收口 JWT secret、profile、bootstrap admin、生产 JDBC 和错误响应边界；`production`、`prod`、`supabase` 必须使用 JDBC，禁用 bootstrap admin 和开发 JWT fallback。
- 公共 `application.yml` 不再默认选择 `local`；部署应通过 `spring.profiles.active`，`CM_AGENT_PROFILE` 仅作为兼容选择器。

### 数据库迁移影响

- 不修改已经发布的 `V1__init_schema.sql`。
- 新增 PostgreSQL/MySQL 方言版 `V8__add_schema_comments.sql`，只写入表和字段注释，不增加或删除业务列；MySQL 受语法限制会以 `MODIFY COLUMN` 完整重述既有字段定义，部署前必须备份并通过迁移测试核对结构约束。
- V2、V3 迁移只增加 `runs`、`tool_calls`、`audit_events` 的查询索引；V1 已建立对应表和基础租户约束。
- 新增 `V5__soft_delete_tool_definitions.sql`，为 `tool_definitions` 增加 `deleted_at`、`deleted_name` 和租户删除状态索引。旧迁移不变；墓碑行保留原名称副本，活动名称改为内部唯一值以释放租户内名称约束。
- 新增 V6 扁平 HTTP 参数定义列，并通过 `V7__remove_legacy_http_parameter_mapping.sql` 删除 HTTP 配置表中的旧 Schema 与 JSON Pointer 映射列；历史 HTTP 映射数据不再兼容。
- 新增 PostgreSQL/MySQL 方言 V11，创建 `tool_approval_requests`、`tool_approval_items` 和 `runtime_checkpoints`，包含租户复合外键、乐观锁版本、审批查询索引、AES/GCM 密文状态槽及完整中文表/字段注释。回滚到旧版本前必须先收口所有 `WAITING_APPROVAL` Run。
- JDBC 应用启动时由 Flyway 执行迁移。升级前应备份数据库、核对 `flyway_schema_history`，并准备迁移失败处理与恢复预案。
- 生产可将迁移账号与运行账号分离；连接信息、密码和 JWT secret 只从受控外部 YAML 或 secret manager 注入。

### 兼容性与安全注意事项

- `memory` 仍只用于开发和测试，重启会丢失 Run、ToolCall 和 Audit，不适用于生产。
- 现有 API 的认证、权限、租户过滤和审计约束继续生效；新增的 cursor 由服务端生成，调用方不应自行构造。
- 审计写入失败不再被忽略，会导致请求返回 `503`；部署和告警系统应将其视为依赖不可用。
- 生产 profile 不允许 bootstrap admin、开发 JWT fallback 或可用的固定凭据。文档和配置示例仅使用占位符。
- 真实 Runtime 当前支持兼容单轮 SSE、持久化会话 SSE 与在线 HIGH 工具审批；不承诺手动取消、会话归档、自动摘要、写请求幂等重放、无人值守暂停或长期审批规则。
- AgentScope 2.0.2 工具层的通用取消信号不能证明外部副作用已停止；有副作用的工具必须使用 `runId`、`toolCallId` 或业务键保证幂等。
- 模型 API Key 通过受权限保护的模型配置接口加密写入数据库；加密主密钥只能使用受控环境变量或 Secret Manager 注入，密钥不得进入 Git、日志、审计或 API 响应。

### 未包含范围

以下内容不属于本次阶段3发布：

- 消息编辑/删除、会话归档、自动摘要、写请求幂等重放、手动取消、无人值守暂停、长期审批规则和独立审批中心。
- 阶段4 metrics、集中式日志与追踪、备份恢复自动化、容量治理和应用自动归档。
- 阶段5 CI/CD 交付流水线、发布自动化、稳定性工程和正式版本承诺。

详细边界见[中文路线图](roadmap.md)。

## 未发布：技能沙箱文件产物 R0

- 固定包内 Python 可将普通附件写入 `/workspace/output`，通过有界二进制协议在同一 LOCAL/SSH KEY/SSH PASSWORD/TLS 连接退出前回传；原禁网、非 root、无宿主挂载及 stdout 预算保留。
- 新增独立文件配置、AES/GCM 私有卷存储、JDBC V19 元数据与跨实例配额/租约。调用只保留 PENDING，Run 成功持久化和严格审计后发布；失败补偿与过期清理不提前返还容量。
- 新增正式/会话/TEST 列表和统一鉴权下载，复核创建者及权限，完整解密认证后以附件交付。v2 三个结果区域增加文件卡片，复用当前会话 fetch/Blob 保存与导航清理。
- 首版不支持原 docx.zip 的 Node.js 动态脚本、预览、分享、Range 或 S3；真实模型检查点长度问题 X1 不在本次修复范围。实际验收及未执行项见 [工作包账本](superpowers/progress/2026-10-08-skill-artifacts-ledger.md)。本轮未提交、未部署。

## 2026-10-27 工作区参考目录选择（未发布）

- 增加管理员登记的只读目录 catalog、会话首发前选择及版本更新、Run 固定元数据；DEFAULT/SELECTED/NONE 区分旧调用、选定目录和明确不用资料。
- v2 聊天增加目录摘要、筛选与选择弹层、失效提示、已发消息锁定和新会话入口；Run 详情可查看本轮选择。
- PostgreSQL/MySQL 新增 V22 元数据迁移，正文继续沿用加密检查点，审批恢复校验原目录身份与快照；Harness/Skill 权限和宿主文件边界不变。
- 发布门禁与实际验证见本次实施账本，未执行的真实 Provider 或重启验收不能视为通过。配置及排空回退见 configuration.md、operations.md。

> 后续说明（2026-11-17）：以下 T9/T10 条目保留当时阶段事实；后续代码已接入有条件的 IMPORTED 绑定与运行。能力及验收限制见[当前配置说明](configuration.md#本机只读导入apit10)和[实施账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。

## 2026-10-28 本机资料导入存储基线（R1 T9，未发布）

- 新增IMPORTED协议及不可变导入清单、DRAFT/READY/REVOKED/EXPIRED、memory/JDBC原子配额、上传/共享读取/GC租约和崩溃补偿清理。
- 新增独立AES-256/GCM私有输入卷，复核相对路径、文本、长度和摘要；不接受本机绝对路径，正文不进入普通元数据表。V23无损扩展V22来源约束，新增两库同语义表和中文原生注释。
- 本阶段未开放上传API、原生文件夹窗口或IMPORTED运行绑定；提前提交新来源会明确拒绝，不能回退DEFAULT。T10–T14及完整R1发布门禁仍待完成。实际命令与边界见[当前R1账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。

## 2026-10-28 本机资料导入API与所有者隔离（R1 T10，未发布）

- 新增capabilities、明确确认后的manifest创建、服务端fileId原始正文上传、complete、GET及撤销；增加requestId与GET by-request核对未知创建结果，拒绝重复创建/覆盖，新增双库V24，历史V22/V23不改。
- 原始正文有数量/字节/总等待预算和真实线程硬界，不使用multipart临时落盘；完成前复核真实密文，审计失败回滚或撤销补偿。外层事务中的拒绝在事务退出后完成严格审计与同号诊断，两库保留拒绝证据。
- IMPORTED派生会话、Run、消息、审批和技能记录按原主体隔离，列表在游标/LIMIT前过滤；原三态保持旧权限，私有资源对外复用旧路由通用404。自定义ConversationRepository/RunRepository需实现listVisible，否则明确拒绝。
- 默认关闭上传。T10只完成API和读取隔离，READY的bindable/runtimeAvailable仍为false；T11运行冻结/恢复、T12原生选择和T13/T14整体门禁仍待做，未提交、未部署。实际命令、跳过项及边界见[当前R1账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。

## 2026-10-28 工作区目录单选修复（R1 T12/T13局部，未发布）

- 修复v2会话“可选目录”未设置真实radio分组，导致默认项和登记目录同时选中且不能互相取消的问题；显式设置同名分组，选择“不使用工作区”后保存NONE，取消不写入。
- 共享app.js版本更新为2.0.38，九个v2入口同步；JS177项、Java21控制台资源16项及真实HTML的DOM前后对照通过。当前8080服务已提供新脚本，现场浏览器因Work设置关闭本地浏览器访问未验；不据此宣布R1整体发布通过。未提交。

## 2026-10-28 Windows登记资料可信系统权限（R2，未发布）

- DEFAULT/SELECTED参考资料允许所有者、固定SID的LocalSystem与本机内置Administrators；继承权限可保留，不按显示名信任同名账户。其他主体的ALLOW继续拒绝，不开放任意白名单或跳过开关。
- 校验覆盖登记根、选中的中间目录和文件，审批恢复/ASK及交付前重新检查；保留原正文快照、路径/链接/预算、owner/RBAC和严格错误诊断。源文件删除不重建正文，仅对仍存在路径及存活祖先查权限。
- Server新增JNA5.17.0核心依赖，用只读Win32 API取得SID并显式释放资源；不新增Shell/helper，不修改用户ACL，不影响POSIX或IMPORTED/Skill/Harness私有存储策略，无schema/配置键变更。
- Windows真实NTFS、两策略回环合同与Rocky兼容结果分别见[工作包账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。需包含新依赖并重启Server；不将R2通过等同R1全部原生窗口/真实Provider发布门禁完成。未提交、未部署。

## 2026-10-30 本地项目开发工作区（未发布，默认关闭）

- 在 2026-10-29 的 T1/T2 原生及持久化基线上，接入 `/console/v2/projects.html` 与 `/api/projects`：使用 Windows 原生窗口选择本机文件夹，登记私有项目，创建固定 Agent 的项目会话，浏览目录、预览/搜索文本、引用文件版本及保留归档历史。项目使用原目录，不要求 Git，也不复制或删除项目目录。
- 新增 `cm-agent.local-projects` 独立默认关闭配置。首期仅 Windows x64 同机 `local`/`test`、JDBC、精确回环来源与监听、无转发头、私有单实例状态目录、固定节点和真实审批运行时可启用，须关闭 Studio。ReAct/受控 Harness 均使用项目专用工具与首次读取快照；项目模式当前不加载普通业务工具或 Skill。
- 文件修改/条件撤销、固定工具链命令和构建接入原工具授权及逐调用 HIGH 审批，绑定精确版本/digest、不可变计划与至多一次派发。命令显式环境、超时、输出上限及本次 Job 进程树停止；命令具有运行账号的根外/网络权限，不提供操作系统级隔离。
- 增加操作历史、UNKNOWN 原意图的人工核对终结、冷启动失联 Run 收口和七天私有材料清理；未知结果不自动重放，人工终结不撤销外部副作用。命令输出为实例内最多 32 份有界缓存，无持久输出恢复；文件恢复容量上限为每项目 100 MiB，不是节点总配额。
- V26 新增五张带中文原生注释的项目表及四个未自动赋给旧角色的 `project:*` 权限。原主体隔离、固定节点/根/Agent/会话/Run 和协议 4 长期见证贯穿历史读取与运行，禁止降级到 DEFAULT；旧参考和导入协议保留。工具登记、Agent grant 与 HIGH 批准分别配置，不自动授予权限。
- 补齐真实登录授权入口：新增默认空的 `cm-agent.local-projects.bootstrap-permissions`，仅允许四项项目权限明细，明确启用的 `local`/`test` bootstrap 登录才追加，不自动扩大旧角色或 Agent grant；工具登记改用既有 `tool:grant` 并保留 `project:manage` 要求。固定工具端点改为非空 `local-project:KIND` 逻辑标识，满足既有工具表约束，不提供地址执行能力，不新增迁移。
- Rocky PostgreSQL 16/MySQL 8.4 持久化完整套件 92 项通过；Windows 夹具、服务合同、SDK 回环和前端模拟 API 验证的证据分别记录，真实 Provider、原生窗口、JDBC 与完整页面组合验收仍未完成。原 YAML 和既有 8080 服务未改，未提交、未部署。启用与运行边界见[配置](configuration.md#本地项目开发工作区)、[运维](operations.md#本地项目开发工作区运维)及[项目页账本](superpowers/progress/2026-11-03-projects-page-ledger.md)。

### 本机客户端早期开发验证补充

- 本机客户端开发验证：补充设备不可用和结果回报未知提示；单轮本机确认方式不再放宽普通高风险工具审批。该功能仍默认关闭，完整跨平台与真实设备联合验收未完成。
- 本机客户端开发验证：降低空闲轮询频率，并在领取前挑战限流时延迟重试；网络审批目标仍需实现可安全核对的展示。

## 2026-11-03 项目会话工具自动准备与真实读取验收（未发布）

- `projects.html` 新建项目会话时自动安装固定项目工具目录，并为所选 Agent 补齐缺失 grant；仍需 `project:manage`、`tool:grant`、`agent:run`，已有授权不重复覆盖。
- 项目 Run 系统提示明确列出本轮 `project_*` 工具，说明 Harness 原生文件和 Shell 禁用及相对路径、权威失败、禁止要求粘贴的边界。
- Windows 浏览器、MySQL 8.4、真实 DashScope `qwen-plus` 已实测从 `<本地测试项目目录>`（原路径已于 2026-12-11 脱敏）的 `HELP.md` 读取 1224 字节并返回稳定 SHA256；Run 成功，工具调用与授权撤销审计成对。证据见项目工作包账本。
