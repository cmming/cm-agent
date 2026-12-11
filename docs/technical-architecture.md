# CM Agent 技术路线与实现逻辑

本文面向参与开发、部署和运维 CM Agent 的人员，说明当前代码已实现的技术路线、模块职责、关键运行链路和生产边界。当前事实最后核验于 2026-12-11；具体配置值和操作步骤仍以[配置说明](configuration.md)、[运维说明](operations.md)和当前代码为准。

## 1. 项目定位与技术路线

CM Agent 是基于 AgentScope Java 的企业级智能体底座。当前路线不是将模型调用直接暴露为一个简单的 HTTP 代理，而是在模型运行时外侧建立稳定的领域模型、租户隔离、RBAC、工具治理、审计和可替换持久化边界。

技术路线按以下顺序推进：

1. **领域优先**：`cm-agent-core` 定义 Agent、模型配置、工具、运行记录和仓储接口，不依赖 Web、Spring Security 或 JDBC。
2. **框架可插拔**：Starter 提供默认领域能力；Server 负责 Spring MVC、安全、配置和运行编排；AgentScope 通过独立 Adapter 接入，避免核心层绑定某个模型框架。
3. **安全与数据先行**：所有受保护请求先解析认证主体，再以主体 tenant 约束读取、写入和授权；运行、工具调用与审计均可落入 JDBC 数据库。
4. **运行时受治理**：真实模型只能得到经授权的工具描述；工具实际调用时再次鉴权，而不是信任模型输出或配置中的 endpoint。
5. **生产化演进**：阶段 1 的内存实现和 Fake Runtime 用于本地/测试；阶段 2 已形成 JDBC、Flyway、严格审计和 profile 安全边界；阶段 3 已接入 AgentScope Java 真实运行，后续增量补齐持久化会话、显式停止、Skill 治理、受控工作区和按配置启用的本机能力。可观测性、正式交付流水线等仍属于后续路线。

