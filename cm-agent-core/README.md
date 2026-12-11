# CM Agent Core

## 1. 模块定位

`cm-agent-core` 是 CM Agent 的领域模型与契约层。它定义智能体、模型配置、会话与运行、工具治理、技能、工作区/项目、平台配置、审计和持久化的核心领域对象与接口，是整个项目的依赖重心：`server → starter/persistence/console/agentscope-adapter → core → api`。任何能力的演进都必须先在 Core 形成稳定契约，再由外层模块落地实现。

Core 不是执行层。它本身不执行模型调用、发起网络请求、访问数据库或做 Web 认证；它回答“CM Agent 管理什么、系统部件之间如何对话”，执行与落地由以下模块承担：

| 实现模块 | 对 Core 契约的落地 |
| --- | --- |
| `cm-agent-agentscope-adapter` | 实现 `AgentRuntime`，把领域运行请求交给 AgentScope Java 2.0.2（ReAct / 受控 Harness）执行 |
| `cm-agent-persistence` | 实现 `core.repository` 与 `core.audit` 仓储契约，落地 PostgreSQL 16 / MySQL 8.4 JDBC + Flyway |
| `cm-agent-server` | 实现受治理工具/技能/项目调用编排、认证授权、V3 系统配置热生效与 HTTP/SSE API |
| `cm-agent-spring-boot-starter` | 提供默认内存实现、Fake Runtime 与可覆盖的默认 Bean |

## 2. 依赖原则：零框架

Core 只依赖同工程的 `cm-agent-api`（`PrincipalRef`、`TenantContext` 等最小共享契约），不依赖 Spring、Spring Security、Spring Web、JDBC、Jackson 或任何 AgentScope SDK，全部基于 Java 21 标准库（`record`、枚举、`Optional`、`ConcurrentHashMap`、`Comparator`）实现。

这一约束保证了：

- 领域不变量校验（非空、范围、租户一致性）不依赖任何框架注解，构造失败即刻失败。
- 升级 Spring Boot 或 AgentScope 版本时，Core 层二进制兼容性不受影响。
- 各实现模块可被彻底替换，而领域契约保持稳定。

## 3. 包结构

```text
com.cmagent.core
├── audit        不可变审计事件、游标分页与审计仓储契约
├── domain       不可变领域 record、状态机与核心枚举
├── repository   按租户隔离的持久化 SPI（由 cm-agent-persistence 落地 JDBC）
├── runtime      AgentRuntime、受治理工具/技能网关、模型凭据与运行控制契约
├── security     权限评估、工具授权策略及客户端设备签名校验契约
└── tool         工具注册表、执行器与按调用来源校验的执行请求
```

## 4. 核心 SPI

### 4.1 `AgentRuntime`

Core 最核心的运行时 SPI。实现类只需实现 `run(AgentRunRequest)`；接口通过默认方法提供向后兼容的流式、进度、审批恢复与能力协商扩展：

| 方法 | 语义 |
| --- | --- |
| `run(request)` | 同步执行一次运行，返回 `AgentRunResult` 终态 |
| `run(request, Consumer<String>)` | 非破坏性文本流式扩展：无法增量输出的实现仍完整执行，以最终结果为权威 |
| `runStructured(request)` / `runStructured(request, deltaConsumer)` / `runStructured(request, deltaConsumer, progressConsumer)` | 结构化消息块与运行进度扩展：兼容旧 Runtime（默认自动转换 `MessageContentBlock`），真实运行时分别推送最终正文增量与思考/工具进度事件 |
| `resumeStructured(request, approvalDecision, deltaConsumer, progressConsumer)` | HIGH 风险工具人工确认后的受控检查点恢复执行 |
| `supportsCancellation()` / `supportsWorkspaceContext()` / `supportsLocalProjects()` | 显式能力协商开关，默认返回 `false`；Server 启用对应特性时校验真实实现声明，防止静默降级 |

真实实现见 `cm-agent-agentscope-adapter` 的 `AgentScopeRuntimeAdapter`；本地与测试可使用 `FakeAgentRuntime`。

### 4.2 工具、技能与凭据治理 SPI（`core.tool` + `core.runtime`）

工具与技能治理遵循“运行前筛选 + 调用时复核”两层模型，Core 只定义契约，编排由 Server 实现：

