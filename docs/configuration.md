# 配置说明

本文说明服务端配置、安全约束和典型使用条件（基线最后核验于 2026-12-11）。启动前必须核对当前代码版本、激活的 Profile、外部配置与环境变量；文中 Java 属性默认值与 Server 内置基线值不等于运行实例最终值，排查时不要输出凭据。全量 `cm-agent.*` 规范键、允许范围与热生效标记请同步参阅 [全量自定义配置参考](application-custom-reference.yml)。

## 按场景查找

- **启动与基础**：[内置配置层次与单位约定](#内置配置层次与单位约定)、[Profile 选择](#profile-选择)、[基础配置](#基础配置)、[JDBC 与 Flyway](#jdbc-与-flyway)。
- **安全与热生效**：[安全配置](#安全配置)、[生产认证边界](#生产认证边界)、[V3 系统配置页与热生效边界](#v3-系统配置页与热生效边界)、[审计与错误语义](#审计与错误语义)。
- **运行时与模型**：[AgentScope 真实 Runtime](#agentscope-真实-runtime)、[执行模式与切换](#执行模式与切换)、[审批主动过期扫描](#审批主动过期扫描)、[会话审批历史查询](#会话审批历史查询)、[模型配置管理](#模型配置管理)、[模型目录发现](#模型目录发现)、[AgentScope Studio 本地调试](#agentscope-studio-本地调试)、[运行边界](#运行边界)。
- **工具与技能**：[动态 HTTP 工具](#动态-http-工具)、[MCP Streamable HTTP](#mcp-streamable-http)、[Skill 配置与权限](#skill-配置与权限)、[技能脚本沙箱与远程 Docker](#技能脚本沙箱与远程-docker)、[技能沙箱文件产物](#技能沙箱文件产物)。
- **工作区与项目**：[显式只读工作区参考资料](#显式只读工作区参考资料)、[工作区目录选择](#工作区目录选择)、[Windows 登记参考资料权限](#windows登记参考资料权限)、[本机只读导入存储基线](#本机只读导入存储基线t9)、[本机只读导入 API](#本机只读导入apit10)、[本地项目开发工作区](#本地项目开发工作区)、[本机客户端功能开关](#本机客户端功能开关)。
- **诊断排查**：[模型接口失败诊断](#模型接口失败诊断)。

## 模型接口失败诊断

模型接口失败时，问答同步响应、SSE completed 与历史 Run 查询通过 `errorMessage` 返回实际上游 HTTP 状态和结构化错误说明的脱敏摘要。失败还返回 `errorCode=RUNTIME_EXECUTION_FAILED`、`errorId=runId`，可用该编号检索运行诊断日志；没有结构化错误说明时明确提示未提供，不暴露原始异常或完整响应。

Server 默认设置 `logging.level.io.agentscope.core.model.transport.JdkHttpTransport=ERROR`，因为 AgentScope 2.0.2 在该 logger 的 WARN 中直接打印 URL 和原始错误响应；原生 DashScope Provider 的日志也可能输出 SSE 原文与原始异常，因此 `logging.level.io.agentscope.extensions.model.dashscope` 设为 `"OFF"`。由适配器记录安全的错误原因及 tenant/Agent/Run 关联信息。生产不要重新打开这些会输出原文的日志来排查模型问题；优先使用前端显示的 errorId。升级后需重启 Server，再刷新控制台；旧失败记录只有当时保存的说明，无法恢复上游原文。

## 显式只读工作区参考资料

`cm-agent.workspace-context.enabled` 的属性初始值为 `false`，公共配置或外部配置可以覆盖。管理员可将私有参考资料绑定到明确的 tenant/Agent；该映射使资料可供该租户中获准运行此Agent的主体使用，不授予业务工具权限。Controller/模型不能提交宿主路径。启用后实际Runtime须声明支持；内置ReAct与Harness支持，旧自定义Runtime默认拒绝启用。

```yaml
cm-agent:
  workspace-context:
    enabled: false # 完成验收并配置私有资料后由部署者显式开启
    root-directory: /srv/cm-agent-reference
    max-files: 4
    max-file-bytes: 16KB
    max-total-bytes: 32KB
    read-timeout: 2s
    bindings:
      - tenant-id: 00000000-0000-0000-0000-000000000001
        agent-id: 00000000-0000-0000-0000-000000000002
        directory: tenant-1/agent-1
        files: [guide.md, reference.json]
```

示例ID必须替换为实际可信租户和Agent。根必须位于应用仓库、用户主目录及其祖先之外，并是所有者私有的本地可读目录；Windows可使用独立盘符私有目录，先配置仅所有者ALLOW的ACL。服务只读取，不自动创建资料根或修改已有权限。父目录也应防止不可信替换；同一服务账号和部署管理员为可信文件系统写入者。禁止用用户目录/应用仓库的挂载别名或网络共享作为来源，资料不得包含凭据。

文件逐项声明，不扫描目录，仅接受UTF8 `.md/.txt/.json/.csv`。默认4文件/16KB单文件/32KB累计，经 V37 与 `WorkspaceImportLimits` 统一放宽后硬上限为 **16文件 / 256KB单文件 / 512KB累计**；读取预算配置范围 **10ms–10s**（默认 `2s`），为协作检查预算，不保证操作系统阻塞I/O可强制终止。禁止路径逃逸、符号链接、目录联接/重解析及别名；Unix硬链接拒绝，Windows仍依赖私有ACL和可信管理员。

首次Run固定资料及SHA-256版本，审批恢复使用原加密快照；源文件更新仅影响新Run。映射关闭/移除/变化会拒绝旧快照恢复；缺失、过期或损坏不能重新读取最新资料代替。资料正文在原`runtime_checkpoints`使用宿主AES-GCM密钥保存，不新增表；`workspace_context_v1`和守卫键共用审批TTL并随整个状态槽终态/过期清理。管理员不能选择性删除状态键后继续原Run。

资料作为模型用户消息中的JSON参考数据，系统只追加数据使用规则；没有原生文件工具、UI上传、任意路径、Shell或自动权限授权。按目标模型上下文窗口收紧字节预算，当前不自动压缩或调用真实tokenizer。受控 Harness T2–T6 阶段验收及证据索引见 [Harness 模块说明](harness-module.md)。

## 内置配置层次与单位约定

服务端内置配置文件已收敛为 4 份，不再维护按数据库或单功能拆分的冗余 Profile 文件（原 `mysql`/`postgres`/`supabase`/`skill-sandbox` 及历史 `cm-agent.config.*` 桥接变量均已移除）：

- `application.yml`：公共基线，定义全部 `cm-agent.*` 规范键与保守默认值；通过 `spring.profiles.active: ${CM_AGENT_PROFILE:local}` 默认激活 `local`，并通过 `spring.profiles.group` 将 `prod`/`supabase` 映射到 `production`。
- `application-local.yml`：本地开发与局域网联调 Profile，自动可选加载仓库根目录 `.env`（OS 环境变量与外部配置优先级更高）；默认监听 `127.0.0.1:8080`、使用 `jdbc` + `harness` + 审批开启、开启内置示例工具并预置 `settings:*` 与 `project:*` 本地联调权限，而 `workspace-context`、`imports`、`local-projects`、`allow-non-loopback` 默认保持 `false`。切换 MySQL 或 PostgreSQL 仅需修改 `.env` 中的 `CM_AGENT_JDBC_*`。
- `application-test.yml`：自动化测试 Profile，默认使用 `memory`、`fake-runtime-enabled=true` 与代码/CI 注入的测试凭据，关闭内置示例工具。
- `application-production.yml`：生产与类生产安全基线（同时服务 `prod`/`supabase`），强制 `jdbc`、真实 AgentScope 运行时，关闭 `fake-runtime`、`bootstrap-admin`、公开 API 文档、`studio`、明文 HTTP、沙箱与文件产物默认开关。

**单位约定（Duration 与 DataSize）**：
- 时长配置使用 Spring `Duration` 格式（如 `100ms`、`30s`、`15m`、`7d`）。
- 大小配置（HTTP 响应、模型目录、Skill、沙箱、文件产物、工作区参考资料与本机导入共 7 个配置类）统一使用 `@DataSizeUnit(DataUnit.BYTES) DataSize`，推荐使用 `16KB`、`256KB`、`4MB`、`256MB`、`1GB`（1024 进制：1KB=1024B），同时向下兼容无单位纯数字（按字节解析）。

## Profile 选择

`local`/`test` 可按需使用 fake runtime；生产 profile 必须关闭 fake runtime、启用 AgentScope Runtime，并使用外部签发、受控验证的 JWT。

公共 `application.yml` 通过 `spring.profiles.active` 选择环境（默认回退 `${CM_AGENT_PROFILE:local}`），也兼容使用 `CM_AGENT_PROFILE` 作为 profile 选择器；若显式将 Profile 置空，`ProfileSafetyValidator` 会拒绝启动。部署时推荐显式设置 `spring.profiles.active`，例如：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=local"
```

| Profile | 用途 | 持久化与安全边界 |
| --- | --- | --- |
| `local` | 本地开发和联调（无参默认激活） | 自动可选加载根目录 `.env` 自由切换 MySQL、PostgreSQL 或 memory；默认 `jdbc`、`harness`、`bootstrap-admin` 与 `local-examples`；监听 `127.0.0.1`，凭据仅限本地 |
| `test` | 自动化测试 | 使用 `memory`、`fake-runtime` 和测试 bootstrap admin；测试凭据由代码/CI 注入 |
| `production`（分组别名 `prod`、`supabase`） | 生产或类生产（含 Supabase PostgreSQL） | 必须使用 JDBC，关闭 fake runtime、bootstrap admin、公开 API 文档、Studio、明文 HTTP 与内置示例工具；不区分数据库方言，统一由 `CM_AGENT_JDBC_*` 决定 |

`prod` 与 `supabase` 通过 Spring `spring.profiles.group` 复用 `application-production.yml`，无需单独维护重复的 Profile 文件。生产 profile 启动时，如果缺少安全 JWT secret、误用 memory、启用 bootstrap admin 或混入不允许的 profile，服务应启动失败。

## 基础配置

下表汇总服务端公共基线 `application.yml` 与 Java 属性默认值的核心配置项；完整键清单、允许范围与 `[热生效]`/`[部署期只读]`/`[安全红线]` 标注见 [全量自定义配置参考](application-custom-reference.yml)。公共配置、Profile、V3 持久化热覆盖（Flyway V36）、外部 YAML、环境变量及启动参数会按优先级合并，启动前应核对目标环境最终生效值。

| 配置项 | 基线值 | 说明 |
| --- | --- | --- |
| `server.port` | `8080` | 服务端监听端口 |
| `server.address` | `127.0.0.1` | 默认仅监听回环地址；局域网调试时可在 `.env` 设 `CM_AGENT_SERVER_ADDRESS=0.0.0.0` |
| `spring.profiles.active` | `${CM_AGENT_PROFILE:local}` | 运行环境选择器；生产必须显式设为 `production`/`prod`/`supabase` |
| `cm-agent.fake-runtime-enabled` | `false`（Starter 默认 `true`） | 仅 `local`/`test` 可按需启用，生产 Profile 强制为 `false`，且与 `agentscope.enabled` 互斥 |
| `cm-agent.local-examples.enabled` | `false`（`local` 默认 `true`） | 非生产 JDBC 环境下为固定示例租户装配内置 `echo`/`add` LOCAL 示例；生产 Profile 强制禁用 |
| `cm-agent.agentscope.enabled` | `false`（`local`/`production` 为 `true`） | AgentScope 真实 Runtime 开关；生产 Profile 必须为 `true` |
| `cm-agent.agentscope.execution-mode` | `react`（`local` 为 `harness`） | 全数据集执行策略，仅支持 `react`、`harness`；未知值启动失败，切换须停机排空 |
| `cm-agent.agentscope.model-timeout` | `60s` | 单次模型阶段超时时间，V3 在线热改硬限制 `1s`～`600s` |
| `cm-agent.agentscope.tool-timeout` | `30s` | AgentScope 工具执行超时时间，V3 在线热改硬限制 `1s`～`300s` |
| `cm-agent.agentscope.model-max-attempts` | `2` | 模型最大尝试次数，范围为 `1`～`5` |
| `cm-agent.agentscope.studio.enabled` | `false` | 是否启用 AgentScope Studio 开发期消息转发；生产 Profile 及启用本地项目时禁止启用 |
| `cm-agent.agentscope.studio.url` | Java `http://localhost:8000` / YAML `http://localhost:3000` | Studio HTTP/WebSocket 地址；仅接受不含用户信息、查询串和片段的 HTTP(S) 绝对地址 |
| `cm-agent.agentscope.studio.project` | Java `cm-agent` / YAML `cm-agent-local` | Studio 中归集当前服务实例的项目名称 |
| `cm-agent.agentscope.studio.run-name` | Java `cm-agent` / YAML `cm-agent-local` | Studio 中当前服务实例的 Run 名称，不对应单个 CM Agent `runId` |
| `cm-agent.persistence.mode` | `memory`（`local`/`production` 为 `jdbc`） | `memory` 只允许本地开发和测试；生产 Profile 必须为 `jdbc` |
| `cm-agent.skills.enabled` | `false`（`local` 为 `true`） | 是否允许创建、更新、启用和绑定文本型 Skill；关闭后保留历史读取、停用与解绑 |
| `cm-agent.skills.allowed-resource-types` | `.md,.txt,.json,.yaml,.yml,.csv,.html,.js,.cjs,.sh,.xsd,.xml` | Server `application.yml` 基线白名单（Java 默认前 6 项）；入口 `SKILL.md` 始终保留 |
| `cm-agent.default-tenant-code` | `default` | 默认租户标识 |
| `cm-agent.mcp.enabled` | `false`（`local` 为 `true`） | 是否注册无状态 MCP Streamable HTTP 端点；启用时必须同时配置非空 Origin 和 Host 白名单 |
| `cm-agent.mcp.endpoint` | `/mcp` | MCP 端点的单一路径，不能包含查询串、片段、通配符或结尾斜杠 |
| `cm-agent.http-tools.enabled` | `false`（`local` 为 `true`） | 是否允许动态 HTTP 工具出站执行；生产环境必须显式开启 |
| `cm-agent.http-tools.allow-http` | `false` | 是否允许明文 HTTP；生产 Profile 强制锁定为 `false` |
| `cm-agent.http-tools.allowed-hosts` | 空 | HTTP 工具允许访问的精确主机白名单；为空时拒绝所有出站请求 |
| `cm-agent.http-tools.min-timeout` | `100ms` | 单工具最小请求超时 |
| `cm-agent.http-tools.max-timeout` | `30s` | 单工具最大总超时；请求、重定向和 Secret 解析共用该时限 |
| `cm-agent.http-tools.max-response-bytes` | `256KB` | 脱敏前后均受约束的响应上限（支持 DataSize 或纯字节数），超过上限返回固定受控失败 |
| `cm-agent.http-tools.max-redirects` | `3` | 同源重定向最大次数；每跳均重新校验协议、主机与地址安全性 |
| `cm-agent.model-catalog-discovery.allow-http` | `false` | 是否允许模型目录发现使用明文 HTTP；生产 Profile 强制锁定为 `false` |
| `cm-agent.model-catalog-discovery.allowed-hosts` | OpenAI / DashScope 官方主机（Server 基线含 `opencode.ai`） | 模型目录发现的精确主机白名单；自建网关必须显式加入 |
| `cm-agent.model-catalog-discovery.timeout` | `5s` | 单次目录请求的连接与读取超时，必须为正数 |
| `cm-agent.model-catalog-discovery.max-response-bytes` | `128KB` | 目录响应体上限，超过后返回受控失败 |
| `cm-agent.model-catalog-discovery.max-models` | `200` | 单次返回给控制台的模型名称上限 |

## V3 系统配置页与热生效边界

V3 控制台提供 `/console/v3/settings.html`（短路径 `/console/v3/settings`，后端接口 `GET/PUT /api/system-settings`），用于在运行期安全管理白名单热生效策略并查看基础设施/安全密钥的脱敏诊断。该页面仅在 V3 提供，V1/V2 不新增入口。

### 独立平台级权限与本地联调开关

- `settings:read`：允许读取 `/api/system-settings`（含 8 大分组的当前生效值、部署基线值、脱敏基础设施/密钥就绪诊断与 `execution-mode` 只读排空计数）；无 write 权限时页面自动降级为只读诊断模式。
- `settings:write`：允许在线修改白名单内的热生效配置项，或将单个/多个已覆盖项恢复为部署默认值；每次写入必须填写中文变更原因并同步记录严格安全审计（`SETTINGS_UPDATE`），审计失败时拒绝提交且不修改内存或数据库状态。
- 生产环境（`prod` / `production` / `supabase`）仅能通过外部身份系统为平台运维主体授予上述权限。
- Java 属性默认及 `test` Profile 下，Bootstrap 初始管理员**默认不附带** `settings:read` / `settings:write`；`application-local.yml` 为方便本地联调已预置这两项，如需在其他非生产配置中控制，可显式设置：

```yaml
cm-agent:
  security:
    bootstrap-admin-settings-permissions:
      - settings:read
      - settings:write
```

该属性仅接受 `settings:read` 与 `settings:write`（不可重复、禁止其他权限码），在 `prod` / `production` / `supabase` profile 下由启动校验强制拒绝。

### 配置生效优先级与安全边界

- 生效优先级为：**硬编码安全上限 > 严格生产 Profile 门禁 > 持久化热生效覆盖（Flyway `V36`） > 部署 YAML / 环境变量 > 属性默认值**。
- **支持在线热生效的 6 大白名单域**（精确可热改键清单以 [全量自定义配置参考](application-custom-reference.yml) 中的 `[热生效]` 标记为准，非白名单键如 `skills.sandbox.enabled`/`image`/`max-concurrent`、`approval-expiry.interval`、`workspace-context.enabled` 均保持部署期只读）：
  1. 运行时与审批：`cm-agent.agentscope.{model-timeout,tool-timeout,model-max-attempts,permission-enabled,approval-ttl}`、`cm-agent.approval-expiry.{enabled,batch-size}`；
  2. 出站网络与模型目录发现：`cm-agent.http-tools.{enabled,allow-http,allowed-hosts,min-timeout,max-timeout,max-response-bytes,max-redirects}` 与 `cm-agent.model-catalog-discovery.{allow-http,allowed-hosts,timeout,max-response-bytes,max-models}`；
  3. MCP 校验白名单：`cm-agent.mcp.{allowed-origins,allowed-hosts}`；
  4. 技能容量、沙箱超时与产物保留期：`cm-agent.skills.{enabled,allowed-resource-types,max-*}`、`cm-agent.skills.sandbox.{timeout,max-input-bytes,max-output-bytes,allowed-targets}`、`cm-agent.skills.sandbox.artifacts.{retention,collection-timeout}`；
  5. 工作区与本机导入预算/配额/TTL：`cm-agent.workspace-context.{max-files,max-file-bytes,max-total-bytes,read-timeout}`、`cm-agent.workspace-context.imports.{enabled,max-*,draft-ttl,ready-ttl}`；
  6. 本机客户端与项目 TTL/超时及轨迹透出：`cm-agent.local-client.{pairing-ttl,challenge-ttl,run-grant-ttl,operation-timeout}`、`cm-agent.local-projects.{selection-ttl,expose-tool-trace-payload}`、`cm-agent.client-projects.{selection-ttl,expose-tool-trace-payload,query-ttl,status-retention,command-task-ttl,command-barrier-timeout}`。
- **单轮冻结原则**：已开始的 Run 保持其启动时冻结的运行时选项与预算，在线修改仅作用于后续新建 Run 或新发起的出站/导入/选择请求。
- **严格生产 Profile 门禁**：处于 `prod` / `production` / `supabase` 时，严禁在线将 `cm-agent.http-tools.allow-http` 或 `cm-agent.model-catalog-discovery.allow-http` 设为 `true`（返回 `403 SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE`）；即便数据库中残留历史覆盖也会在启动加载与多实例刷新时被忽略并强制保持关闭。而 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload` 不受此 Profile 限制，任意环境均可随时热切换开启或关闭。
- **严禁在线修改的只读红线项**：JWT 密钥、Bootstrap 管理员密码、全部 AES-256 主密钥、数据库 JDBC 连接凭据、宿主机私有目录/状态卷路径、本机命令 `.exe` 工具链、Profile 与监听端口、`cm-agent.agentscope.execution-mode`（页面仅提供只读排空计数诊断，切换仍必须停机排空后改外部部署配置重启）。
- **持久化与多实例同步**：JDBC 模式通过 Flyway `V36`（`platform_settings_meta`、`platform_setting_overrides` 及 `permissions` 字典）保存热覆盖并使用全局单调版本号乐观锁（并发冲突返回 `409 SYSTEM_SETTINGS_CONFLICT`）；接口响应附带 `Cache-Control: no-store`，绝不回显任何密钥、密码、完整 JDBC URL 或宿主机绝对路径。

## 执行模式与切换

通过受控外部 YAML 设置 `cm-agent.agentscope.execution-mode: harness` 或使用完整 Spring 属性覆盖。此模式不是 Agent/API 请求参数；属性初始值为 `react`，实际模式以合并后的部署配置和数据集模式记录为准，不能假定当前工作树仍为 ReAct。Core、Harness、Provider 和 Studio 等 AgentScope 构件统一使用 2.0.2，MCP Server 2.0.0 与示例客户端 0.17.0 保持原版本。

默认运行时启动时激活选定模式。JDBC 的 V21 `runtime_execution_modes` 是系统部署元数据，仅保存一个数据集的模式与更新时间；短事务行锁串行化切换，非终态 Run、非终态 TEST 和全部检查点（包括过期或孤立记录）均阻塞切换，不自动删除。相同模式重启不阻塞已有审批恢复。每次运行及恢复在凭据读取前核对持久化模式；旧模式实例返回 `DENIED` 和“执行模式已切换，请排空旧实例并重启服务”，后台使用 `errorId=runId`、`RUNTIME_MODE_CONFLICT` 关联。数据库读取失败继续按执行失败处理，不默认认为匹配。

自定义 `AgentRuntime` 仍优先于默认装配。替换 memory 仓储的宿主若要切换默认运行时模式，须提供与实际 Run、TEST、检查点相连的 `RuntimeExecutionModeRepository`，不能用默认空存储证明排空；memory 模式只用于本地/测试。模式切换步骤及旧二进制限制见[运维说明](operations.md)。受控Harness的T2–T6阶段验收已完成；实际生产部署仍须单独满足身份、原密钥/密文恢复、全部实例排空及正式入口条件，最新状态见[模块说明](harness-module.md)。

## Skill 配置与权限

Skill 只接受 ZIP 中的 `SKILL.md` 和文本资源；不支持二进制、网络地址或写入型资源。资源扩展名由 `cm-agent.skills.allowed-resource-types` 配置，提交基线开放 `.md`、`.txt`、`.json`、`.yaml`、`.yml`、`.csv`、`.html`、`.js`、`.cjs` 和 `.sh`。扩展名控制导入范围，不授予执行权限；沙箱默认关闭。启用 `cm-agent.skills.sandbox.enabled` 后，白名单自动补入 `.py`，通过受治理的 `run_skill_script` 执行当前 Run 快照中的 Python 脚本；其他语言仍作为文本资源。`cm-agent.skills.enabled` 的属性初始值为关闭，启用前应先在 `test` 或隔离环境验证包结构、容量和模型上下文成本。服务端公开能力接口会返回当前允许扩展名、归档/解压大小、文件数、单资源/指令上限和单 Agent 绑定上限；浏览器不得自行放宽这些限制。

读取技能需要 `skill:read`，上传、版本更新和启停需要 `skill:write`。Agent 绑定同时要求 `agent:write` 与 `skill:read`，运行本身仍需要既有 `agent:run`；绑定不会授予任何业务 Tool 权限。生产变更权限后，应重新签发 JWT 或等待身份系统的短时令牌刷新，不能依赖前端隐藏按钮作为安全边界。

启用开关后，部署者仍应先备份 JDBC 数据库并完成 Flyway 迁移。新 Run 固定当前版本快照；更新技能不会修改旧 Run。停用、解绑或访问纪元变化会阻止旧 Run 后续读取和审批恢复，页面应提示重新发起，而不是自动重放消息或审批。

技能 `description` 最多包含 1024 个 Unicode 字符。JDBC 环境需应用 V18，将 `skill_versions.description` 从历史的 `VARCHAR(500)` 扩为 `VARCHAR(1024)`；否则长描述包可能解析成功后在落库时失败。该迁移保留既有内容、摘要和版本指针，不授予资源执行权限；原版文档技能仍须满足资源白名单、容量和运行依赖要求。

### 从本机 Codex 目录只读导入技能

当服务端与 Codex 运行在同一台机器与操作系统用户下（例如 `local` Profile 或 Windows 离线桌面版）时，可在启动期启用从本机 Codex 技能目录受控只读扫描并导入为**默认停用的候选技能**。读取根目录属于宿主机文件系统信任边界，因此本组配置**仅支持启动期绑定、不进入 V3 系统配置热生效**；在生产类 Profile（`production`/`prod`/`supabase`）启用时，`ProfileSafetyValidator` 直接拒绝启动。

| 配置项 | 默认值 | 环境变量占位符 | 用途与约束 |
| --- | --- | --- | --- |
| `cm-agent.skills.codex-import.enabled` | `false`（`local` 为 `true`） | `CM_AGENT_SKILL_CODEX_IMPORT_ENABLED` | 开关；生产类 Profile 强制禁止启用 |
| `cm-agent.skills.codex-import.roots` | 空列表 | — | 可选显式技能根目录；留空时优先 `$CODEX_HOME/skills`，否则回退 `${user.home}/.codex/skills` |
| `cm-agent.skills.codex-import.max-listed-skills` | `100` | — | 单次扫描最多返回的技能条目数，硬上限 `500` |

安全与治理约束：列表与导入接口（`GET /api/skills/codex-source/skills`、`POST /api/skills/codex-source/imports`）统一要求 `skill:write` 权限并记录拒绝审计；请求不接受任意路径，只接收服务端列表返回的相对 `sourceId`；扫描与读取全过程不跟随符号链接与 Windows 目录联接点/重解析点；对含不受支持附属文件的技能要求用户核对影响等级（`HIGH`/`LOW`）并显式勾选确认忽略，导入瞬间校验 `previewDigest` 防 TOCTOU 变更；被忽略文件永不落库，响应、日志与 `SKILL_CODEX_IMPORT` 审计均不含宿主机绝对路径。远程或容器部署无法访问用户本机目录时，能力接口返回不可用原因，ZIP 上传不受影响。

## 技能脚本沙箱与远程 Docker

### 技能容量与运行预算

以下数值取自 `SkillProperties`，单位为 UTF-8 字节或文件/尝试次数；部署覆盖值必须在 1 到硬上限之间。

| 配置项 | 默认值 | 硬上限 | 作用阶段 |
|---|---:|---:|---|
| `cm-agent.skills.max-zip-bytes` | 4194304（4 MiB） | 16777216（16 MiB） | 上传 ZIP 压缩大小 |
| `cm-agent.skills.max-expanded-bytes` | 4194304（4 MiB） | 4194304（4 MiB） | 导入时全部文件解压总大小 |
| `cm-agent.skills.max-files` | 256 | 512 | 导入文件数量 |
| `cm-agent.skills.max-instruction-bytes` | 32768（32 KiB） | 32768（32 KiB） | `SKILL.md` 正文大小 |
| `cm-agent.skills.max-resource-bytes` | 262144（256 KiB） | 1048576（1 MiB） | 导入时单个资源大小 |
| `cm-agent.skills.max-path-length` | 240 | 240 | 资源相对路径长度 |
| `cm-agent.skills.max-bound-skills` | 20 | 20 | 单 Agent 技能绑定数量 |
| `cm-agent.skills.max-run-bytes` | 8388608（8 MiB） | 8388608（8 MiB） | 单 Run 固定技能快照准备大小 |
| `cm-agent.skills.max-load-attempts` | 32 | 32 | 单 Run 累计读取/准备尝试次数 |
| `cm-agent.skills.max-loaded-bytes` | 16777216（16 MiB） | 16777216（16 MiB） | 单 Run 累计读取与沙箱资源准备预算 |

导入容量与运行预算分别检查：包能导入不代表可以无限次读取或执行。沙箱每次准备会将固定版本的全部资源和 `SKILL.md` 一起预留到累计预算中；之前的模型读取也计入同一 Run 预算。次数用尽或新资源超过剩余字节预算均返回 `413/SKILL_LOAD_LIMIT_EXCEEDED`，默认 32 次仍保持，不应在同一 Run 盲目重试。新 Run 重新计量。

这些属性不属于 `cm-agent.skills.sandbox`。独立解析器的 `SkillPackageLimits.defaults()` 保留历史保守值，服务端导入使用 `SkillProperties.toPackageLimits()` 的配置快照。修改源码或部署配置后需按发布流程构建/重启才能生效；实际配置覆盖可能比这里的默认值更严格。

HTTP 上传还受 `spring.servlet.multipart.max-file-size` 和 `spring.servlet.multipart.max-request-size` 限制。扩大 ZIP 配置并不会自动扩大 multipart 限制，部署者需同时核对两者。

### 沙箱执行与连接配置

以下配置均属于 `cm-agent.skills.sandbox`，默认值以当前 Server 配置类为准，已直接整合在 `application.yml` 中。表中的环境变量占位符可直接通过 `.env` 或部署环境注入，也可以直接通过外部 YAML 或 Spring 配置设置完整属性名。`—` 表示未提供专用环境变量占位符。

### 执行策略与凭据管理

Windows Server 调用远程 Linux Docker 时，固定 Python 引导程序使用 Base64 包裹以避免 Java→Docker CLI 参数传递破坏双引号。包裹内容只来自服务端固定代码，技能脚本和输入仍经 stdin，不增加用户可配置的命令或降低隔离限制。旧 Server 在文件产物模式可能于输出 `CMA1` 前报 Python 语法错误；更新并重启 Server 后再 TEST，无需重新制作 DOCX 技能 ZIP。

| 完整配置项 | 默认值 | 环境变量占位符（`application.yml` 直接绑定） | 用途与约束 |
| --- | --- | --- | --- |
| `cm-agent.skills.sandbox.enabled` | `false` | `CM_AGENT_SKILL_SANDBOX_ENABLED` | 技能脚本执行开关；生产 Profile 强制覆盖为 `false`。技能管理开关 `cm-agent.skills.enabled` 单独配置 |
| `cm-agent.skills.sandbox.image` | `python:3.12-alpine` | `CM_AGENT_SKILL_SANDBOX_IMAGE` | 部署者指定的可信 Python 镜像，须在实际 Docker daemon 预拉取；生产建议固定 digest，执行时不自动拉取 |
| `cm-agent.skills.sandbox.runtime` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_RUNTIME` | 可选强化 OCI runtime；为空使用 Docker 默认值，明确指定后不可用则失败，不自动回退 |
| `cm-agent.skills.sandbox.timeout` | `15s` | — | 整次容器启动、输入与执行预算，允许 `1s`～`20s`；应小于 AgentScope 工具超时 |
| `cm-agent.skills.sandbox.max-input-bytes` | `32KB` | — | 脚本 stdin 的 UTF-8 大小上限，允许 `1B`～`32KB`（支持 DataSize 或纯字节数） |
| `cm-agent.skills.sandbox.max-output-bytes` | `32KB` | — | stdout 与 stderr 合计原始大小上限，允许 `1B`～`32KB` |
| `cm-agent.skills.sandbox.max-concurrent` | `2` | — | 单实例执行并发上限，允许 `1`～`2`；不是租户或集群总配额 |
| `cm-agent.skills.sandbox.backend` | `docker` | — | 已注册的后端标识；当前仅交付 Docker 实现，不能填写实现类或任意服务 URL |
| `cm-agent.skills.sandbox.allowed-targets` | 空列表 | `CM_AGENT_SKILL_SANDBOX_ALLOWED_TARGETS` | 部署者控制的远程 `host:port` 精确允许列表；空列表拒绝全部远程目标，不影响 LOCAL。推荐使用 YAML 列表，不接受通配符、CIDR 或 URL |
| `cm-agent.skills.sandbox.encryption-key` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_ENCRYPTION_KEY` | 控制台凭据加密的独立 32 字节随机主密钥，以 Base64 编码并由部署 Secret 注入；不得复用 JWT 或模型密钥 |

镜像与 runtime 名称在启动期校验，时间、输入输出及并发配置只能在上述范围内调整。禁网、非 root、只读根文件系统和 CPU/内存/PID 等隔离策略由执行器固定约束，未开放可放宽这些边界的配置项。导入、TEST、发布、绑定及 Run 授权要求继续生效。

主密钥缺失或无效时不会提供默认密钥：服务可按既有配置启动，但端点管理写入和已存远程凭据解密被拒绝，读接口只返回配置状态。此密钥用于租户端点凭据，部署默认连接的文件材料由部署者提供。更换主密钥前须安排旧材料解密与重新加密；当前没有自动跨主密钥轮换接口。生产端点使用 JDBC 持久化并完成 V16、V17 迁移，memory 仅限 local/test。

### 部署默认连接

| 完整配置项 | 默认值 | 环境变量占位符（`application.yml` 直接绑定） | 用途与约束 |
| --- | --- | --- | --- |
| `cm-agent.skills.sandbox.connection.mode` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_CONNECTION_MODE` | 空值保留历史本机环境兼容；显式模式为 `LOCAL`、`SSH`、`TLS` |
| `cm-agent.skills.sandbox.connection.host` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_HOST` | SSH/TLS 主机名或 IP，不含协议、用户信息和路径；须精确登记在允许列表 |
| `cm-agent.skills.sandbox.connection.port` | `0` | `CM_AGENT_SKILL_SANDBOX_PORT` | LOCAL 必须为 `0`；SSH/TLS 必须显式指定 `1`～`65535`，不会自动使用 `22` 或 `2376` |
| `cm-agent.skills.sandbox.connection.username` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_USERNAME` | SSH 主机账号；LOCAL/TLS 必须为空 |
| `cm-agent.skills.sandbox.connection.ssh-auth-type` | `KEY` | `CM_AGENT_SKILL_SANDBOX_SSH_AUTH_TYPE` | SSH 可选 `KEY`、`PASSWORD`，LOCAL/TLS 仅接受 `KEY`，不会自动尝试其他认证方式 |
| `cm-agent.skills.sandbox.connection.password-file` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_PASSWORD_FILE` | 仅 SSH PASSWORD 使用的部署 Secret 文件路径，不能直接填写密码 |
| `cm-agent.skills.sandbox.connection.private-key-file` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_PRIVATE_KEY_FILE` | SSH KEY 私钥或双向 TLS 客户端私钥文件；PASSWORD 必须清空 |
| `cm-agent.skills.sandbox.connection.known-hosts-file` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_KNOWN_HOSTS_FILE` | SSH 两种认证都必需的可信 known_hosts 文件；主机条目按原 host 别名匹配，不附端口 |
| `cm-agent.skills.sandbox.connection.ca-certificate-file` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_CA_CERTIFICATE_FILE` | 双向 TLS 的可信 CA 证书文件；PASSWORD 必须清空 |
| `cm-agent.skills.sandbox.connection.client-certificate-file` | 空字符串 | `CM_AGENT_SKILL_SANDBOX_CLIENT_CERTIFICATE_FILE` | 双向 TLS 的客户端证书链文件；PASSWORD 必须清空 |

| 连接方式 | 必需参数与材料 | 部署要求 |
| --- | --- | --- |
| LOCAL | `mode: LOCAL`，host/username 为空、port 为 0 | 本机 socket；Server 需要 Docker CLI |
| SSH KEY | host、port、username、私钥和 known_hosts；`ssh-auth-type: KEY` | Server 需要 Docker CLI 与 OpenSSH 客户端；私钥不能依赖交互口令 |
| SSH PASSWORD | host、port、username、密码文件和 known_hosts；`ssh-auth-type: PASSWORD` | Server 需要 Docker CLI；通过 JSch 内存认证，远端 sshd 须允许 password 认证，不支持 keyboard-interactive/MFA |
| TLS | host、port、CA、客户端证书链与私钥；username 为空 | Server 需要 Docker CLI；私钥为未加密 PKCS#8 PEM（RSA/EC），证书与私钥匹配，服务端 SAN 覆盖配置 host |

SSH 账号须能访问远端 Linux 的 `/var/run/docker.sock` 并允许 Unix socket 转发。账号密码指远端 SSH 主机认证，不是 Registry 登录或 Docker HTTP Basic。密码文件内容原样读取，不 trim：须非空，UTF-8 长度不超过 4096 字节，不含 NUL/CR/LF，也不能带末尾换行；总认证材料不超过 128KiB。KEY/TLS 不接受密码，PASSWORD 不接受私钥或 TLS 证书。部署文件由部署者管理，控制台不能提交这些文件路径；密码不进入 CLI 参数、子进程环境、日志、审计或浏览器存储。

远程目标的每个 DNS 解析地址均须通过安全校验，拒绝未指定、链路本地和组播地址；私网和回环目标也必须在允许列表中显式登记。连接固定已校验 IP，SSH 严格验证原 host 的 known_hosts，TLS 严格验证原 host 证书身份。显式 LOCAL/SSH/TLS 不继承全局 Docker context、DOCKER_HOST 或用户 SSH 配置。mode 留空只兼容本地 unix/npipe 的 DOCKER_HOST；旧远程 DOCKER_HOST 被拒绝，须迁移为 SSH/TLS。

### SSH 账号密码示例与运行期选择

可直接在部署的外部 YAML 中配置下述占位结构，或直接通过上表的环境变量占位符覆盖（原独立 `skill-sandbox` profile 已整合进 `application.yml`）。生产部署仍须满足已有 JDBC、JWT、真实 Runtime 等要求，不能把 `local`/`test` 混入生产组合。示例没有可用凭据，Secret 文件和主密钥由部署者提供。

```yaml
cm-agent:
  skills:
    enabled: true
    sandbox:
      enabled: true
      backend: docker
      image: python:3.12-alpine
      runtime: ""
      timeout: 15s
      max-input-bytes: 32KB
      max-output-bytes: 32KB
      max-concurrent: 2
      allowed-targets:
        - sandbox.example.invalid:22
      encryption-key: ${CM_AGENT_SKILL_SANDBOX_ENCRYPTION_KEY:}
      connection:
        mode: SSH
        host: sandbox.example.invalid
        port: 22
        username: sandbox
        ssh-auth-type: PASSWORD
        password-file: /run/secrets/sandbox-ssh-password
        known-hosts-file: /run/secrets/sandbox-known-hosts
        private-key-file: ""
        ca-certificate-file: ""
        client-certificate-file: ""
```

执行优先使用当前可信租户的默认端点；没有租户默认时使用上述部署连接。选择后的失败不会回退其他端点或本地。每次调用固定端点及配置、凭据和连接版本，运行期切换默认值不会改动已经执行中的连接。

控制台“技能管理 → 沙箱端点”管理的是租户端点元数据和加密凭据，不修改这些部署配置。API 的 `sshAuthType`、`credentials.password` 是请求字段，不是新增 YAML 配置；控制台只写密码并只读配置状态，不能提交主密钥、宿主文件路径、镜像或资源限额。权限、API、迁移和完整连接操作见[沙箱端点部署与管理](skill-sandbox-endpoints.md)。

## 模型配置管理

DashScope 原生 `baseUrl` 使用 `https://dashscope.aliyuncs.com`；AgentScope 2.0.2 原生客户端自行追加 `/api/v1/services/...`，不要重复填写 `/api/v1`。OpenAI 兼容协议使用 `https://dashscope.aliyuncs.com/compatible-mode/v1`。本项目 T6 两策略真实协议验收覆盖上述两个接口，不代表所有兼容网关均已验证。

`/api/model-configs` 提供当前租户模型元数据的列表、详情、创建、更新和删除接口。读取需要 `model:read`，创建与更新需要 `model:write`，删除需要 `model:delete`。请求体只包含：

```json
{
  "providerType": "OPENAI_COMPATIBLE",
  "displayName": "业务模型",
  "baseUrl": "https://models.example.com/v1",
  "modelName": "qwen-plus",
  "enabled": true
}
```

`baseUrl` 必须是没有用户信息和 URL 片段的 HTTP(S) 绝对地址。创建请求必须包含 `apiKey`，更新请求省略该字段或传 `null` 时保留原值，提供非空值时轮换密钥。API Key 在进入仓储前以 AES/GCM 加密写入 `encrypted_api_key`，响应、列表、详情、审计和日志均不包含 API Key 或密文。仍被 Agent 引用的模型配置不能删除，接口会返回明确的 `409 Conflict`；启动初始化器维护的固定系统默认配置也不能删除，但可以停用或更新。

## 模型目录发现

控制台（默认 V3 `/console/v3/model-configs.html`，兼容 V2）模型配置表单提供“获取模型列表”。它只调用 CM Agent 的同源接口，浏览器不会向供应商域名发送 API Key。创建前或编辑时更改了 Provider、基础地址的草稿，使用 `POST /api/model-configs/discover-models` 并只在本次服务端调用期间使用请求中的 API Key；未修改 Provider 和基础地址的已保存配置，使用 `POST /api/model-configs/{id}/discover-models`，服务端只会在当前 tenant 内读取已保存密文。两者均需要 `model:write`。

响应为 `{ "items": ["model-a", "model-b"] }`；服务端只接收并返回 `data[].id`，会去重、排序并限制到 `max-models`。第一版仅读取供应商返回的首个目录响应，不自动追页、不持久化或缓存模型目录。`404`、`405` 或目录结构不兼容会返回可手工回退的稳定错误码；页面不会覆盖当前已填模型名。

目录发现独立使用 `cm-agent.model-catalog-discovery.*`，避免继承动态 HTTP 工具的“默认拒绝所有主机”语义。Java 默认允许 `api.openai.com`、`dashscope.aliyuncs.com` 和 `dashscope-intl.aliyuncs.com`（Server `application.yml` 基线另含 `opencode.ai`）；其他 OpenAI Compatible 网关应由部署者显式配置精确主机名，例如：

```yaml
cm-agent:
  model-catalog-discovery:
    allowed-hosts:
      - models.example.com
    timeout: 5s
    max-response-bytes: 128KB
    max-models: 200
```

请求不跟随重定向，地址仍经过协议、主机和解析地址安全校验。不得在此配置、日志、审计或浏览器中放置 API Key；目录发现失败时使用 `errorCode` 与 `errorId` 关联日志，并改为手工填写模型名称。

## 动态 HTTP 工具

动态 HTTP 工具使用 `POST /api/tools` 创建，须有 `tool:grant` 权限；工具定义与 HTTP 配置在同一事务内保存，同一租户的工具名称唯一。服务端根据扁平 `parameters` 自动生成 Tool/MCP 输入 Schema，调用方不再提交手写 Schema 或历史 JSON Pointer 映射（Flyway V7 已移除旧映射列）。创建请求、参数类型与位置约束、控制台树形编辑及调试示例统一见[工具开发指南](tool-development-guide.md#4-创建-http-工具)，包括 [PATH、QUERY、BODY 和 BODY_ROOT 参数规则](tool-development-guide.md#43-扁平参数定义)。

`secretHeaders` 只允许 `secret/...` 格式的引用，不保存密钥值，也不向创建响应、审计、日志、调试或 MCP 响应返回值。部署方必须提供受控 `SecretProvider`，并确保其自身 I/O 超时与中断响应；缺失、超时或失败的解析只产生固定受控错误。开发与生产的 Secret 接入边界见[Secret Header](tool-development-guide.md#44-secret-header)。

HTTP 工具的属性初始值为关闭，实际开关以合并后的部署配置为准；启用不等于允许所有出站目标。URL 必须匹配 `allowed-hosts`，服务端拒绝回环、链路本地、私有/保留地址及其他 SSRF 风险地址。重定向只允许同源，且每次跳转再次执行 DNS/地址校验；总超时覆盖 Secret 解析、请求和重定向。响应采用固定大小上限并经脱敏后才返回。JDK HTTP 客户端无法在域名解析后将已校验 IP 与 TLS SNI 原子绑定，生产网络仍必须配置 egress 防火墙、受控 DNS 或代理，作为 DNS TOCTOU 的纵深防御。部署示例见[Server 前置配置](tool-development-guide.md#41-server-前置配置)。

调试入口仅支持 HTTP/LOCAL 工具，需要 `tool:debug`；HIGH 风险工具必须提交完全一致的工具名称。调试不创建 Agent 或 Run，仍经过同一治理、审计和输出脱敏链路；调用和错误响应示例见[调试 HTTP 工具](tool-development-guide.md#45-调试-http-工具)。

## MCP Streamable HTTP

MCP 端点在提交基线中默认关闭，实际生效值以部署配置为准。启用时，除 `cm-agent.mcp.enabled=true` 外，必须显式配置非空的 `cm-agent.mcp.allowed-origins` 和 `cm-agent.mcp.allowed-hosts`；任一白名单缺失都会使服务启动失败。可使用部署环境的等价环境变量或受控外部 YAML 提供列表，示例中的值仅用于说明：

```yaml
cm-agent:
  mcp:
    enabled: true
    endpoint: /mcp
    allowed-origins:
      - https://mcp-client.example.test
    allowed-hosts:
      - mcp.example.test
```

`POST /mcp` 使用 MCP Java SDK 2.0 的无状态 Streamable HTTP transport。`GET` 固定返回 `405`；关闭开关时端点不存在并返回 `404`。端点仍受 JWT 认证保护，不会因为启用 MCP 而变为公开接口；调用方还需要 `tool:mcp:invoke` 权限。每个 HTTP 请求都依据认证主体重新构建当前租户的工具目录，每次调用还会重新读取发布记录和工具定义，因此取消发布、禁用或配置漂移会即时生效。

只会公开已发布且启用的 HTTP/LOCAL 工具。创建工具时 `mcpPublished=true` 或通过 `PUT /api/tools/{id}/mcp-publication` 发布，取消发布使用 `DELETE /api/tools/{id}/mcp-publication`，两者均需要 `tool:grant`；控制台操作完成后会重新加载当前工具状态。HTTP 工具的端点必须与受治理配置一致，LOCAL 工具必须与当前注册快照一致。调用使用 `MCP` 来源进入统一受治理执行入口，不创建 Agent 或 Run。输入按 MCP Schema 校验；调用失败仅返回受控 MCP 错误文本，不返回密钥、URL、Cookie、异常栈或底层错误。

### 生产外部配置示例

直接按规范的 `cm-agent.*` 最终键名覆盖公共 YAML 属性（已移除历史 `cm-agent.config.*` 桥接变量）。生产配置应放在受控外部 YAML 或由 secret manager 生成并挂载的配置文件中：

```yaml
cm-agent:
  fake-runtime-enabled: false
  security:
    jwt-secret: <externally-controlled-jwt-verification-key>
  persistence:
    mode: jdbc
    jdbc:
      url: <controlled-jdbc-url>
      username: <least-privilege-db-user>
      password: <secret-manager-db-password>
      driver-class-name: org.postgresql.Driver
  agentscope:
    enabled: true
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
```

不要把上面的占位符替换后的值提交到 Git、镜像层、日志、审计消息或 API 响应。敏感配置不应通过文档中的固定值传播。

## AgentScope 真实 Runtime

阶段3使用 AgentScope Java `2.0.2`，支持 `OPENAI_COMPATIBLE` 和 `DASHSCOPE_NATIVE` 两种 Provider，分别由 AgentScope OpenAI 与 DashScope 扩展提供。启用真实 Runtime 必须满足：

```yaml
cm-agent:
  fake-runtime-enabled: false
  agentscope:
    enabled: true
    model-timeout: 60s
    tool-timeout: 30s
    model-max-attempts: 2
    permission-enabled: true
    approval-ttl: 15m
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
```

默认 `DatabaseModelCredentialProvider` 以 `tenantId + modelConfigId` 复合键读取数据库密文，并仅在当前模型调用期间解密。`CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY` 必须是 Base64 编码的 256 位 AES 主密钥；缺失、格式错误或无法解密时，调用只得到受控的“模型凭据不可用”结果。若部署平台使用 secret manager，可提供自定义 `ModelCredentialProvider` Bean。

`model_configs` 表保存模型 Provider、`baseUrl`、`modelName`、启用状态与 API Key 密文。明文 API Key 不得进入 DTO、日志、审计或异常，也不支持接口回显。

### OpenCode Go 会话路由

OpenCode Go 的基础地址使用 `https://opencode.ai/zen/go/v1` 时，供应商要求聊天请求携带 `x-opencode-session` 才能完成路由。CM Agent 对主机名精确为 `opencode.ai` 的 `OPENAI_COMPATIBLE` 配置自动使用本次服务端已创建的 `runId` 作为该 Header 值；同一次运行的重试复用同一个值。此 Header 不是模型配置字段，不能由浏览器、提示词或 API 请求指定，且不会附加到其他 OpenAI Compatible 网关。更新部署包后重启服务即可生效，无需重新保存 API Key。

AgentScope 2.0.0 在绑定可信 `RuntimeContext` 前可能探测无用户标识的默认状态槽。CM Agent 将这种只读探测视为未命中；任何实际状态读取、写入或删除仍要求 `tenantId:principalId` 格式的可信运行身份，不能因该兼容处理跨租户访问检查点。

真实运行同时提供兼容的单轮 Run API 和持久化会话 API。会话接口位于 `/api/agents/{agentId}/conversations`；续聊时固定读取最近 40 条、最多 60,000 字符的完整消息历史，不做自动摘要。该限制当前不是外部配置项，避免不同实例产生不一致的上下文边界。会话流式接口发送最终回答文本增量、受控执行进度及审批事件，不发送工具原始参数或工具原始输出。

`permission-enabled` 默认 `false`，用于保持已有工具放行策略的兼容升级。明确设为 `true` 时，内置ReAct/Harness仅依据可信持久化会话启用HIGH工具的ASK，每次具体调用进入 `WAITING_APPROVAL`；无会话的单轮Run及内置TEST对HIGH调用显式拒绝，返回 `DENIED`、固定中文原因和未授权工具记录，不调用业务网关、不创建待审批请求，终态删除检查点。已有运行级审批恢复服务不改变内置策略的这一判定。LOW/MEDIUM仍须经过治理网关二次授权。

AgentScope 2.0.2 的显式 ASK 规则优先于 `DONT_ASK` 的默认决策，因此无会话必须配置显式 DENY，不能只依靠模式切换。模式固定为会话 `DEFAULT`、无会话 `DONT_ASK`；是否具备会话由服务端可信请求决定，没有 `permission.*` 嵌套配置。框架规则拒绝在桥接器执行前发生，适配器补充拒绝记录；诊断日志以 `errorId=runId` 关联、使用 `FORBIDDEN` 原因码，不记录原始模型参数或凭据。Run 结果继续使用既有 `status/errorMessage/runId` 契约，不新增 HTTP 错误字段或状态映射。

`approval-ttl` 默认 `15m`，必须大于 0 且不超过 24 小时。审批请求保存脱敏摘要及原工具 ID、调用 ID、输入哈希，AgentScope 状态通过 AES/GCM 加密写入 `runtime_checkpoints`，终态或过期处理后删除。仅允许原运行发起人且同时拥有 `agent:run`、`agent:approve` 的主体决定，不支持独立审批人、长期预授权规则或无人值守暂停。正式模块已提供ReAct和受控Harness两种策略，属性初始值为react，AgentScope依赖保持2.0.2；策略选择见上方“执行模式与切换”。

## 审批主动过期扫描

一次遍历的截止时间保持不变，空页后才重置并纳入新到期候选；持续积压不会阻止回头重试先前失败项。积压期间刚到期请求可能需要等待下一次遍历，不能将扫描间隔视为严格完成时限。

以下配置由服务端绑定，生产默认开启，不需要在应用 YAML 中重复写入默认值：

```yaml
cm-agent:
  approval-expiry:
    enabled: true
    interval: 30s
    batch-size: 50
```

`interval` 为每轮结束后的等待时间，范围 1 秒～1 小时；`batch-size` 范围 1～100，非法配置启动失败。扫描独立于 `agentscope.permission-enabled`：关闭新审批不会停止历史审批收口。`enabled=false` 只关闭扫描，人工提交过期审批仍收口，权威查询保持只读。每轮读取一批，达到 10 秒后不再开始新项；单项 JDBC 事务有 10 秒超时，依赖连接建立仍应由部署的数据源超时约束。

候选跨租户发现只用于服务端系统任务，按到期时间及审批 ID 升序分页；每项仍验证可信 tenant、Agent、scope、会话/Run、版本和到期时间。截止时间相等即过期，实例应保持系统时钟同步。V14 添加 `(status, expires_at, id)` 扫描索引；无字段变更。单项失败推进游标，遍历到底后下一轮从头重试，关闭开关期间积压不会自动删除。

JDBC 的审批 EXPIRED、等待 Run DENIED、该 Run 检查点删除、关联 TEST FAILED 及严格审计共享短事务。memory 只保证单行竞争，不具备跨仓储回滚或重启恢复能力。扫描不授予工具权限、不调用 Runtime，也不接管已批准但结果未知的运行。

## 会话审批历史查询

会话审批历史无新增配置项，复用当前持久化模式和 V11 审批表。`GET /api/agents/{agentId}/conversations/{conversationId}/approvals/history?limit=20` 使用 `agent:read` 和会话归属校验；`limit` 范围为 1～100，后续请求的 `cursor` 使用响应 `nextCursor` 原值。响应 `{items, nextCursor}` 中仅有终态的脱敏视图；`nextCursor=null` 表示本次查询没有更早页。非法参数为 400/VALIDATION_FAILED，持久化不可用为 503/PERSISTENCE_UNAVAILABLE，并返回可关联日志的 `errorId`。历史读取不依赖开关当前是否开启，不会触发运行或自动过期处理。

控制台默认最新 20 条；“加载更早审批”追加旧页，“刷新记录”重新读取最新页。JDBC 才能跨服务重启保留历史；memory 仅用于本地与测试，刷新浏览器不清除进程内数据，但重启进程会丢失。完整操作见 [README](../README.md)。

## AgentScope Studio 本地调试

Studio 仅用于开发期可视化调试与链路回放，不替代 CM Agent 的运行记录、工具审计、权限或租户隔离。启动本地 Studio 服务后，在 `local` 或 `test` 等非严格 profile 显式启用：

```yaml
cm-agent:
  agentscope:
    studio:
      enabled: true
      url: http://localhost:8000
      project: cm-agent-local
      run-name: cm-agent-local
```

AgentScope 2.0.2 的 Studio 初始化会注册进程级系统消息 Hook；因此一个服务 JVM 只能使用一套 Studio 地址、项目和 Run 名称。所有该 JVM 内的 AgentScope 消息汇集到同一个 Studio Run，不能把 `run-name` 设为每个并发 CM Agent 请求的 `runId`。如果同一 JVM 已由其他初始化器用不同参数连接 Studio，服务会启动失败而不是覆盖全局连接。

严格 profile（`production`、`prod`、`supabase`）会拒绝 `enabled=true`，即使配置被外部覆盖也不会连接 Studio。Studio 转发的消息可能包含业务输入或模型输出，开发环境同样应避免输入不应离开本机或测试边界的敏感内容。

## JDBC 与 Flyway

| 配置项 | 环境变量占位符 | 说明 |
| --- | --- | --- |
| `cm-agent.persistence.mode` | — | `memory` 或 `jdbc` |
| `cm-agent.persistence.jdbc.url` | `CM_AGENT_JDBC_URL` | 启用 JDBC 时必须配置 |
| `cm-agent.persistence.jdbc.username` | `CM_AGENT_JDBC_USERNAME` | 使用最小权限账号 |
| `cm-agent.persistence.jdbc.password` | `CM_AGENT_JDBC_PASSWORD` | 仅从受控外部 YAML、环境变量或 secret manager 注入 |
| `cm-agent.persistence.jdbc.driver-class-name` | `CM_AGENT_JDBC_DRIVER_CLASS_NAME` | PostgreSQL 或 MySQL 驱动 |

JDBC 模式创建 DataSource，并在启动时由 Flyway 执行迁移。`CmAgentFlyway` 只扫描 `classpath:db/migration/*.sql` 中的公共迁移，并依据 JDBC 元数据加载 `db/migration/postgresql` 或 `db/migration/mysql` 中的当前数据库方言迁移，避免同时解析两种不兼容的注释 DDL。已发布的 `V1__init_schema.sql` 不修改；V8 为全部 18 张业务表和 135 个字段写入中文数据库原生注释。生产环境需先核对 Flyway 历史，再按发布流程应用新迁移。

V20 修复较大问答状态写入 MySQL 时的 `22001/1406` 错误：将 `runtime_checkpoints.encrypted_payload` 从 `TEXT` 扩为 `LONGTEXT`；PostgreSQL 保持 `TEXT` 并同步中文字段注释。状态会经过 JSON 序列化、AES/GCM 加密及 Base64 编码，旧 MySQL 字段的 65,535 字节容量可能在文件生成后保存运行状态时耗尽，不能按 TXT 文件本身的大小判断。迁移保留既有密文、状态槽和失效时间，不需要更换加密主密钥；修改技能文件大小配置不能替代 V20。更新服务端与 persistence 依赖后，按发布流程执行启动迁移并核对 Flyway V20 成功记录，再重试原问答。应用数据库 DDL 前应评估表规模和维护窗口；扩容仍受数据库通信包及应用既有限额约束，不表示允许无限状态。

## 安全配置

| 配置项 | 环境变量占位符 | 说明 |
| --- | --- | --- |
| `cm-agent.security.jwt-secret` | `CM_AGENT_JWT_SECRET` | 生产和类生产必须使用由外部身份系统/secret manager 或受控外部 YAML 管理的 JWT 验证密钥 |
| `cm-agent.security.bootstrap-admin-enabled` | — | `local`/`test` 可按需启用；`prod`、`production`、`supabase` 必须为 `false` |
| `cm-agent.security.bootstrap-admin-password` | `CM_AGENT_BOOTSTRAP_ADMIN_PASSWORD` | 不写入生产配置仓库、镜像、文档或日志；测试凭据由代码/CI 注入 |
| `cm-agent.security.public-api-docs-enabled` | — | 生产 profile 默认关闭公开 API 文档 |

生产 profile 不提供开发 JWT fallback。缺少 JWT secret 或违反 profile 安全约束时，服务应拒绝启动，而不是生成或回退到开发密钥。

### 生产认证边界

生产和类生产服务使用外部身份系统或受控认证服务签发的 Bearer JWT。服务从受控外部配置取得共享 HMAC 密钥以校验签名；该密钥的持有方也具备签发能力，必须限定可信签发方并保护密钥。解析时 `tenantId` 须能转换为 UUID，服务读取主体 `sub` 和 `permissions` 列表；缺少权限列表时按空列表处理，当前解析未显式强制主体字段存在。签名验证后的权限由服务端用于授权，身份系统不得让客户端自行指定这些可信声明。不得在 Git、镜像、命令行、日志或审计消息中保存密钥或令牌。

当前 `JwtService` 未配置 `issuer` 或 `audience` 的强制匹配，也未强制令牌包含 `exp`；JJWT 会校验已提供的 `exp`，但不能据此认为缺失 `exp` 的令牌会被拒绝。默认验证使用对称密钥，不能直接按标准公钥/JWKS 验证任意 OIDC 提供方令牌。生产接入前须核对签名算法、密钥及声明格式，并为签发方、受众、有效期和授权声明建立满足本环境要求的验证机制；如在受控入口执行，还须验证该入口不可绕过及令牌传递边界，不能仅凭部署网关就认定上述校验已覆盖。

`/api/auth/login` 是 bootstrap admin 登录入口，建议只在受控 `local`/`test` 开发测试环境中显式启用并配置凭据。登录处理器依据启用开关和凭据判断；`production`、`prod` 和 `supabase` 的启动安全校验禁止启用 bootstrap admin，因此生产调用该入口应被拒绝，生产调用方应携带外部签发的 Bearer JWT。`test` 的 bootstrap 凭据必须由测试代码、CI 或受控外部配置注入。

## 审计与错误语义

阶段2审计写入是严格路径。登录、权限拒绝、Agent 变更、工具治理和运行生命周期等关键动作写入失败时，不吞掉异常，不把请求伪装成成功；API 返回 HTTP `503 Service Unavailable`，日志只记录脱敏后的上下文。生产告警应区分审计失败、数据库连接失败和普通业务失败。

Run、ToolCall、Conversation 与 Message 使用当前认证主体的 tenant 条件读写；Conversation 还固定校验所属 Agent，消息使用会话内 sequence 正序分页。Run、Conversation 和 Audit 列表采用有界 cursor 分页，避免跨租户或无界扫描。消息数据库保存的是脱敏文本与受治理工具摘要，但仍属于敏感业务数据；生产数据库账号、备份、导出和保留策略必须按敏感数据管理。返回内容和日志中的输入、输出、错误消息经过敏感信息脱敏。

## 运行边界

- `memory` 仅限开发和测试，进程重启会丢失运行、工具调用和审计状态。
- JDBC 模式已接通 Run、ToolCall、Conversation、Message、Audit 的持久化与查询；`local`/`test` 的运行执行器可以由 fake runtime 提供结果。
- 真实 Runtime 的每次工具调用都通过治理网关重新读取定义并授权；工具定义中的 endpoint 只是元数据，不会被 Adapter 自动联网执行。
- 模型 timeout 或 Provider 故障会把运行收口为失败；授权拒绝优先映射为拒绝；审计失败保持严格语义并传播。AgentScope 2.0.2 的通用工具取消信号仍不能证明副作用已停止；会话停止使用独立受控信号关闭后续网关准入，并等待已经进入的调用实际退出，停止后暴露的基础设施失败不能被正常取消覆盖。
- 工具可能产生外部副作用。超时、中断或 Provider 重试不能证明外部系统已经回滚，工具实现与下游接口必须使用 `runId`、`toolCallId` 或业务幂等键实现去重。
- metrics、集中式日志/追踪、备份治理和 CI/CD 不应在当前配置文档中被视为已交付能力，对应工作列入[中文路线图](roadmap.md)的阶段4-5。

### 会话停止本轮

控制台会话聊天（默认 V3，兼容 V2）支持“停止本轮”，不提供暂停后续跑：已输出的脱敏正文保留，状态为 `CANCELLED` 后才能发送下一轮。`CANCELLING` 表示请求已登记但实际执行尚未安全退出，不能提前放开发送。SSE 断开、页面刷新或退出登录不会主动停止后台运行。

本能力没有新增配置键或数据库迁移，复用 Run 状态、审批版本和加密检查点。部署时必须同时更新 Server、Core、Adapter、Persistence 与 Console；旧版本不能识别新状态，不支持混合版本运行。可替换 Runtime 的 `supportsCancellation()` 默认返回 `false`，旧实现会明确拒绝停止，不能仅返回取消结果而忽略实际工具退出。

停止仅针对持久化会话运行，要求原发起主体和 `agent:run`；查询要求 `agent:read`。独立 TEST、单轮 `/runs` 和调试入口未增加停止 API。当前活跃执行句柄保存在本实例内存，不提供跨实例路由、执行接管或重启后补偿；多实例上线前需另行设计统一的执行租约与路由。具体响应与故障处置见[运维说明](operations.md#会话停止本轮)。

## 技能沙箱文件产物

配置前缀为 `cm-agent.skills.sandbox.artifacts`，绑定 `SkillSandboxProperties#getArtifacts()` 与 `SkillArtifactProperties`。文件开关默认关闭，启用沙箱不等于启用文件产物。可直接通过 `CM_AGENT_SKILL_ARTIFACTS_ENABLED`、`CM_AGENT_SKILL_ARTIFACTS_ROOT_DIRECTORY`、`CM_AGENT_SKILL_ARTIFACTS_ENCRYPTION_KEY` 环境变量或标准 Spring 属性注入对应配置。密钥必须是独立的 32 字节 Base64 Secret，不能复用 JWT、模型或沙箱端点密钥；目录必须是仓库与静态资源之外、服务账户独占的持久卷。

| 属性 | 默认值 | 约束/语义 |
|---|---|---|
| enabled | false | 文件收集与下载开关 |
| storage | filesystem | 首版实现；存储 SPI 可由部署代码替换，不提供 S3 |
| root-directory | 空 | 显式私有持久卷，不挂载进技能容器 |
| encryption-key | 空 | 独立 AES-256 密钥，不提供可用默认值 |
| allowed-types | .docx,.pptx,.pdf,.txt,.csv,.json | 只能收紧；与脚本资源白名单独立 |
| max-files-per-call | 8 | 1～8 |
| max-file-bytes | 4MB | `1B`～`4MB`，明文大小（支持 DataSize 或纯字节数） |
| max-total-bytes-per-call | 8MB | 不小于单文件，不超过 `8MB` |
| max-total-bytes-per-run | 32MB | 不小于调用预算，不超过 `32MB`；补偿删除不返还 Run 累计预算 |
| max-stored-bytes-per-tenant | 256MB | 不小于 Run 预算，不超过 `1GB`；实际删除才归还租户容量 |
| max-files-per-run | 64 | 不小于调用数量，不超过 64；含删除历史 |
| max-files-per-tenant | 4096 | 不小于 Run 数量，不超过 4096；未实际删除都占用 |
| retention | 7d | 1 分钟～30 天；成功发布时重新计算 |
| cleanup-interval | 5m | 10 秒～1 小时；每批最多 100 个候选 |
| collection-timeout | 5s | 大于 0 且不超过 5 秒，原脚本超时不会延长 |

启用示例（Secret 由部署系统注入）：

```yaml
cm-agent:
  skills:
    sandbox:
      artifacts:
        enabled: true
        root-directory: ${CM_AGENT_SKILL_ARTIFACTS_ROOT_DIRECTORY}
        encryption-key: ${CM_AGENT_SKILL_ARTIFACTS_ENCRYPTION_KEY}
```

生产还需启用技能和沙箱、配置 JDBC/Flyway。调用固定包内 Python 将附件写入 `/workspace/output`（环境变量 `CM_AGENT_ARTIFACT_DIR`）；容器退出前回传，stdout 仍受原 32 KiB 限额。二进制只保存在独立 AES/GCM 文件，不进入数据库 TEXT、模型上下文或检查点。DOCX/PPTX 有界检查 ZIP 结构并拒绝宏；PDF 检查格式标记，不保证任意文件安全或复杂文档兼容。首版只有固定 Python，原 Anthropic docx.zip 的 Node.js 动态脚本不在兼容范围。

正式/会话 Run 列表为 `GET /api/agents/{agentId}/runs/{runId}/artifacts`；TEST 为 `GET /api/skills/{skillId}/trials/{runId}/artifacts`；统一下载为 `GET /api/skill-artifacts/{artifactId}/content`。需当前认证、Run owner 和 `agent:read`；TEST 额外需要 `skill:read` 与原 TEST owner，会话复核原会话 owner。等待审批或失败不下载。响应仅附件下载，禁缓存，无 URL 令牌、预览、Range 和共享。

TEST 恢复入口为 `GET /api/skills/{skillId}/trials/latest?versionId={versionId}`，仅返回当前主体当前版本最近记录，无记录返回 `204`；需要 `skill:read` 和 `agent:read`，不自动执行或替用户发布。控制台最多并行下载两个文件，服务端每实例最多四项完整解密下载，单文件仍受 `4MB` 硬限额。下载租约 5 分钟，补偿扫描每批 100 项；同一文件被占用时返回可重试 `503`。

## 工作区目录选择

`cm-agent.workspace-context` 的属性初始值为关闭，部署配置可以覆盖；现有 `root-directory`、`bindings`、文件类型和预算继续生效。新增 `catalog` 最多登记 128 项，每项使用不复用的 UUID `id`，`name` 最多 120 个字符，`tenant-id` 唯一归属租户，`agent-ids` 显式列出获准 Agent。名称和根内相对位置只向通过读/运行权限校验的主体展示；服务端不扫描磁盘树，不接受 HTTP/模型指定 tenant、宿主路径或文件清单。

```yaml
cm-agent:
  workspace-context:
    enabled: true
    root-directory: /srv/cm-agent-reference
    max-files: 4
    max-file-bytes: 16KB
    max-total-bytes: 32KB
    read-timeout: 2s
    catalog:
      - id: 11111111-1111-4111-8111-111111111111
        name: 产品只读参考
        tenant-id: 00000000-0000-0000-0000-000000000001
        agent-ids:
          - 22222222-2222-4222-8222-222222222222
        directory: product-reference
        files: [guide.md, policy.txt]
        enabled: true
```

示例 UUID 必须替换成实际租户/Agent；路径位于 Server 可见的私有本地目录，不能位于应用仓库、用户主目录及其祖先，不能使用网络文件系统、链接或路径别名。仅逐项读取 `.md/.txt/.json/.csv`，不会自动读取整个目录。跨租户同物理目录、父子重叠与重复登记被拒绝；同租户原 `bindings` 可显式共享相同目录，不放宽文件与权限检查。

选择合同：`DEFAULT` 沿用旧 Agent 映射；`SELECTED` 必须带登记 `workspaceId`；`NONE` 明确不加入任何工作区资料，不能带 ID。原会话无绑定记录视为 DEFAULT。创建会话可省略请求体，也可传 `{"workspaceSelection":{"mode":"SELECTED","workspaceId":"11111111-1111-4111-8111-111111111111"}}`。独立同步及 SSE 单轮 Run 接口在原 `input` 外接受相同可选字段；会话消息只使用后端绑定，不支持每条消息覆盖选择。

| 接口 | 权限与行为 |
|---|---|
| `GET /api/agents/{agentId}/workspaces` | `agent:read` 和 `agent:run`；返回 enabled/readOnly、登记项及预算，关闭时 items 为空 |
| `GET /api/agents/{agentId}/conversations/{conversationId}/workspace` | `agent:read`；返回 selection/displayName/directory/version/editable/available |
| `PUT /api/agents/{agentId}/conversations/{conversationId}/workspace` | `agent:run`，仅空会话创建者；请求包含 workspaceSelection 与 expectedVersion |
| `GET /api/agents/{agentId}/conversations/{conversationId}/runs/{runId}/workspace` | `agent:read`，验证会话与 Run 关联后返回固定选择 |
| 原 Run 详情 | 增加 workspaceSelection 安全视图；不包含正文、宿主绝对路径或密钥 |

未知/跨租户/跨 Agent 目录统一 404，非创建者改绑 403，已发消息、版本冲突或撤销 409。参数错误 400，依赖或严格审计失败 503；正文读取继续沿用既有 WORKSPACE_CONTEXT 错误映射。错误包含中文原因、稳定 code 和与日志一致的 errorId；SSE 建连后使用 error 事件。写请求不自动重试，不确定结果时先 GET 核对。

新增 V22 的 `conversation_workspace_bindings` 与 `run_workspace_selections` 仅保存元数据；正文仍使用原加密检查点，表和字段均有中文原生数据库注释。服务需部署 schema 后运行；旧无选择记录不补猜目录。绑定变更与首发 Run/消息创建使用同一会话控制锁、JDBC 行锁和短事务，模型与文件读取在事务外。

## Windows登记参考资料权限

本节适用于`cm-agent.workspace-context.bindings`的DEFAULT资料与`catalog`的SELECTED资料，不新增配置键或任意可信账户白名单。Windows通过只读Win32 API取得原生安全描述符和SID；Server依赖`net.java.dev.jna:jna:5.17.0`，不需要额外的`jna-platform`、PowerShell、helper或JVM内部反射开关。非Windows不加载Advapi32/Kernel32，POSIX权限策略保持原样。

| 主体 | Windows判定 |
|---|---|
| 受信登记根的所有者 | 作为本轮固定基线，不接受请求指定的所有者 |
| LocalSystem | 固定SID `S-1-5-18`，允许显式或继承的权限项 |
| 本机内置Administrators | 固定SID `S-1-5-32-544`，允许显式或继承的权限项；同名域组不自动可信 |
| Everyone、Users、Authenticated Users及其他主体 | ALLOW仍保守拒绝，包括只读允许项；本轮仅增加两个系统身份兼容 |

不按中文/英文显示名、大小写或名称后缀判断身份。Windows系统管理权限不等于CM Agent的JWT/RBAC管理员权限，不会因此获得其他tenant或上传者的资料。原生适配只读权限信息，不设置ACL、不修改所有者、不绕过OS的实际读取拒绝。

检查范围是登记根、根内明确选中文件的中间目录及文件本身，不扫描整个目录，也不要求盘符根具有同样的私有ACL。子对象沿用固定根信任集合，其任意所有者不会被自动加入；子文件对普通用户开放也会拒绝。NULL/缺失/空DACL、未知ACE类型、不可识别的安全结构失败关闭，不依赖DENY抵消未知ALLOW来放行。仍保留原路径、目录联接/链接、网络卷、UTF-8、类型和4文件/16KiB/32KiB默认预算。

快照恢复和ASK保留前会重新检查Windows仍存在的原选中路径ACL，返回模型前也再次复核；不缓存跨Run授权结果。普通主体新获允许权限时，原审批恢复被拒绝。源文件删除仍可使用原冻结正文：仅缺失的叶子或中间对象不读取ACL，根及仍存活的选中祖先仍须可信；不会读取替代文件或重建正文。权限前后指纹复核降低变更竞争，不能宣称消除所有宿主文件系统竞态。

原生描述符最多128KiB、最多4096项ACE，逐次调用前后及循环检查现有`read-timeout`。Win32调用同步执行，不能强制抢占已进入内核的单次调用；超时后结果不交付，无后台自动重试。受控ACL拒绝沿用`WORKSPACE_CONTEXT_INVALID`及固定中文原因，读取/原生库/解析/释放基础设施失败沿用`WORKSPACE_CONTEXT_UNAVAILABLE`，前后端使用同一`errorId`，不向响应或日志输出路径、正文、完整ACL或账户列表。

本节不改变`workspace-context.imports`、Skill产物密文及Harness隔离目录的独立权限规则，不要求用户把上传存储根登记为catalog。升级后的正常系统权限兼容只针对登记参考资料，不能将其他存储混放或统一放宽。

## 本机只读导入存储基线（T9）

本节描述 T9 存储约束和 T10 API；后续代码已接入原生目录选择交互及 IMPORTED 会话/Run 的受控运行链。`cm-agent.workspace-context.imports.enabled` 的属性初始值为 `false`，实际值可能由配置覆盖；开启导入 API 还要求顶层 `workspace-context.enabled=true` 和可用的私有存储。READY 本身不保证可绑定或运行，仍需满足能力、归属、预算及运行时检查。原生窗口、真实 Provider 和 JDBC 等 T11–T14 整体验收仍未完成，具体范围见[实施账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。

输入存储独立于服务器登记根和 Skill 产物。配置位于 `cm-agent.workspace-context.imports`；以下是运维准备示例，只使用环境占位符，不能把真实密钥写入仓库：

```yaml
cm-agent:
  workspace-context:
    imports:
      enabled: false
      root-directory: ${CM_AGENT_WORKSPACE_IMPORT_ROOT}
      encryption-key: ${CM_AGENT_WORKSPACE_IMPORT_KEY}
      max-imports-per-owner: 8
      max-imports-per-tenant: 64
      max-bytes-per-owner: 256KB
      max-bytes-per-tenant: 2MB
      draft-ttl: 1h
      ready-ttl: 30d
      cleanup-interval: 5m
```

只有准备持久卷时才加入示例中的 `root-directory`/`encryption-key`，两者须同时有效；未配置卷不会自动创建目录或生成密钥。密钥为独立的 Base64 AES-256 随机密钥，不能复用模型凭据、JWT 或 Skill 产物密钥。对象以可信 tenant/import/file UUID 寻址，展示名和相对文件名不参与寻址；AAD 绑定来源、原主体、Agent 和 manifest，元数据表不保存正文。卷由服务账户独占，Linux 使用0700目录/0600文件，Windows 使用服务账户独占ACL。禁止应用目录、静态目录、用户主目录自身及其祖先、路径别名及 NFS/CIFS 等网络卷；不能与登记资料根重叠。多实例部署只能在验证文件锁与持久性语义的共同本地持久卷环境使用，本阶段不提供远程对象存储适配。

文件类型仍为 `.md/.txt/.json/.csv`，继承 `workspace-context` 的 `max-files`/`max-file-bytes`/`max-total-bytes` 默认值（4 文件 / `16KB` 单文件 / `32KB` 总量），经 V37 与 `WorkspaceImportLimits` 全层统一放宽后硬上限为 **16 文件 / `256KB` 单文件 / `512KB` 总量**；配额上限放宽至单主体 `128` 批 / `16MB`、单租户 `1024` 批 / `256MB`、`ready-ttl` 最长 `90d`（默认 `30d`）。支持单文件、多文件直选导入以及项目会话首次中途补绑项目外参考资料。只允许有效非空UTF-8文本，实际长度和SHA-256由服务端复核，不截断超额内容。DRAFT一小时内有效；主体跨Agent累计计费，撤销/过期仍占配额，直到真实密文删除确认。仓储租约为1秒至5分钟，读取引用可共享，上传/GC独占，每批次最多64个共享读取租约。

V23在保留V22三态记录的基础上增加导入批次、文件清单及租约表，扩展绑定来源约束；T10新增V24请求关联和主体精确比较，历史V22/V23不修改。IMPORTED的workspaceId显式代表importId，directory必须为空，不能伪装为旧DEFAULT。T10 以受控 API 承接 HTTP 预算和 owner 隔离；后续代码已接入运行冻结与审批恢复，恢复时核对原来源和密文完整性，不能改用最新正文。不得绕过 API 直接暴露存储 SPI。

## 本机只读导入API（T10）

所有接口位于 `/api/agents/{agentId}/workspace-imports`，需要认证JWT中的 `agent:read` 与 `agent:run`，tenant/principal只取验证后的JwtSession。批次及其派生资源仅原主体可见，普通同租户管理员不自动获得资料。其他tenant/owner/Agent与不存在统一404；派生会话、消息、Run、审批/技能历史和停止入口也受保护，列表在游标及LIMIT前过滤。原DEFAULT/SELECTED/NONE仍沿用原权限。

| 方法与后缀 | 输入及结果 |
|---|---|
| `GET /capabilities` | 无文件信息；返回开关、来源/类型、文件/字节/配额/期限、本地枚举预算、HTTP预算和runtimeAvailable |
| `POST /` | application/json；displayName、随机UUID requestId、confirmed=true及files；每项relativePath/sizeBytes/sha256；返回201 DRAFT、服务端importId/fileId及version |
| `GET /by-request/{requestId}` | 仅原tenant/owner/Agent找回同一次创建结果；无结果404，不产生创建或上传副作用 |
| `POST /{importId}/files/{fileId}?expectedVersion=...` | application/octet-stream原始正文；顺序上传，版本匹配，已确认文件不能覆盖 |
| `POST /{importId}/complete` | application/json的expectedVersion；复核全部真实密文后READY；可核对已落盘但接收确认未知的对象，不接收新正文 |
| `GET /{importId}` | 原主体核对安全状态、版本、清单/进度和期限，不返回正文 |
| `DELETE /{importId}?expectedVersion=...` | 原主体先逻辑撤销；之后按租约回收，关闭上传后仍允许查询/撤销 |

`requestId`由客户端为每次明确确认生成全新的随机UUID，与错误响应的errorId含义不同。服务端仍生成所有importId/fileId；requestId不能指定对象键或覆盖文件。同一确认重复POST返回409，网络结果未知先GET by-request或已知批次，不能自动重试写请求。仅选择文件夹或预览时不得发送 manifest、文件名或正文；控制台已有浏览器目录选择交互，浏览器支持和真实原生窗口验收仍需按实施账本核对。

manifest最多16KiB，complete正文最多1KiB；拒绝未知字段、重复JSON键、尾随JSON及非整数长度，不接受客户端tenant/owner或绝对路径。文件按声明长度加一实际读取并核对哈希/UTF-8/类型和当前预算；超过上限明确失败，不静默截断。使用原始正文，未启用multipart临时文件。每实例最多4项导入操作，正文读取最多4个无队列工作线程，总等待5秒；底层流不响应中断时真实读取槽仍占用，后续请求429，不无限建线程。

DRAFT或撤销批次不可绑定，过期410；参数400、未知/不可见404、状态/版本/关闭409、HTTP正文超限413、内容/预算422、配额/并发429、正文超时或存储503、未知内部错误500。审计不可用为AUDIT_UNAVAILABLE/503；响应中文原因和errorId能检索同号脱敏日志。HTTP中的私有派生资源拒绝复用旧路由通用404 code/message，不额外泄露其存在；后台使用WORKSPACE_RESOURCE_NOT_FOUND记录治理分类。

`ready=true` 表示批次当前处于可用的 READY 状态，不保证运行成功。当前代码在顶层与导入开关启用、私有存储可用，且 Run 和 Conversation 仓储声明支持来源协议时报告 `runtimeAvailable=true`；有效 READY 批次还可报告 `bindable=true`。绑定及运行仍会复核主体归属、状态、期限、清单和当前预算；审批恢复使用原冻结快照，关闭新上传不会移除已有卷/密钥或放宽归属校验，已冻结 Run 的排空仍受原来源检查。GET 和 DELETE 仍需原主体及入口权限。V24 对 owner 精确比较，避免 MySQL 默认大小写比较或尾随空格把不同主体的请求关联合并。自定义 ConversationRepository/RunRepository 必须实现来源协议及 `listVisible` 合同；旧实现不支持时明确拒绝，不能截断后过滤或降级为共享列表。T11–T14 的整体门禁未完成，能力字段不代表生产验收通过。

## 本地项目开发工作区

独立开关 `cm-agent.local-projects.enabled` 的属性初始值为 `false`，部署配置可以覆盖；不受 `workspace-context` 或 `imports` 开关替代。关闭时能力查询返回 `enabled=false`，不装配原生选择、私有状态锁或文件/进程服务。当前功能未发布；首次启用前须核对[运维步骤与验证边界](operations.md#本地项目开发工作区运维)。

启用仅支持 Windows x64，同一台电脑运行 Server、原生文件夹窗口和项目文件；需要交互式桌面。必须显式使用 `local` 或 `test` profile，禁止同时激活 `prod`、`production`、`supabase`；要求 JDBC、禁用转发头、真实 AgentScope 运行时及权限审批、关闭 Studio。默认要求字面回环监听和回环来源；只有显式启用 `allow-non-loopback` 后才允许非回环监听和精确非回环来源，安全条件见下表。运行时可用 `react` 或受控 `harness`，自定义 Runtime 还必须声明支持项目保护合同。门禁不满足会拒绝启动，不降级到 memory 或演示执行器。

下面是独立配置片段，不包含数据库连接、登录或模型 API Key；沿用已有 JDBC 和模型配置。示例中的私有目录、稳定节点、允许源和工具程序均由部署者提供，不能照搬为任意电脑的实际路径。

```yaml
spring:
  profiles:
    active: local
server:
  address: 127.0.0.1
  forward-headers-strategy: none
cm-agent:
  fake-runtime-enabled: false
  persistence:
    mode: jdbc
  agentscope:
    enabled: true
    permission-enabled: true
    execution-mode: react
    studio:
      enabled: false
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
  local-projects:
    enabled: true
    allow-non-loopback: false
    node-id: ${CM_AGENT_LOCAL_PROJECTS_NODE_ID}
    state-directory: ${CM_AGENT_LOCAL_PROJECTS_STATE_DIRECTORY}
    allowed-origins:
      - http://127.0.0.1:8080
    selection-ttl: 2m
    expose-tool-trace-payload: true
    bootstrap-permissions: []
    commands:
      tools:
        javac:
          executable: ${CM_AGENT_JAVAC_EXE}
          prefix-arguments: []
          environment: {}
          allowed-environment: []
          build: true
```

| 配置 | 约束与含义 |
|---|---|
| `node-id` | 必填，稳定的 1～80 位字母、数字、点、下划线或连字符标识，首位为字母或数字；重启不变，更换节点不能接管旧根或旧审批 |
| `state-directory` | 必填、预先创建的本机私有绝对目录；不能与应用工作目录重叠，不能是用户主目录及其祖先，不能为网络卷、链接或路径别名；允许项仅可信所有者、固定 SID 的 SYSTEM/Administrators，需保证运行账号可写 |
| `allow-non-loopback` | 默认 `false`。关闭时必须使用回环监听和回环来源。显式开启后允许非回环 `server.address` 与精确非回环 Origin，但仍保留 Host、Origin、`X-CM-Agent-Local-Project`、Fetch Metadata 和转发头拒绝检查；不能使用 `*`、`0.0.0.0` 或 `::` 作为浏览器来源。该能力会让远端请求操作服务器所在电脑的项目文件，必须配合 HTTPS、防火墙和网络隔离 |
| `allowed-origins` | 必填，最多 8 个精确 HTTP/HTTPS 源，含实际端口；不带路径、查询、片段或通配符。Host 必须匹配；Origin 存在时也必须匹配。默认只允许回环源，`allow-non-loopback=true` 时才允许非回环精确源。不要把 `localhost` 与 `127.0.0.1` 当作同一源 |
| `selection-ttl` | 默认 `2m`，大于 0 且不超过 `5m`；选择票据一次使用，轮询不延长票据期限，取消不产生目录授权 |
| `bootstrap-permissions` | 默认空；仅允许 `project:read`、`project:write`、`project:execute`、`project:manage` 四项明细的无重复子集，不接受通配符或其他权限。仅在功能明确启用且 `local`/`test` 无生产混合 profile 时，追加到已通过真实登录的 bootstrap 主体；不修改旧角色或 Agent grant |
| `commands.tools` | 默认空，最多 32 项，标识以字母开头且仅含字母、数字、下划线或连字符，最长 64 位；空配置仍可使用项目文件功能，不宣称命令/构建可用 |
| `executable` / `prefix-arguments` | 真实普通 `.exe` 文件绝对路径及固定前缀，不扫描 PATH；运行前复核程序摘要。脚本须由部署者显式配置解释器及前缀，不能将脚本路径当作 `.exe` |
| `environment` / `allowed-environment` | 显式基础环境及允许请求覆盖的名称；子进程不继承 Server 全量环境。宿主固定加入 `SystemRoot` 和私有 `TEMP`/`TMP`，不允许请求覆盖这三项；秘密字段和秘密赋值参数被拒绝 |
| `build` | 默认 `false`，标记该工具链可用于构建能力展示，不免除逐调用 HIGH 审批 |

仅当明确接受“远端用户可以操作服务器本机项目目录”的风险时，才可同时启用非回环监听与非回环来源。生产 profile 仍拒绝该能力；不要把它用于无认证、明文 HTTP 或来源不受限的网络。

私有状态目录由一个服务实例独占，并持有 `.instance-lock`；服务只建立固定 `changes`、`temp` 子目录，不自动修改用户项目 ACL。根、操作清单、恢复材料和 Run 读取快照使用现有持久 `model-credentials.encryption-key` 保护；保留原数据库、密钥、节点和状态目录，不能用临时密钥重启。项目目录、应用目录、私有状态区及已有工作区/导入私有区有排除和身份检查，客户端不能上传任意宿主绝对路径注册项目。

### 项目权限、入口与运行边界

V26 新增 `local_project_roots`、`local_projects`、`local_project_conversations`、`local_project_runs`、`local_project_operations` 五表，双方言表和字段均有中文原生注释；迁移只登记 `project:read`、`project:write`、`project:execute`、`project:manage`，不自动赋给旧角色。所有资源同时核对 tenant、精确原 owner、固定 Agent/会话/Run 和节点，租户管理员不能替代原 owner 读取私有项目。已有 `agent:run`、`agent:approve`、工具授权等要求继续生效。

当前本机登录使用既有 bootstrap 管理员。Java 属性默认值与 `test` Profile 下 `bootstrap-permissions` 为空，`application-local.yml` 为方便本地联调已预置上述四项项目权限；如需在其他非生产配置中启用完整开发能力，部署者须在 `bootstrap-permissions` 中显式列出并重新登录取得新会话。留空或关闭功能时，原登录权限集合不增加项目权限。不能通过客户端修改 JWT、手工构造身份或使用通配权限绕过这一配置。

在控制台聊天工作区（默认 V3 `/console/v3/chat.html`，兼容 V2 `/console/v2/chat.html`）中可选择本机项目或通过原生窗口登记文件夹。`POST /api/projects/selections` 启动选择，随后查询 `/api/projects/selections/{requestId}`，使用返回的一次性票据提交 `POST /api/projects`。目录选择和登记需要 `project:manage`，能力响应中的 `canRegister` 用于页面提示。同一主体在同一节点重选相同路径和目录身份时返回原活动项目。目录移动或替换后登记为新项目，原会话保持固定来源。

本机项目固定工具提供分级能力授权：具有 `project:manage` 与 `tool:grant` 的主体可通过 `GET / PUT /api/projects/tools/agents/{agentId}` 查询或配置指定 Agent 的项目工具档位（`NONE` / `READ_ONLY` / `READ_WRITE` / `FULL`，V3 聊天页亦提供一键开启入口），同时兼容既有 `POST /api/projects/tools/agents/{agentId}`（补齐缺失 grant 并保留已有明确拒绝，成功返回 `204`）。聊天页通过 `POST /api/projects/{projectId}/conversations` 提交 `agentId` 和本次会话创建的 `requestId`，核验固定项目归属、`project:read`、`agent:read`、`agent:run` 及有效项目读取工具授权；重试同一 `requestId` 返回原会话，所选 Agent 停用或缺少工具返回 `PROJECT_AGENT_NOT_READY`。V3 原独立项目管理页 `/console/v3/projects(.html)` 已下线并兼容 302 跳转至 `/console/v3/chat.html`；V2 兼容页 `/console/v2/projects.html` 仍沿用原有入口。

项目会话仅加载本轮冻结的专用项目工具。后加授权不扩大已经启动的 Run，恢复时仍使用原工具集合。项目 Run 的系统提示列出可用 `project_*` 工具，通过项目相对路径读取资料。详情、消息、审批与流式接口涉及项目会话时也使用本机来源标记。

项目会话使用 `POST /api/agents/{agentId}/conversations/{conversationId}/messages/stream` 发送首条及后续消息。请求可提交 `projectId`，仅用于核对页面所选项目与服务端固定会话是否一致。绑定冲突返回 `PROJECT_BINDING_CONFLICT`，发生在开始流式响应和创建本轮消息之前。

项目会话发送消息时可提交 `projectAuthorizationMode`：

- `ASK_ON_EFFECT`：只读直接执行，文件变更、命令和未知副作用逐项审批。
- `ASK_ON_RISK`：低风险读取和零项目副作用提案直接执行，高风险文件变更、命令和未知操作审批；未提交模式时使用此兼容值。
- `FULL_ACCESS`：仅为当前项目、Agent 和 Run 内已识别且通过 grant、归属、策略和审计检查的固定项目工具自动授权。

授权方式和冻结工具集合写入原 Run 加密检查点；审批恢复只使用原值，不重新采纳浏览器后提交的模式。非项目会话不能提交该字段，项目会话也不能与独立本机客户端授权同时使用。正常成功、停止、审批拒绝、过期和失败收口都会撤销检查点并写 `PROJECT_RUN_AUTHORIZATION/REVOKED_<MODE>`。`FULL_ACCESS` 的自动副作用另写 `PROJECT_AUTO_AUTHORIZATION`，不伪造人工批准。审计失败发生在真实文件或命令副作用前时，状态不推进且不执行。

本机项目 Run 将发往已配置模型的项目片段按高风险处理。两档询问模式在发送前展示目标模型和脱敏片段，使用既有 `.../approvals/{approvalId}/decision/stream` 提交决定并恢复原 Run。`FULL_ACCESS` 在项目边界、有效授权和脱敏检查内自动放行。项目模型发送审批沿用本机来源标记，历史输入和执行中生成的项目工具结果均进入发送检查。

固定工具定义的 `endpoint` 保存 `local-project:KIND` 逻辑标识，满足既有工具表的非空约束，不是 URL、命令或可自动执行的地址。实际执行仍由精确租户工具 ID、当前项目 Run 和治理授权决定；此修正不新增迁移。

`/api/projects` API 在认证后默认要求真实连接两端均为回环地址；显式开启 `allow-non-loopback` 才放宽连接地址限制。两种模式均要求 Host 精确匹配和 `X-CM-Agent-Local-Project: 1`；Origin 存在时必须精确匹配，Fetch Metadata 存在时须符合允许值；拒绝 `Forwarded`、`X-Forwarded-For`、`X-Forwarded-Host`、`X-Real-IP`，不能依靠转发头通过反向代理或隧道绕过检查。原生选择窗口始终在 Server 所在桌面打开，不会选择远程浏览器所在电脑的目录。核心入口包括能力查询、原生选择请求/轮询、消费票据登记项目、项目/会话列表、文件树/文本/搜索、工具登记、精确审批、操作历史、归档及 UNKNOWN 核对。正文响应不缓存；项目来源协议固定为 4，独立见证防止来源头损坏后回退到 DEFAULT 或旧导入入口。

### V3 项目聊天配置

两类项目分别使用 `/api/projects/{projectId}/chat` 和 `/api/client-projects/{projectId}/chat`。在 V3 的项目区域选择同租户中已启用的模型，配置读取需要 `model:read`，保存还需要 `project:manage`。保存采用版本条件，已归档项目只能读取。V32 新增项目模型配置表，V33 为会话、运行、审批及派生项目数据增加原生项目来源支持。

项目会话集合接收 `requestId` 并在原认证主体和项目范围内去重。使用 `conversations/{conversationId}` 下的消息、运行及审批资源操作。服务端从认证主体和固定项目绑定复核运行来源，继续要求对应的 `project:read`、`agent:read`、`agent:run` 和 `agent:approve` 权限。首次建立租户固定工具目录需要 `project:manage` 与 `tool:grant`，已有目录可复用。设备项目仍限定为 `ASK_ON_EFFECT`。

本轮加密快照固定模型配置版本、凭据密文版本及项目工具集合。审批在有效期限内使用原 Run，模型、凭据或授权失效时按冲突或失败收口，请在检查项目配置后发起新一轮。历史项目会话和在途运行继续按原绑定读取、发送和审批，V2 使用原有接口。

配对设备项目在原执行实例可用时继续同一个待审批 Run。实例失联后，新实例等待设备签名确认恢复代次，在同一事务中终结旧 Run、取消待审批并撤销临时授权。会话及审批历史仍可查询，确认恢复后可在原会话发起新一轮。已派发且结果未知的操作继续隔离，需核对设备端结果。

### 在已有会话中选择本轮 Agent

普通同步或流式发送可以在请求体携带 `"useSelectedAgent": true`。请求路径 `/api/agents/{agentId}/conversations/{conversationId}/messages` 的 `agentId` 指定本轮执行者，流式发送在路径末尾加 `/stream`。服务端按原会话核验可见性，按所选 Agent 核验本轮运行。项目会话仍依据原项目、目录和项目请求头授权。会话存在活动运行或待审批操作时，必须先处理原运行。

V3 的「会话聊天」统一展示项目与独立会话。独立会话通过 `GET /api/conversations` 跨 Agent 分页。创建服务端本机项目会话时，普通创建请求带已登记的 `projectId` 和幂等 `requestId`，项目根从服务端读取。项目文件浏览继续走原项目接口。历史会话保留原编号，已有设备项目继续使用原绑定设备。

使用 `/api/conversations/{conversationId}/messages` 和 `/api/conversations/{conversationId}/active-run` 恢复会话状态。通过同一前缀下的 `/runs/{runId}/cancel` 停止，或通过 `/runs/{runId}/approvals` 读取该轮待审批，再提交该运行下的 `/approvals/{approvalId}/decision/stream`。运行和审批使用原 Run 的 Agent，与准备发送的下一轮选择无关。

Flyway V34 为 MySQL 与 PostgreSQL 保存本轮执行范围。服务端本机项目中的下一轮可以使用原项目目录，也可以选择已配对设备。选择配对设备后，本轮不加载项目工具，设备授权失效时停止原恢复流程。原项目的会话及目录归属不变。项目工具继续使用原有目录范围与审批，Agent 的普通工具和技能使用选定 Agent 的既有授权。

### 当前固定预算

单个可读 UTF-8 文件最多 1 MiB，每次文本读取最多 64 KiB；一个 Run 最多固定 32 个文件、合计 2 MiB 的首次脱敏全文，审批恢复继续使用原快照，不重新加载外部新正文。浏览器文件预览为实时内容；引用附带相对路径、SHA256 和范围，不能把引用当作文件正文已上传。目录单页最多 200 项；浏览器实时搜索最多 100 条，扫描预算 8 MiB/5 秒；模型正文搜索复用 Run 冻结全文并受 32 文件/2 MiB 累计预算约束，已冻结文件不因外部更新或删除而隐式改版。搜索返回 partial 时不能视为全项目扫描。

文件提案最多 20 个互不重叠动作，单文件 1 MiB、批次 2 MiB；支持新建、替换、移动、删除文件及新建/删除空目录。恢复材料保留 7 天，每个项目最多 100 MiB，这不是节点总配额；到期不能自动撤销。撤销也是新提案和新 HIGH 审批，当前内容、身份或权限已变化则拒绝覆盖。

命令提案必须指定 1～1800 秒超时和 1～1 MiB 合并输出上限，同时固定程序摘要、参数、相对工作目录、显式环境和构建配置摘要。当前实例同一时间仅派发一个本机命令，最多缓存 32 份命令状态/输出；输出有界、脱敏并标明截断，不持久保存，重启或淘汰后 `outputAvailable=false` 不能解释为空输出。Job 只管理本次进程树，命令仍继承运行账号权限，可访问根外文件和网络，不提供操作系统级隔离。

专用操作预览在清单超过固定七天后返回 410/PROJECT_OPERATION_EXPIRED，历史状态仍可查询；不存在或不属于当前Run的操作返回404，不按基础设施错误处理。项目会话状态每2秒有界核对，最多150轮，连续3次失败暂停；停止请求仅发送一次，须等服务端确认，不自动重发。

## 本机客户端功能开关

`cm-agent.local-client.enabled` 的属性初始值为关闭，部署配置可以覆盖；当前实现仍处于开发和验证阶段，不应视为生产可用。仅在隔离测试环境显式启用；`cm-agent.local-client.audience` 必须固定为客户端可访问的 HTTP/HTTPS 规范来源，不能由请求 Host 推断。非回环 HTTP 是部署显式选择，不提供响应机密性和真实性；应优先采用 HTTPS 并限制可信网络。该通用设备通道的协议选择不放宽下方设备项目浏览器入口的独立 HTTPS 门禁。设备配对、授权撤销、审计失败及跨平台完整链路的验收状态见[本机客户端页账本](superpowers/progress/2026-11-03-local-client-page-ledger.md)。

本机客户端提示设备不可用时，先检查设备是否撤销以及服务端功能是否开放；已执行操作若无法回报，结果可能未知，不应自动重试。单轮本机确认方式只影响本机客户端固定工具，不改变普通业务工具的原审批要求。

本机客户端空闲时两秒轮询一次；仅挑战请求返回 429 且任务尚未领取时延迟后重新申请挑战。结果回报失败仍可能已产生副作用，不自动重试。网络审批目标在摘要中显示 `<已脱敏>`，不得为空，原始 URL 只在当前 Run 交给模型并用于实际派发，不进入持久化消息、审批摘要、进度或日志。因此，显式选择本机客户端时，本轮当前输入会发送给配置的模型提供方；普通运行仍使用脱敏输入。

`cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload` 均默认 **`true`**（在聊天页工具调用卡片与运行记录中直接展示项目工具真实入参与返回 JSON，不再折叠为固定占位提示）。如需临时隐藏或恢复占位保护，可在任意环境的 V3 控制台「系统配置 → 本机客户端与项目」在线随时热切换关闭或重新开启，或在 `local` Profile 下设置环境变量 `CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD=false`（桌面版亦可在数据目录 `desktop-override.properties` 中设置 `cm-agent.local-projects.expose-tool-trace-payload=false`）。展示仍保留 `SensitiveDataRedactor` 基础密钥/Bearer/URL 脱敏与 12,000 字符截断，HIGH 审批摘要仍仅公开定位字段。

### 已配对设备项目（文件变更与命令纵切）

`cm-agent.client-projects.enabled` 默认关闭，并与 `cm-agent.local-projects.enabled` 独立。启用时必须同时满足：已启用 `cm-agent.local-client.enabled`、显式 `local`/`test` profile、`cm-agent.persistence.mode=jdbc`，且不得包含 `prod`、`production` 或 `supabase`。浏览器来源通过 `allowed-origins` 精确配置；非回环来源必须使用 HTTPS，并显式开启 `allow-non-loopback`。

浏览器项目接口使用 `/api/client-projects`，要求认证 Cookie 和 `X-CM-Agent-Client-Project: 1`。设备任务使用独立的 `/api/local-client/bootstrap/project-tasks/*` 签名端点，并要求 `X-CM-Client-Project-Protocol: 5`；任务正文和结果在数据库中只保存认证加密值。客户端绝对路径只保存在当前 Windows 用户主目录的 `~/.cm-agent/client-project-roots`，操作回执只保存在 `~/.cm-agent/client-project-operations`，Server 仅保存 rootId、目录身份摘要和受限展示名。

固定工具使用独立 ID 命名空间 `cm-agent/client-project/v1`。模型可见的只读与变更工具为 `client_project_list_files`、`client_project_read_file`、`client_project_search_files`、`client_project_propose_changes`、`client_project_apply_changes`、`client_project_propose_undo` 和 `client_project_change_status`；命令工具为 `client_project_list_toolchains`、`client_project_propose_command`、`client_project_run_command`、`client_project_command_status` 和 `client_project_cancel_command`。这些工具只允许匹配协议 5 的设备项目 Run，不复用 `project_*` 或通用 `local_client_*` 执行器。

变更提案只形成脱敏预览和原文版本，不写文件；应用工具为 HIGH 风险，必须取得当前调用精确审批。批准前后端再次核对操作版本、摘要和 `displayExact`，脱敏掩盖实际差异时只能拒绝。执行任务会再次核对文件对象身份与 SHA-256，多文件部分成功保持 UNKNOWN，本机私有回执不会保存正文或绝对路径。

命令只从目标电脑当前 OS 用户的显式配置读取：默认文件为 `~/.cm-agent/client-toolchains.json`，也可用 `-Dcm.agent.client.toolchains.path=<绝对路径>` 指向另一个普通文件。配置版本必须为 `1`，最多 32 个工具链；每项由稳定 `id`、受限 `displayName`、绝对 `executable`、`prefixArguments`、完整 `environment`、允许模型覆盖的 `allowedEnvironment` 和 `build` 标识组成。Server 和模型只看到逻辑 ID、展示名和程序文件名，不接收绝对可执行路径或基础环境值。

```json
{
  "version": 1,
  "toolchains": [
    {
      "id": "java-build-helper",
      "displayName": "受控 Java 构建助手",
      "executable": "C:\\可选目录\\Java\\bin\\java.exe",
      "prefixArguments": ["-jar", "C:\\可选目录\\受控工具\\build-helper.jar"],
      "environment": {
        "PATH": "C:\\可选目录\\Java\\bin;C:\\可选目录\\Maven\\bin",
        "JAVA_HOME": "C:\\可选目录\\Java",
        "SystemRoot": "C:\\Windows"
      },
      "allowedEnvironment": ["JAVA_HOME"],
      "build": true
    }
  ]
}
```

示例中的路径只是占位符，应替换为管理员和用户共同核实的普通可执行文件，不能用未核实的 `.cmd`、Shell、脚本解释器或凭据替代安全配置。项目命令的环境由清单完整替换，不继承客户端启动环境；`cmd.exe`、PowerShell、WSL 和常见 Unix Shell 被拒绝，模型参数中疑似密码、Token、API Key 或凭据赋值在计划阶段拒绝。命令提案冻结构建工具版本定义、可执行文件 SHA-256、argv、项目相对工作目录、环境摘要和根目录主要构建配置摘要；批准后任一变化都拒绝启动。脚本内容、插件行为、临时下载依赖、子进程网络访问和外部服务不在完整冻结范围内。

`cm-agent.client-projects.command-task-ttl` 限制单条计划、启动、状态和停止任务的完成期限，`command-barrier-timeout` 限制 Run 在模型结束后等待命令收敛的期限，两者都有生产上限。命令启动后的 Run 可在后台保持 `RUNNING`，但模型回答结束本身不会产生 `SUCCEEDED`。Run 必须等待已启动命令收敛，且仅在全部已执行命令成功时才能成功；失败、取消或 UNKNOWN 均不能算成功；可证明进程未创建的启动拒绝记为 `FAILED`，进程可能已经创建但无法确认时报 `UNKNOWN`。超时会先登记停止，再把未决命令收口为 UNKNOWN。停止任务不保证操作系统进程或外部副作用立即结束，重复停止只读取设备权威状态。`UNKNOWN` 人工确认只记录逻辑处置，不解除项目根隔离，也不允许重放命令。

客户端命令回执保存在 `~/.cm-agent/client-project-commands`，只写入命令编号、rootId、计划摘要、状态、停止标记、退出码和更新时间，不保存 argv、环境、输出或绝对路径。客户端重启会把孤立的 `RUNNING`/`STOP_REQUESTED` 回执改记为 UNKNOWN；恢复回执不持有输出，Server 保留最后已核验输出和序号，不把重启时的零序号解释为输出回退；客户端执行正常关闭路径时会请求停止并进行有界等待；操作系统强制结束、注销或断电不能视为已完成该清理。根隔离仍以 Server 命令状态和客户端持久回执共同证明，Windows 注销、断电、已脱离进程树的后代及外部服务副作用仍须人工核对。
