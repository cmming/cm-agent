# 全项目活跃文档分析与整体优化实现说明

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`1a7fee7`

> 本文件仅记录实际文档改动、关键位置及与设计的差异；任务完成状态、验证命令结果和提交事实统一见[进度账本](../progress/2026-12-11-project-docs-optimization-ledger.md)。

## 1. 实际改动清单

### 1.1 根目录协作、产品、设计、术语与文档导航（6 个文件）
- [AGENTS.md](../../../AGENTS.md)：修正 `AgentScope 2.0.2` 注释示例；同步最新 Profile 收敛（`application.yml` 默认 `${CM_AGENT_PROFILE:local}` 自动加载 `.env`，收敛为 `local`/`test`/`production`）、区分 Starter 与 Server 持久化默认；补齐 `cm-agent-local-client`、`cm-agent-desktop`、常用 `scripts/` 与 Lombok/配置元数据双注解处理器共存约束；合并重复段落并在“构建和验证命令”补齐前端 `node --test` 与 `spring-boot:repackage` 提示。
- [PRODUCT.md](../../../PRODUCT.md)：修复第 30 行失效锚点 `#windows-x64-桌面试装` → `#windows-x64-桌面版与试装`；扩展 `Platform` 为 `web / windows-desktop`；同步区分 Windows 离线单机桌面版与外部 JDBC 试装模式；更新控制台默认路径至 `console/v3/`、补入技能/系统配置/项目职责及最新工作包索引入口。
- [DESIGN.md](../../../DESIGN.md)：标题及顶部新增 **V2 兼容控制台**范围声明并互链 V3 视觉规范；修正侧栏入口数量（7 → 10 个业务入口 / 11 个页面）；标明 2026-10-15 与 2026-11-20 两段为 V2 历史/专属规则。
- [GLOSSARY.md](../../../GLOSSARY.md)：细化“桌面版”定义，新增「运行时与治理」（5 词条）与「工作区与多端形态」（5 词条），仅定义概念不承载步骤与状态。
- [docs/README.md](../../README.md)：更新核验日期至 `2026-12-11`；在任务表、事实来源矩阵及分组清单补齐 `application-custom-reference.yml`、`design/console-v3/DESIGN.md`、V3 系统配置/离线桌面任务与 `adr/0001..0003`。
- [mkdocs.yml](../../../mkdocs.yml)：补齐 5 份漏挂活文档（`roadmap.md`、`design/console-v3/DESIGN.md`、`adr/0002`、`adr/0003` 及全量配置参考外链）；将根 `DESIGN.md` 更名为 `V2 设计系统`；移除写死的链接数量注释。

### 1.2 配置、参考模板与部署文档（3 个文件）
- [docs/application-custom-reference.yml](../../application-custom-reference.yml)：修正 6 处漂移——`model-timeout`/`tool-timeout` V3 硬限制（`1s～600s` / `1s～300s`）、`artifacts.retention` V3 按分钟校验注释、`studio` 的 Java vs YAML 默认差异注释、`model-catalog-discovery.allowed-hosts` 补 `opencode.ai`、`skills.allowed-resource-types` 补 `.xsd`/`.xml`，以及全面重写附录三 `example.http-tool.*` 对齐 `HttpToolExampleProperties.java`。
- [docs/deployment.md](../../deployment.md)：新增顶部导航与 `2026-12-11` 核验基线；修复可执行 JAR 构建命令缺失 `spring-boot:repackage` 的硬缺陷；升级 Flyway 分组至 **V37（共 37 个脚本：8 公共 + 29 方言）**；移除已删除的 `postgres`/`mysql` profile 描述；同步 `DataSize`、内置 LOCAL 示例双库支持、V3 默认入口及桌面版指引。
- [docs/configuration.md](../../configuration.md)：重排并补全顶部“按场景查找”；以「内置配置层次与单位约定」替代 2026-11-17 脏工作树快照；修复 `CM_AGENT_LOCAL_PROJECTS_*` 环境变量拼写、`cm-agent.approval-expiry.{enabled,batch-size}` 热改键名与精确热改域、V37 工作区/导入硬上限（16 文件 / `256KB` / `512KB` / `10s` / `90d`）；全面同步 `DataSize`、`application-local.yml` 预置权限、V3 入口与项目工具分级授权 API；在动态 HTTP 工具段补充 V7 移除历史 JSON Pointer 映射说明（恢复 `DynamicToolDocumentationContractTest` 契约）；移除全部已删除 `skill-sandbox`/`postgres`/`mysql` profile 引用并修正原错挂标题与缺空行问题。