- `ToolRegistry` + `ToolExecutor`：注册并执行工具。`ToolRegistrationSnapshot` 把定义与执行器绑定成一致快照，避免查询和执行之间定义与执行器漂移。
- `ToolExecutionRequest`：按 `ToolInvocationSource`（`AGENT` / `DEBUG` / `MCP` / `LEGACY`）严格校验上下文完整性：`AGENT` 必须绑定 `agentId` 与 `runId`；`DEBUG` / `MCP` 不得绑定 Agent 上下文；主体必须属于当前租户。
- `ToolInvocationGateway` / `SkillAccessGateway`：受治理工具调用与固定 Skill 读取/脚本执行的统一入口，每次调用均重新校验租户、归属、授权、预算与审计。
- `ModelCredentialProvider` / `ModelCredential`：按 `tenantId + modelConfigId` 解析模型凭据。`ModelCredential` 的 `toString()` 恒定脱敏，永不输出 API Key。
- `RunCancellation` / `WorkspaceContextSnapshot`：承载会话显式停止信号与只读工作区冻结快照契约。

### 4.3 安全策略 SPI（`core.security`）

- `PermissionEvaluator`：普通资源访问的权限编码判定。
- `ToolAuthorizationPolicy`：工具调用的授权校验。默认实现 `DefaultToolAuthorizationPolicy` 依次校验：工具同租户 → 工具已启用 → Agent 已获得该工具的 `ToolGrant` 授权；拒绝原因使用受控中文文案。
- `AuthorizationDecision`：`(allowed, reason)` 决策对象。
- 本机客户端签名、挑战与设备路径校验相关安全策略契约亦沉淀在本包，供 Server 与 `cm-agent-local-client` 共享语义。

### 4.4 持久化与审计 SPI（`core.repository` + `core.audit`）

`core.repository` 按业务子域定义租户隔离的持久化仓储接口（完整 JDBC 实现位于 `cm-agent-persistence`），涵盖：

- **Agent、模型与工具**：`AgentDefinitionRepository`、`ModelConfigRepository`、`ToolDefinitionRepository`、`ToolGrantRepository`、`HttpToolConfigRepository`、`McpToolPublicationRepository` 等。
- **会话、运行与审批**：`ConversationRepository`、`ConversationMessageRepository`、`RunRepository`、`ToolCallRepository`、`ToolApprovalRepository`、`RuntimeCheckpointRepository`、`RuntimeExecutionModeRepository` 等。
- **技能、沙箱与产物**：`SkillDefinitionRepository`、`SkillVersionRepository`、`SkillResourceRepository`、`SkillReleaseRepository`、`SkillTrialRepository`、`SandboxEndpointRepository`、`SkillArtifactRepository` 等。
- **工作区、本地/设备项目与平台配置**：`WorkspaceSelectionRepository`、`WorkspaceImportRepository`、`LocalClientDeviceRepository`、`LocalProject*Repository`、`ClientProject*Repository`、`ProjectChatConfigurationRepository`、`PlatformSettingRepository` 等。

所有业务仓储遵循统一模式：

- 方法一律以 `tenantId` 为首参（系统级单行元数据如执行模式与平台设置除外），读写显式带租户隔离条件。
- 列表查询使用有界游标分页（如 `RunPageRequest`、`AuditPageRequest`、`ToolApprovalHistoryPageRequest`），避免无界扫描。
- `RunRepository` 提供 `keysetOrder()` 与 `isStrictlyBeforeCursor()` 静态比较器，排序规则 `startedAt DESC, id DESC` 与数据库 keyset 查询严格对齐（ID 按小写字符串比较对齐 `CHAR(36)` 序）。
- `AuditEventRepository.appendAll` 约定支持事务的实现必须原子写入整批事件；`supportsCursorPagination()` 显式声明游标能力。

`AuditEvent` 是不可变审计记录，保留主体、动作、资源、结果与时间。审计在 Server 中是严格依赖：审计持久化不可用时请求不能被伪装为成功。

### 4.5 内置轻量实现

Core 内置两个轻量实现，仅用于本地开发、单元测试与演示纵切，不是生产持久化或模型方案：

- `InMemoryToolRegistry`：基于 `ConcurrentHashMap`，同 ID 覆盖注册，未注册工具返回失败结果。
- `FakeAgentRuntime`：确定性回显假运行时，单段输出适配流式协议。

## 5. 领域模型核心类型（`core.domain`）

