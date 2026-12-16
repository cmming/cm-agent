# 技能管理支持从 Codex 读取设计

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

## 背景与目标

- 需求原文：为 V3 控制台「技能管理」（`/console/v3/skills.html`）增加“从 Codex 读取”技能的能力。
- 目标：用户在技能管理页直接看到本机 Codex 已安装的技能，预检其与 CM Agent 技能包规则的兼容性，选择后导入为**未启用的候选技能**，再走现有核验、试运行、发布流程。
- 非目标（当前范围不做，原因见决定表）：
  - 不读取 Codex 的会话、记忆、认证、配置、插件或其他任何 `~/.codex` 子目录，只读技能目录。
  - 不把 Codex 技能自动启用、绑定 Agent 或发布；不修改 Codex 源目录；不执行技能内任何脚本。
  - 不做“同名技能导入为新版本”“双向同步”“定时同步”；不做浏览器目录选择与本机客户端通道。
  - 不放宽技能包解析器、扩展名白名单或项目文件选择的 `.codex` 私有目录策略。

## 修订差异（R0 → R1，2026-12-15）

| 差异 | 类别 | 调整前后 | 来源或依据 | 影响 | 采用状态 |
|---|---|---|---|---|---|
| C1 | 调整 | 前端落点由左栏底部 `206px` 宽 `<details id="skillImport">` 改为与[V3 技能管理页优化](2026-12-15-v3-skills-page-optimization-design.md) T2 合并的 V3 首屏主按钮 + 宽敞 `<dialog id="skillImportDialog">`（内含“ZIP 包导入”与“从 Codex 读取”双分区，共享 `/api/skills/capabilities` 模块）；V2 页面保持原 `#skillImport` 不变 | 用户明确决定“先合并再启动编码”及 V3 实机审查发现 `#skillImport` 位于首屏折线以下且仅 `206px` 宽 | T4、决定 D9 | 已采用 |
| C2 | 澄清 | 原未验证项 A3（`CODEX_HOME`）、A4（审计消息长度）与 A5（JDK 21 路径）已查证落定：`codex --help` 确认 `$CODEX_HOME` 为官方覆盖变量；`audit_events.message` 为 `TEXT NOT NULL` 零迁移成立；本机 JDK 21 位于可用运行时目录（实施时切至 JDK 21） | 2026-12-15 CLI 与 `V1__init_schema.sql` 核查 | T1、T2、A3–A5 | 已采用 |
| C3 | 调整 | 用户明确授权按合并顺序启动业务编码实施（见计划与账本） | 用户指令“1 先合并再启动编码。2、按照顺序执行” | T1–T7 执行顺序 | 已采用 |

## 现状事实（来源均为 2026-12-15 仓库与开发机核对）