### 1.3 运维、沙箱端点与工具开发指南（3 个文件）
- [docs/operations.md](../../operations.md)：精简原 L49–99 个人开发机排查流水账（移除个人 IP/盘符与已删 `mysql` profile，保留通用时钟同步与 V21 排空 SQL）；更新 Flyway 运维至 V37 并收拢 MySQL 8.4 `utf8mb4_0900_ai_ci` 排序规则提示；新增「V3 系统配置热生效与双栏运行记录排障」；修复离线单机模式“29 个”迁移笔误为 **37 个（8 公共 + 29 方言）**；补全 Electron（V3）vs `jpackage`（V2）形态对比表及遗漏错误码；提醒 Windows `manage-local-runtime.ps1` 换机显式传参并移除过期非回环快照。
- [docs/skill-sandbox-endpoints.md](../../skill-sandbox-endpoints.md)：新增顶部导航；切换主视角至 V3 技能管理页并补充 V3 热生效/部署红线分工；清理 R0/R1 内部黑话；将连接方式、API 清单与失败状态码（补 `400`/`401`/`503` 细分）整理为紧凑表格；按 V16 → V17 正序呈现迁移。
- [docs/tool-development-guide.md](../../tool-development-guide.md)：修复 `cm-agent.http-tools.secrets` 缺失 `<tenantId>|` 复合键的 P0 错误并在 4.1/4.4 节强调复合键规则；修复 L621 MCP 错指锚点为 `configuration.md#mcp-streamable-http`；替换写死的 `'F:\java21'` 为 `<JDK_21_HOME>`；同步 `DataSize`、V3 工具治理页、非启用返回空列表（不报 405）及受管项目固定工具边界。

### 1.4 架构、Harness、路线图、V3 视觉规范、发布说明与模块 README（9 个文件）
- [docs/technical-architecture.md](../../technical-architecture.md)：补齐 `cm-agent-desktop` 模块与跨端交互边界、核心领域分组、Profile 收敛与 V36 优先级、V37 迁移规模，并重写第 8 节以 V3 默认控制台与离线桌面版为主述。
- [docs/harness-module.md](../../harness-module.md)：修正第 6 节过期工作区硬上限至 V37（16 / `256KB` / `512KB` / `10ms–10s`）；补充 V3 系统配置页只读排空诊断与超时/审批热生效衔接；标注历史 `mysql` profile 已收敛至 `local`；为第 10–12 节添加显式“历史冻结快照（2026-10-13–14）”分隔。
- [docs/roadmap.md](../../roadmap.md)：更新核验日期与阶段 3 后已交付增量（V3 工作区、V35/V36/V37、Profile 收敛、DataSize、Windows 离线桌面版），明确会话软删除与 Web/桌面端形态差异。
- [docs/design/console-v3/DESIGN.md](../../design/console-v3/DESIGN.md) 与 [design.json](../../design/console-v3/.impeccable/design.json)：去硬编码“15 份脚本”计数；按 4 个子节重构冗长列表；补充系统配置页、双栏运行记录排障工作台与聊天页本机项目工具一键开启规范；`design.json` 补齐 `contextMin: 360` / `contextMax: 620`。
- [docs/release-notes.md](../../release-notes.md)：顶部按日期倒序补齐 2026-12-01 至 2026-12-10 重大未发布变更（`1a7fee7`、`9220b1d`、`eb31f7f`、`6ad6513`、`541bdc2`、`ef47b50`、`191abd5`、`429f275`/`9f8512b`/`c1eee02`/`7b9b5aa`、`c059c2f`），修复 L436/L465/L467 格式并对 L473 本机盘符路径脱敏，同时完整保留历史条目与测试匹配词。
- [cm-agent-core/README.md](../../../cm-agent-core/README.md)：修正 AgentScope 2.0.2、移除过时的“66 类型/10 仓储/16 测试类”硬编码计数、补齐 `AgentRuntime` 能力协商与恢复方法、同步 `RunStatus` 7 态与 `MessageContentType` 真实大写 4 态枚举。
- [cm-agent-agentscope-adapter/README.md](../../../cm-agent-agentscope-adapter/README.md)：补入 `slf4j-api` 依赖、动态 `Supplier<AgentScopeRuntimeOptions>` 热生效、`permissionEnabled`、`ProjectDisclosureModel`、Token 用量与独立 `progressConsumer` 事件表；将无编号章节纳入 `6.1`；按主题重构测试结构并彻底消除第 12 节自相矛盾。
- [README.md](../../../README.md)：同步微调 `cm-agent-persistence` 行描述为 `V1–V37，含 8 个公共脚本与各 29 个方言脚本`，与 `deployment.md`、`operations.md` 完全一致。

### 1.5 工作包与索引
- 新增本次独立任务的六份需求工作包文档，并在 [docs/superpowers/README.md](../README.md) 顶部追加本主题入口。

## 2. 与原设计的差异

- 额外在执行 `T2` 前发现 `docs/configuration.md` 在 HEAD `1a7fee7` 已缺失 `"JSON Pointer"` 导致既有 `DynamicToolDocumentationContractTest` 存在隐性失败风险，因此在动态 HTTP 工具段落精准补回 V7 移除历史 JSON Pointer 映射的事实说明；其余 `D1`–`D5` 全部按原设计落地。

## 关联文档

- [待办清单](../checklists/2026-12-11-project-docs-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-project-docs-optimization-design.md)
- [实施计划](../plans/2026-12-11-project-docs-optimization.md)
- [执行提示词](../prompts/2026-12-11-project-docs-optimization-prompt.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-project-docs-optimization-ledger.md)