### 5.1 租户一致性是领域不变量

租户隔离不是在查询时后补的 `WHERE` 条件，而是领域不变量：`AgentRunRequest`、`ToolExecutionRequest`、`ToolInvocationRequest` 等跨上下文对象的紧凑构造器内强制校验主体、Agent、模型绑定、工具必须同租户，非法状态在进入任何编排逻辑前即抛出 `IllegalArgumentException`。

### 5.2 Run 与工具调用记录

- `RunRecord`：运行持久化事实，记录运行类型（`kind`）、来源（`sourceKind`）、关联项目（`projectId`）及 Token 用量统计（`promptTokens`、`completionTokens`、`totalTokens`）。紧凑构造器维护状态机不变量（`RUNNING`/`WAITING_APPROVAL`/`CANCELLING` 等活动态与终态的时间戳约束），通过工厂与转换方法闭环流转。
- `RunToolCall` / `RunToolCallBatch`：运行内单次工具调用记录及其批量落库载体。
- `RunStatus`：7 态运行状态机（`RUNNING` / `WAITING_APPROVAL` / `CANCELLING` / `SUCCEEDED` / `FAILED` / `DENIED` / `CANCELLED`），并提供 `isActive()` 区分在途与终态；授权拒绝与显式取消均为独立终态，不混入失败。

### 5.3 Agent、模型、工具与扩展域

- `AgentDefinition`：名称、系统提示词、模型配置引用（`modelProviderId`）、temperature（`0`–`2`）、`maxIterations`（`1`–`30`）、启用状态与工具集合（防御性不可变复制）。
- `ModelConfig`：Provider 类型、显示名、`baseUrl`（无用户信息与片段的 HTTP(S) 绝对地址）、模型名与启用状态。API Key 不属于该领域对象，凭据密文由仓储管理，明文仅在运行时短暂解密。
- `ToolDefinition` / `ToolGrant` / `HttpToolConfig` / `McpToolPublication`：工具元数据、风险级别、扁平参数树与 `secret/...` 引用、Agent 授权及 MCP 发布记录。
- 技能、工作区/导入、本地/设备项目与平台配置领域对象：均遵循不可变 `record` 与构造期不变量校验规范。

### 5.4 会话消息模型

`Conversation`、`ConversationMessage`（带会话内 `sequence` 序号）、`ConversationMessageDraft`、`ConversationRunResult`、`MessageContentBlock`（`text` / `thinking` / `toolUse` / `toolResult`）、`MessageRole`、`MessageContentType`、`AgentMessageSnapshot`、`AgentRuntimeResult`、`AgentTextDelta`、`AgentProgressEvent` 共同构成消息一等公民的会话模型，支撑持久化会话、会话软删除与会话式 SSE。

### 5.5 关键枚举

| 枚举 | 取值 | 说明 |
| --- | --- | --- |
| `RunStatus` | `RUNNING / WAITING_APPROVAL / CANCELLING / SUCCEEDED / FAILED / DENIED / CANCELLED` | 7 态运行状态机（含审批暂停与显式停止） |
| `ToolType` | `LOCAL / MCP / A2A / HTTP` | 工具类型，编辑时锁定 |
| `ToolRiskLevel` | `LOW / MEDIUM / HIGH` | HIGH 工具支持在线逐调用审批，调试需二次名称确认 |
| `MessageContentType` | `TEXT / THINKING / TOOL_USE / TOOL_RESULT` | 消息内容块类型 |
| `ModelProviderType` | `OPENAI_COMPATIBLE / DASHSCOPE_NATIVE` | 模型 Provider 适配目标 |

## 6. 一次被治理的 Agent 运行中 Core 契约的位置

```mermaid
flowchart LR
    Auth["认证主体 PrincipalRef<br/>tenant + 权限"]
    Run["AgentRunRequest<br/>租户一致性已校验"]
    Runtime["AgentRuntime"]
    Tools["Agent 授权工具子集"]
    Gateway["ToolInvocationGateway"]
    Policy["ToolAuthorizationPolicy"]
    Registry["ToolRegistry / ToolExecutor"]
    Creds["ModelCredentialProvider"]
    Repo["RunRepository / ToolCallRepository / AuditEventRepository"]

    Auth --> Run
    Run --> Runtime
    Tools --> Runtime
    Runtime --> Gateway
    Gateway --> Policy
    Gateway --> Registry
    Creds --> Runtime
    Runtime --> Repo
```