| 编号 | 事实 | 来源 |
|---|---|---|
| F1 | V3 技能管理页原导入区只有左栏底部 ZIP 上传表单（`#skillUploadForm`、`#skillFile`）；页面逻辑在 V2/V3 共用的 `console/v2/assets/skills.js`，V3 与 V2 页面及 `ConsoleResourceTest` 均校验其脚本版本参数 | [skills.html](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/skills.html)、[skills.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js) |
| F2 | `POST /api/skills` 要求 `skill:write`，租户来自 JWT 主体；创建的是默认停用的候选；同名返回 `SKILL_CONFLICT`；成功写 `SKILL_CANDIDATE_CREATE` 审计；`audit_events.message` 为 `TEXT NOT NULL` | [SkillController](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillController.java)、[SkillCandidateService](../../../cm-agent-server/src/main/java/com/cmagent/server/service/SkillCandidateService.java)、[V1__init_schema.sql](../../../cm-agent-persistence/src/main/resources/db/migration/V1__init_schema.sql#L192-L203) |
| F3 | 解析器要求包内有且仅有一个 `SKILL.md`、合法 frontmatter（`name` 小写连字符、`description` ≤1024）；任一资源扩展名不在白名单则**整包拒绝**；`SKILL.md` ≤32KiB、单资源 ≤256KiB、解压总量 ≤4MiB、文件 ≤256、路径 ≤240；拒绝符号链接与加密条目 | [SkillPackageParser](../../../cm-agent-server/src/main/java/com/cmagent/server/service/SkillPackageParser.java)、[SkillProperties](../../../cm-agent-server/src/main/java/com/cmagent/server/config/SkillProperties.java) |
| F4 | 服务端基线扩展名白名单为 `.md .txt .json .yaml .yml .csv .html .js .cjs .sh .xsd .xml`；沙箱启用时自动补 `.py`；`local` Profile 沙箱默认开启 | [配置说明](../../configuration.md)、`application.yml`、`application-local.yml` |
| F5 | `.codex` 已被项目路径策略与控制台文件过滤列为私有目录，项目文件选择通道不得读取 | `LocalProjectPathPolicy.PRIVATE_NAMES`、`console-core.js` 私有名过滤 |
| F6 | 开发机一次性扫描：`~/.codex/skills` 下共 14 个技能（`.system` 子目录 7 个 + 顶层 7 个）；frontmatter 全部合法、无嵌套 `SKILL.md`、无符号链接。按基线白名单（不含 `.py`）仅 2 个无需裁剪即可导入；其余含 `.png/.svg` 图标、`.py/.ts/.mjs` 脚本、无扩展名可执行文件、`.gitignore/.gitkeep/.codex-router-managed` 标记文件或 `LICENSE`；另有 1 个技能 `SKILL.md` 约 534KiB，超过 32KiB 上限 | 本机只读扫描（不可在 CI 复现，只作设计依据） |
| F7 | 平台设置热生效项集中在 `cm-agent.skills.*`；`ProfileSafetyValidator` 已有生产类 Profile 禁用开发能力的集中拒绝点；`SkillProperties` 使用 `@NestedConfigurationProperty` 展开独立顶层配置类 | [PlatformSettingsService](../../../cm-agent-server/src/main/java/com/cmagent/server/service/PlatformSettingsService.java)、[ProfileSafetyValidator](../../../cm-agent-server/src/main/java/com/cmagent/server/security/ProfileSafetyValidator.java) |
| F8 | 已查证 `codex --help` 明确以 `$CODEX_HOME` 覆盖用户主目录，因此默认根目录解析顺序为：配置 `roots` → `$CODEX_HOME/skills`（非空时）→ `${user.home}/.codex/skills` | 本机 `codex --help` 核查 |

结论：Codex 技能与 CM Agent 技能包的 `SKILL.md` 格式基本同构，真正的差距是**附属文件类型与体积**。若直接复用“整包拒绝”策略，近九成真实 Codex 技能无法导入，因此“预检 + 用户显式确认后忽略不支持文件”是本需求的核心设计点。

## 假设与未验证项

| 编号 | 假设 / 未验证项 | 影响与处理 |
|---|---|---|
| A1 | 服务端与 Codex 运行在同一台机器、同一操作系统用户下（`local` Profile、Windows 离线桌面版）。服务端在容器或远程时读不到用户的 `~/.codex` | 能力接口返回不可用原因，ZIP 上传不受影响 |
| A2 | Codex 技能目录布局为 `<root>/<name>/SKILL.md` 与 `<root>/.system/<name>/SKILL.md`，深度不超过 2；Codex 版本升级可能变化 | 以“目录内存在 `SKILL.md`”为准，扫描深度固定上限，布局变化只影响列表可见性 |
| A3 | （R1 已查证）Codex 使用 `CODEX_HOME` 覆盖主目录 | 已确认并落地为默认根解析优先级 |
| A4 | （R1 已查证）来源追溯零迁移可行性 | `audit_events.message` 为 `TEXT NOT NULL`，零迁移成立 |
| A5 | （R1 已查证）JDK 21 环境可用性 | 已定位本地 JDK 21.0.11，Maven 执行前显式切换 `JAVA_HOME` |

## 方案

### 数据流

1. 控制台通过与[优化工作包](2026-12-15-v3-skills-page-optimization-design.md) T2 共享的能力模块调用 `GET /api/skills/capabilities`，读取限制说明与 `codexImport`（`available`、`reason`、`sourceLabel`）。
2. 用户点击 V3 首屏可见的「导入技能」主按钮打开宽敞导入弹窗 `<dialog id="skillImportDialog">`，在“ZIP 包导入”与“从 Codex 读取”之间切换；若 `codexImport.available` 为假，Codex 分区展示不可用原因，ZIP 上传不受影响。
3. 切换到“从 Codex 读取”或点击刷新，控制台调用 `GET /api/skills/codex-source/skills`：服务端只在配置根目录下受限扫描，逐个技能预检并返回清单。
4. 用户勾选技能；对 `NEEDS_CONFIRMATION` 条目查看忽略文件清单（标注 `HIGH/LOW` 影响）并显式勾选确认；点击导入，控制台调用 `POST /api/skills/codex-source/imports`。
5. 服务端对每条重新解析 `sourceId`、重新读取与摘要比对（防止 TOCTOU），通过后把过滤后的相对路径→字节映射交给 `SkillPackageParser` 复用全部校验并创建停用候选，逐条返回结果并写来源审计。

### 后端模块划分

- 新增独立顶层配置类 `SkillCodexImportProperties`（`enabled` 默认 `false`、`roots` 默认空列表、`maxListedSkills` 默认 `100`），通过 `@NestedConfigurationProperty` 挂在 `SkillProperties.codexImport` 下，**不进入 `PlatformSettingsService` 热生效设置**（D6）。
- `SkillPackageParser` 新增 `parseEntries(Map<String, byte[]> files, SkillPackageLimits limits)`（含路径安全、大小写冲突、扩展名与限额校验），复用现有 `buildPackage` 全部校验逻辑，ZIP 与 Codex 两条入口同源。
- 新增 `CodexSkillSourceService`（`com.cmagent.server.service`）：根目录解析、受限扫描（深度 ≤2、不跟随符号链接与 Windows 重解析点）、预检分类、忽略文件影响分级、规范 `previewDigest`、逐条导入编排与来源审计。
- 新增 `SkillCodexSourceController`（`com.cmagent.server.web`）：路由 `GET /api/skills/codex-source/skills` 与 `POST /api/skills/codex-source/imports`，只做校验、JWT 主体解析、`skill:write` 授权、拒绝审计与结构化失败诊断。
- `SkillController#capabilities` 扩展返回 `codexImport`；`ApiErrorCode` 新增 `SKILL_CODEX_SOURCE_UNAVAILABLE`（503）与 `SKILL_CODEX_SOURCE_CHANGED`（409），在 `ApiExceptionHandler` 映射对应 HTTP 状态。

### 预检分类

| 状态 | 含义 | 是否可导入 |
|---|---|---|
| `IMPORTABLE` | 全部文件满足白名单与限额 | 是，直接导入 |
| `NEEDS_CONFIRMATION` | `SKILL.md` 合法，但存在不受支持扩展名、无扩展名、点文件或二进制文件；列出每个将被忽略的文件及影响等级 | 仅在用户显式确认忽略后可导入 |
| `BLOCKED` | `SKILL.md` 缺失/超过 32KiB、frontmatter 非法、允许资源单文件或总量超限、文件数或路径超限、含符号链接/重解析点、同名技能已存在 | 否，给出原因与建议动作 |

忽略文件影响等级：`LOW` 为图片/图标（`.png/.svg/.jpg/.jpeg/.gif/.webp/.ico`）、`LICENSE`/`NOTICE`、点文件与标记文件（如 `.gitignore`、`.gitkeep`、`.codex-router-managed`）；`HIGH` 为脚本、源码与无扩展名可执行文件（如 `.py` 在沙箱关闭时、`.ts/.tsx/.mjs/.mts/.ps1/.bat/.cmd/.rb/.go/.rs`、无扩展名脚本、`tests/` 下脚本）——`SKILL.md` 可能引用这些文件，忽略后技能行为可能不完整，界面必须突出提示。被忽略的内容永不落库，也不改写 `SKILL.md` 正文。

### 安全边界（命中 `cm-agent-server` 安全与审计门禁）

- 根目录只来自服务端启动期配置（配置 `roots` 或 `$CODEX_HOME/skills` 或 `${user.home}/.codex/skills`），**请求中不接受任何路径**；`sourceId` 为服务端返回的受限相对标识（如 `playwright`、`.system/review-agent`，多根时带 `rootIndex:` 前缀），导入时重新解析并严格校验段合法性。
- 规范化后的真实路径必须位于根目录真实路径之内；扫描与读取全过程不跟随符号链接，在 Windows 上同步检查 `DosFileAttributes` / `BasicFileAttributes` 拒绝联接点与重解析点；根目录之外（如 `auth.json`、`config.toml`、会话目录）不可达，必须有专门回归测试。
- 读取前先校验文件大小，累计字节、文件数、扫描深度、技能数均有上限；扫描与导入绝不执行任何文件，不联网。
- 列表与导入均要求 `skill:write`（列表会暴露宿主机技能清单，不按 `skill:read` 放行）；租户取自 JWT 主体；权限拒绝写 `accessDenied` 审计。
- 响应、日志与审计中绝不出现宿主机绝对路径或文件正文，只出现相对 `sourceId` 与逻辑标签 `~/.codex/skills`。
- 生产类 Profile（`production`/`prod`/`supabase`）启用该功能时 `ProfileSafetyValidator` 拒绝启动；Java 默认关闭，仅 `local` Profile 默认开启（`${CM_AGENT_SKILL_CODEX_IMPORT_ENABLED:true}`）。
- 名称、描述与路径进入前端只能走 `textContent` / 文本节点渲染，防止 HTML/脚本注入。

### 错误诊断（命中错误诊断规范）

- 每次扫描与导入条目失败均建立可关联 `errorId`；可预期失败返回脱敏中文原因、稳定 `errorCode` 与 `errorId`；未知异常只返回通用说明与 `errorId`。
- 失败在最终处理边界经 `ErrorDiagnosticLogger` 记录一次结构化日志（`errorId`、`boundary`、`errorCode`、`tenantId`、`principalId`、资源类型 `SKILL_CODEX_SOURCE`、相对 `sourceId`），不记录正文与绝对路径，不重复打印堆栈。
- 批量导入单次最多 20 条，逐条独立：单条失败不回滚已成功条目，返回逐条状态与 `skillId`/`errorCode`/`errorId`。

### 前端（R1 合并至宽敞导入弹窗，命中 V3 视觉与兼容门禁）

- 与[优化工作包](2026-12-15-v3-skills-page-optimization-design.md) T2 合并：在 V3 页面顶部/列表操作区提供显眼的「导入技能」主按钮，打开原生 `<dialog id="skillImportDialog">` 宽敞导入弹窗，内设“ZIP 包导入”与“从 Codex 读取”双页签，共享同一能力加载结果。
- 保留 `#skillUploadForm`、`#skillFile` 等既有表单标识以兼容现有测试与脚本；V2 页面未放置 `#skillImportDialog` 时继续使用原左栏 `<details id="skillImport">`，不改变 V2 既有行为。
- “从 Codex 读取”分区覆盖加载中、不可用（含原因）、空目录、分组列表（用户技能 + `.system` 系统内置技能默认折叠且不勾选）、逐条确认忽略（`HIGH` 强提示）、批量导入中、逐条导入结果（含 `errorId`）及导入成功后自动刷新列表并选中首个新技能。
- `960 × 640`、窄屏与键盘焦点（`Esc` 关闭弹窗、Tab 顺序、长路径换行）均可操作无溢出。

## 决定记录

D1–D8 为 R0 默认模式自主采用；D9 为 R1 用户明确确认的合并与实施决定。

| 编号 | 问题 | 候选选项 | 状态 | 用户选择 | 影响 |
|---|---|---|---|---|---|
| D1 | 通过什么通道读取 Codex 技能 | 服务端读取本机目录；浏览器目录选择后上传；本机客户端设备通道 | 默认模式自主采用：服务端读取（`local`/桌面） | 无 | 服务端与 Codex 同机即可一键读取；远程部署不可用并明确提示 |
| D2 | 根目录由谁决定 | 请求传入路径；服务端配置固定根 | 自主采用：服务端配置固定根 | 无 | 杜绝任意路径读取；请求仅携带相对 `sourceId` |
| D3 | 含不受支持文件的 Codex 技能如何处理 | 整包拒绝；静默裁剪；预检后用户显式确认再忽略 | 自主采用：预检 + 显式确认 | 无 | 近九成真实技能可用；被忽略清单可见、不落库、不改正文；`HIGH` 影响强提示 |
| D4 | 导入后的状态与同名处理 | 直接启用；候选；覆盖新版本 | 自主采用：创建默认停用候选；同名标记并阻止 | 无 | 沿用核验、试运行、发布治理；“同名导入新版本”留作后续 |
| D5 | 来源追溯如何记录 | 新增数据库列；审计事件 | 自主采用：审计事件，零迁移（R1 已验证 `audit_events.message` 为 `TEXT`） | 无 | 避免双库迁移与 Rocky 容器验证 |
| D6 | 开关与根目录是否热生效 | 纳入平台热设置；仅启动期配置 | 自主采用：仅启动期配置 | 无 | 防止租户管理员经热设置把读取根指向宿主任意目录 |
| D7 | 预览与导入之间源文件被改动 | 忽略；摘要校验 | 自主采用：`previewDigest` 校验，不一致返回 `SKILL_CODEX_SOURCE_CHANGED` | 无 | 用户导入的就是预览过的内容 |
| D8 | 扫描范围 | 仅 `skills`；含插件、`.agents`、项目技能 | 自主采用：仅配置根下的技能，`.system` 单独分组且默认不勾选 | 无 | 其他位置的技能属后续扩展，不放宽 `.codex` 私有目录策略 |
| D9 | 前端落点与编码顺序（R1 新增） | 各自塞入左栏底部 `#skillImport`；先合并导入入口至宽敞弹窗并按推荐顺序启动编码 | **用户已确认** | 1 先合并再启动编码；2 按推荐顺序执行 | T4 与优化包 T2 合并为 `<dialog id="skillImportDialog">` 双分区弹窗并立即启动编码 |

## 验收标准

验收逐条对应[清单](../checklists/2026-12-15-skill-codex-import-checklist.md)任务；通过与否以[进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)为准。

- 能力开关关闭或 Profile 不允许时，导入弹窗内 Codex 分区显示不可用原因，ZIP 上传正常。
- 对夹具目录，三类状态、忽略清单、`HIGH/LOW` 影响等级与同名标记均正确。
- 符号链接/联接点、`..`、根目录外文件、超限技能、预览后源文件变化均不可读取或导入；无 `skill:write` 权限的请求被拒绝并审计。
- 导入成功产生默认停用的候选并写来源审计；失败条目带 `errorCode` 与 `errorId`，且日志可按 `errorId` 检索；响应与日志无绝对路径。
- V3 宽敞导入弹窗主流程在桌面、`960 × 640`、窄屏可用，V2 页面行为不退化；生产类 Profile 启用该功能时启动被拒绝。

关联：[待办清单](../checklists/2026-12-15-skill-codex-import-checklist.md) · [计划](../plans/2026-12-15-skill-codex-import.md) · [执行提示词](../prompts/2026-12-15-skill-codex-import-prompt.md) · [实现说明](../implementation/2026-12-15-skill-codex-import-implementation-design.md) · [进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)