当前能力及其交付边界见[控制台、API 与当前边界](#8-控制台api-与当前边界)。进程中断后的自动接管、跨实例执行恢复和外部副作用回滚仍不在通用合同中。

## 2. 技术栈与模块边界

项目使用 Java 21、Maven 多模块构建和 Spring Boot 3.5.0。Web 层采用 Spring MVC、Spring Security、Validation、Actuator 与 springdoc OpenAPI；JWT 使用 JJWT；持久化采用 Spring JDBC、Flyway，支持 PostgreSQL 16 与 MySQL 8.4；真实智能体运行时采用 AgentScope Java 2.0.2，并支持 OpenAI Compatible 与 DashScope Provider。

| 模块 | 职责 | 不应承担的职责 |
| --- | --- | --- |
| `cm-agent-api` | 跨模块共享 API 类型，如认证主体、租户上下文、分页与错误码 | 领域编排、数据库访问 |
| `cm-agent-core` | 领域 `record`、运行时/仓储接口、权限与工具授权策略 | Spring MVC、安全会话、JDBC 实现 |
| `cm-agent-persistence` | `Jdbc*Repository`、行映射、Flyway 迁移、数据库集成测试 | Controller 和 Web DTO |
| `cm-agent-spring-boot-starter` | 配置属性和可覆盖的默认 Bean | 生产环境专有编排 |
| `cm-agent-agentscope-adapter` | AgentScope 与核心 `AgentRuntime`、工具网关之间的适配 | 租户身份来源和 HTTP 路由 |
| `cm-agent-local-client` | 设备配对、签名挑战、受治理本机操作和客户端项目任务领取 | Server 权限决策和跨实例自动接管 |
| `cm-agent-server` | HTTP/SSE API、安全、审计、运行编排、V3 系统配置热生效、离线桌面启动桥接与装配 | 在 Controller 中直接写 SQL |
| `cm-agent-console` | 多版本轻量控制台（默认 V3、兼容 V2/V1）的静态资源、界面与前端单测 | 绕过服务端授权 |
| `cm-agent-desktop` | 非 Maven 的 Windows 离线单机桌面应用外壳（Electron 35 + Java 21 + 内嵌 PG 16） | 承担服务端业务编排或替代后端权限校验 |
| `cm-agent-examples` | 嵌入式 Starter、动态 HTTP 工具客户端与 DashScope MCP 接入示例 | 生产运行依赖 |

依赖方向保持由外向内：`server → starter/persistence/console/agentscope-adapter → core → api`。其中 Adapter 对 AgentScope 依赖标记为 optional，Server 在真实运行场景中再显式引入 Provider 扩展；`cm-agent-local-client` 通过签名 HTTP 协议与服务端协作，`cm-agent-desktop` 以子进程及标准输入管道管理本地 Server 与内嵌 PostgreSQL 16 生命周期。

## 3. 核心领域与治理模型

核心领域对象以 Java `record` 表达，构造器负责非空、范围和集合防御性复制等不变量。主要领域分组包括：

- **AgentDefinition**：智能体提示词、模型配置引用、最大迭代数、启用状态等。
- **ModelConfig**：Provider、Base URL、模型名和启用状态等模型元数据。API Key 与领域对象分离，以数据库密文保存且不作为 API 返回值。
- **ToolDefinition / ToolGrant / HttpToolConfig / McpToolPublication**：工具 Schema、风险级别、启用状态、动态 HTTP 参数树、MCP 发布记录以及工具到 Agent 的授权关系。
- **Conversation / ConversationMessage / RunRecord / RunToolCall / ToolApproval**：消息一等公民的持久化会话（含会话软删除）、运行记录（含 Run Token 用量与来源标记）、工具调用与多轮人工审批记录。
- **Skill / WorkspaceContext / LocalProject / ClientProject / PlatformSettings**：Skill 版本与加密产物元数据、只读参考与受控导入批次、本地/配对设备项目绑定与操作状态，以及 V3 平台级白名单热生效配置覆盖。
- **AuditEvent**：不可变审计记录，保留主体、资源、结果与时间，用于追溯管理及运行行为。

仓储接口位于 `core.repository`，所有读写都显式带 tenant 条件。服务端从 JWT 认证主体取得 tenant 和权限，客户端输入不能覆盖当前主体的 tenant。权限判断分为普通资源访问的 `PermissionEvaluator` 与工具调用的 `ToolAuthorizationPolicy`；两者均是可替换的核心策略。

## 4. 一次受治理 Agent 运行的实现链路

运行入口包括兼容的单轮 `RunController` 和持久化会话 `ConversationController`，实际编排位于 `RunExecutionService` 与 `ConversationService`。主要过程如下：

```text
Bearer JWT
  → Security 解析 PrincipalRef（tenant、用户、权限）
  → Controller 校验请求或会话归属并进入运行编排
  → 按 tenant 查询已启用 Agent 与模型配置
  → 固定 Skill/工作区快照并读取 ToolGrant，筛选预授权工具
  → RunPersistenceService 写入 RUNNING Run 与启动审计
  → AgentRuntime 执行（Fake、AgentScope ReAct 或受控 Harness）
  → 每次工具调用再次经过治理网关；HIGH 工具可按配置进入审批恢复
  → 完成 Run、批量保存 ToolCall、写入完成/失败/拒绝审计
  → 对响应中的输入、输出和错误信息脱敏后返回
```

`RunPersistenceService` 将持久化拆为启动和完成两个阶段：启动阶段创建 `RUNNING` 记录并写入“运行已启动”审计；完成阶段更新最终状态、写入工具调用并追加最终审计。在 JDBC 模式下每个阶段各自使用事务，从而保证该阶段内的运行事实与审计一致。显式停止复用 Run 状态和加密检查点，必须等运行时确认工具退出后才收口；停止不是对外部副作用的回滚。审计是严格依赖：审计持久化不可用时请求不能被伪装为成功。

运行时异常会尝试将运行记录收口为 `FAILED`，并对日志、持久化数据和响应中的敏感内容进行脱敏。运行历史和工具调用详情查询同样按 tenant 和 Agent 限定，并通过有界 cursor 分页避免无界扫描。

## 5. 运行策略、会话审批与工具调用

### 会话审批与只读历史

在线会话由 `ConversationController/ConversationService` 进入运行，HIGH ASK 暂停时保存原 Run、审批及加密检查点；决定由 `ToolApprovalService` 接受并恢复原运行。一次 Run 可有多轮独立 approvalId，不能按 runId 覆盖历史决定。

历史读取链路为 `ConversationController.approvalHistory → ToolApprovalService.listHistory → ToolApprovalRepository.listHistory`。领域分页对象为 `ToolApprovalHistoryPageRequest`，memory 与 JDBC 均按 tenant、Agent、会话过滤终态，按 `decidedAt DESC, id DESC` 使用复合游标定位。Controller 校验读取权限及资源归属，只返回脱敏视图；GET 无运行、批准或过期更新副作用。复用已有表，不增加本次迁移；自定义审批 Repository 需要实现新增历史查询方法。

控制台分别保存待审批状态和历史集合，历史按 approvalId 去重、按 runId 关联消息。独立只读渲染器展示折叠记录，消息不在窗口时放入历史区；加载代次与登录会话隔离迟到响应，查询失败保留已有记录及可重试错误。审批明细摘要用纯文本展示，绝不作为 HTML 执行。JDBC 保存已处理事实不依赖当前服务进程，memory 只保证进程生命周期。

### 运行时适配

`AgentRuntime` 是核心运行时接口。Starter 在显式启用 Fake Runtime 时提供 `FakeAgentRuntime`，用于本地开发和测试；生产/类生产环境使用 `AgentScopeRuntimeAdapter`。`cm-agent.agentscope.execution-mode` 选择 `react` 或 `harness`，属性初始值为 `react`，实际模式以合并配置及数据集模式记录为准；模式切换须在切换前排空 Run、TEST 和审批检查点。真实 Adapter 的职责是：

1. 按 `tenantId + modelConfigId` 向 `ModelCredentialProvider` 请求凭据；默认实现从数据库读取 AES/GCM 密文并仅在本次模型调用期间解密。未找到或无法解密时返回受控的“模型凭据不可用”结果，不泄露密钥。
2. 将核心 `AgentRunRequest` 转换为 AgentScope ReAct 或受控 Harness 执行规格，并依据模型/工具 timeout 与最大尝试次数运行。Harness 原生文件、Shell、后台工具、动态 Skill 和长期记忆入口关闭，只暴露 CM Agent 的固定治理能力。
3. 通过 `AgentScopeToolBridge` 将 AgentScope 的工具调用转换为 `ToolInvocationGateway` 请求，再把结果映射回 `ToolCallRecord`。

工具治理有两层：运行前，`RunExecutionService` 只将已授权工具传入模型；运行中，`GovernedToolInvocationService` 会基于当前主体、Agent、工具和授权关系再次检查。工具定义中的 endpoint 是元数据，不会被框架自动发起网络调用；真正的 `ToolExecutor` 必须由应用明确实现和注册。对于写外部系统的工具，下游应支持幂等键，并自行保证重试、超时或取消后的业务一致性。

## 6. 安全、租户与审计边界

服务端使用 JWT 建立 `PrincipalRef`，再将 tenant 贯穿 Controller、Service、Repository 和审计记录。关键约束如下：

- 资源查询、运行记录、工具调用和审计记录均以认证主体 tenant 过滤，禁止跨租户读取。
- Controller 负责请求校验、认证主体解析、权限入口和响应状态；不直接连接数据源或拼接 SQL。
- 拒绝访问和运行状态变化需要审计；审计不可用采用严格失败语义。
- JWT 验证密钥、数据库密码和模型凭据加密主密钥只能由受控外部配置或 Secret Manager 注入。模型 API Key 仅通过受权限保护的接口以加密密文写入数据库，禁止写入 Git、镜像、日志、审计或 API 响应。
- 内置 Profile 已收敛为 `local`（默认激活，自动加载根目录可选 `.env`）、`test` 与 `production`（分组别名 `prod`、`supabase`）。`local`/`test` 可按需启用 bootstrap admin 与 Fake Runtime；`production`/`prod`/`supabase` 强制关闭 bootstrap admin、开发 JWT fallback、公开 API 文档与明文 HTTP，必须使用 JDBC 与真实 AgentScope Runtime。配置生效优先级为：硬编码安全上限 > 严格生产 Profile 门禁 > V3 持久化热覆盖（Flyway V36） > 外部 YAML / 环境变量 > 属性默认值。

生产认证由外部身份系统或受控认证服务签发 Bearer JWT。仅在本地/测试明确启用时才开放 bootstrap 登录入口；生产调用方必须携带外部签发的令牌。

## 7. 数据库、Flyway 与部署

JDBC 模式由 `JdbcPersistenceConfiguration` 创建数据源并在启动时执行 Flyway。公共迁移（当前 8 个脚本）与 PostgreSQL、MySQL 方言迁移（当前各 29 个脚本）分开存放，单方言合计 37 个迁移脚本（截至 `V37`）；`CmAgentFlyway` 只加载公共脚本和当前数据库方言目录。版本分组、升级注意事项和部署前核对步骤统一见[部署指南](deployment.md#flyway-与数据库迁移)。

部署前必须直接核对迁移目录和 `flyway_schema_history`；新增结构仍须提供两种方言的等价迁移、中文原生表和字段注释、JDBC 实现及迁移测试。

已发布迁移不可修改；结构变化必须新增更高版本的迁移，并同步更新数据库原生表/字段注释、JDBC 实现、迁移测试和部署文档。PostgreSQL/MySQL 集成测试以及 Docker/Compose/Testcontainers 验证需要在 Rocky Linux 虚拟机的容器环境中执行，不以本机 Docker Desktop 代替。

部署时应显式选择 profile；生产凭据必须由受控外部配置或 Secret Manager 注入。各 profile 适用范围、迁移和切流前检查见[部署指南](deployment.md#启动与健康检查)及[配置说明](configuration.md#profile-选择)。

## 8. 控制台、API 与当前边界

控制台默认入口已切换至 **V3 聊天工作区**（`/`、`/console/`、`/console/v3/`，11 个静态页面：登录、总览、Agent、模型配置、工具、技能、本机客户端、会话聊天、双栏运行记录、审计与 V3 专属系统配置；原独立 `/console/v3/projects(.html)` 已下线并兼容 302 归位至聊天工作区）。V2（保留含独立 `projects.html` 在内的 11 页）与 V1 单页继续作为兼容入口提供。所有版本复用统一服务端 API、安全、多租户和严格审计边界；V3/V2 使用仅作用于 `/api` 的 `HttpOnly`、`SameSite=Strict` 会话 Cookie 维持刷新认证，JWT 不落浏览器存储或 URL。此外，Windows x64 另提供基于 Electron 35 + Java 21 + 内嵌 PostgreSQL 16 的离线单机桌面版（`cm-agent-desktop`）。

当前能力按交付边界分为三类：

- **已交付核心能力**：ReAct/受控 Harness、多轮持久化会话（含会话软删除与 Run Token 用量统计）与流式 SSE、停止本轮、工具/MCP 治理、HIGH 逐调用审批与只读历史、Skill 发布与沙箱文件产物、V3 白名单热生效系统配置与脱敏诊断、以及严格审计。
- **需要部署门禁或按场景启用**：HTTP 工具出站、MCP 端点、Skill 和脚本沙箱、文件产物、工作区只读参考、本机资料受控导入（含单/多文件直选与项目会话中途补绑，T11–T14 整体验收未完成）、本机客户端、服务端本地项目工作区（Web 服务端默认关闭未公开发布）以及 Windows 离线单机桌面版。配置优先级与开关门禁见 [内置配置层次与单位约定](configuration.md#内置配置层次与单位约定) 与 [运维说明](operations.md)。
- **尚未交付**：消息级编辑/删除、会话归档、通用附件与多模态、长期记忆与自动摘要、写请求幂等自动重放、独立审批中心、跨实例自动接管，以及阶段 4 的可观测性和阶段 5 的交付稳定性能力。

服务还提供 OpenAPI 页面和 Actuator 健康检查。生产 profile 默认不应公开 API 文档，应由外围网关、网络策略或受控运维入口提供访问控制。具体运行配置、部署和回退步骤请参阅[配置说明](configuration.md)、[部署指南](deployment.md)、[运维说明](operations.md)与[路线图](roadmap.md)。