Core 定义全部契约节点但不持有实现。真实链路为：Server 从 JWT 得到 `PrincipalRef` → 按 tenant 查询启用的 `AgentDefinition` 与 `ModelConfig` → 固定 Skill/工作区快照并按 `ToolGrant` 预筛选授权工具 → 构造租户一致性已校验的 `AgentRunRequest` → `AgentRuntime` 执行期间每次工具调用经 `ToolInvocationGateway` 重新授权（`ToolAuthorizationPolicy`）并执行（`ToolRegistry`）→ 结果经 `RunRepository` / `ToolCallRepository` 收口，全程写 `AuditEventRepository` 严格审计。

## 7. 测试结构

本模块全部单元测试基于 JUnit 5 + AssertJ，无 Spring、数据库或网络依赖，按包维度覆盖：

- `domain`：全部核心领域 `record`（Agent、模型、HTTP 参数树、Run 状态机、会话消息、Skill、工作区与导入、本地/设备项目、平台配置等）的构造期不变量与状态转换。
- `runtime`：`FakeAgentRuntime`、`ModelCredential` 脱敏、`ToolInvocationRequest` 租户一致性、基础设施异常语义、运行取消与路径安全策略。
- `security`：`DefaultPermissionEvaluator`、`DefaultToolAuthorizationPolicy`、客户端签名与设备安全策略。
- `tool` 与 `audit`：`InMemoryToolRegistry` 快照一致性与 `AuditPageRequest` 游标分页契约。

运行模块测试：

```powershell
mvn -pl cm-agent-core -am test
```

## 8. 扩展注意事项

### 新增领域概念

优先扩展现有包；新领域对象保持不可变 `record`，租户字段与范围校验放在紧凑构造器中，并按 `AGENTS.md` 为每个 record 组件和枚举常量补充中文 JavaDoc。需要持久化时同步新增 `core.repository` 接口、`cm-agent-persistence` 的 JDBC 实现和兼容 PostgreSQL 16 / MySQL 8.4 且含中文原生注释的 Flyway 迁移。

### 新增运行时实现

实现 `AgentRuntime` 时必须明确声明 `supportsCancellation()`、`supportsWorkspaceContext()`、`supportsLocalProjects()` 等能力协商方法，不默许静默降级。信任边界不变：租户信息来自领域请求，凭据仅经 `ModelCredentialProvider` 解析，明文 Key 不得进入结果、日志或审计。

### 新增工具执行方式

不在 Core 内实现网络执行。新的 LOCAL / HTTP / MCP / A2A 执行方式应注册到 Server 的受治理执行层，并继续经 `ToolInvocationGateway` 完成租户一致性、Agent 授权、风险策略与审计。

## 9. 常见问题

### 为什么 Core 不做租户查询过滤封装（如注解式多租户）？

多租户在 Core 是显式契约：仓储方法显式携带 `tenantId` 首参、跨上下文 `record` 构造时校验同租户。显式参数让每个读写点的租户边界在代码评审中一目了然，比隐式框架拦截更符合可审计目标。

### 为什么 `ModelCredential` 的 `toString()` 要恒定脱敏？

凭据对象可能在异常消息、日志或调试输出中被意外序列化；恒定脱敏是最后一道防线，但不能替代“Key 不进入 DTO、日志和审计”的主动边界。

### 为什么 DEBUG / MCP 工具调用不能绑定 agentId 和 runId？

这两类调用不来自 Agent 运行链路。允许绑定会伪造运行上下文，使工具调用记录与审计被错误归因到某次运行。`ToolExecutionRequest` 在构造时直接拒绝这种组合。

### 为什么审计仓储的 `appendAll` 不逐条吞异常？

`AuditEventRepository.appendAll` 约定支持事务的实现必须原子写入整批事件。审计是严格依赖，批次中任何一条失败都不能让调用方误以为审计已完成——这是“审计严格失败语义”在 Core 契约层的直接体现。

## 10. 相关文档

- [回到根 README](../README.md)
- [中文路线图](../docs/roadmap.md)
- [技术路线与实现逻辑](../docs/technical-architecture.md)
- [工具开发指南](../docs/tool-development-guide.md)
- [Adapter 模块说明](../cm-agent-agentscope-adapter/README.md)
