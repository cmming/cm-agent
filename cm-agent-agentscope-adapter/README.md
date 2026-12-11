# CM Agent AgentScope Adapter

## 1. 模块定位

`cm-agent-agentscope-adapter` 是 CM Agent 领域运行契约与 AgentScope Java 2.0.2 之间的适配层。它把 Core 提供的 `AgentRunRequest` 转换为真实的 ReAct 或受控 Harness 执行流程，再把模型输出、工具调用记录和失败状态转换回 `AgentRunResult`。旧工厂重载始终默认 ReAct。

跨模块的 Harness 设计、治理边界、当前接入/部署状态和验收来源统一见 [Harness 模块说明](../docs/harness-module.md)。本文保留Adapter的API与嵌入式调用细节。

这个模块的核心价值不是简单调用模型，而是在使用 AgentScope 推理与工具循环的同时，保留 CM Agent 的企业治理边界：

- 租户、Agent、主体和 Run 上下文始终来自已经校验的领域请求。
- 模型凭据由外部 `ModelCredentialProvider` 按租户和模型配置解析，适配器不读取数据库或配置文件。
- AgentScope 只能调用本次运行可见的工具，实际执行必须再次经过 `ToolInvocationGateway`。
- 工具授权拒绝、审计或持久化基础设施失败、模型超时、工具超时具有不同终态语义。
- AgentScope 类型不会进入 `cm-agent-core`，Core 保持与具体智能体框架无关。

模块本身不依赖 Spring、Spring Security、JDBC、Controller 或 Repository 实现。Spring 条件装配、模型凭据加解密、运行持久化和 HTTP/SSE 接口都位于 `cm-agent-server`。

## 2. 模块边界

```mermaid
flowchart LR
    Controller["RunController<br/>认证、agent:run 权限、HTTP/SSE"]
    Service["RunExecutionService<br/>租户资源校验、运行持久化、输出脱敏"]
    Runtime["AgentScopeRuntimeAdapter<br/>Core 与 AgentScope 边界"]
    Credential["ModelCredentialProvider<br/>按 tenantId + modelConfigId 解析凭据"]
    Executor["ReAct / Harness 执行器<br/>受控推理与工具循环"]
    Model["AgentScope Model<br/>OpenAI Compatible / DashScope"]
    Bridge["AgentScopeToolBridge<br/>AgentTool 适配"]
    Gateway["ToolInvocationGateway<br/>重新授权、审计、受控执行"]
    Persistence["RunPersistenceService<br/>Run、ToolCall、Audit"]

    Controller --> Service
    Service --> Runtime
    Service --> Persistence
    Runtime --> Credential
    Runtime --> Executor
    Executor --> Model
    Executor --> Bridge
    Bridge --> Gateway
    Executor --> Runtime
    Runtime --> Service
```

职责分界如下：

| 层次 | 负责内容 | 不负责内容 |
| --- | --- | --- |
| Core | `AgentRuntime`、运行请求与结果、凭据和工具网关契约 | AgentScope API、Spring 装配、数据库 |
| Adapter | AgentScope 模型、ReActAgent、事件流、工具桥接、终态映射 | HTTP、认证、Repository、凭据存储、审计实现 |
| Server | Spring Bean 装配、认证授权、凭据解密、工具治理、持久化、SSE | AgentScope 内部事件和 Provider Builder 细节 |

## 3. 依赖关系

模块直接依赖：

- `cm-agent-core`：稳定的领域对象与运行时接口。
- `agentscope-core:2.0.2`：`ReActAgent`、`RuntimeContext`、Toolkit、事件和模型执行配置。
- `agentscope-harness:2.0.2`：受控包装与事件入口，不开放原生宿主工具、长期历史或动态 Skill。
- `agentscope-extensions-model-openai:2.0.2`：OpenAI Compatible 模型实现。
- `agentscope-extensions-model-dashscope:2.0.2`：DashScope 原生模型实现。
- `jackson-databind`：工具输入 Schema 解析和调用参数序列化。
- `slf4j-api`：结构化脱敏诊断日志门面（具体日志实现由宿主应用提供）。
- Reactor：由 AgentScope 提供，用于模型事件流和异步工具结果。

四个 AgentScope 依赖在本模块 POM 中声明为 `optional`。嵌入式使用者需要在最终运行应用中显式提供所需的 AgentScope Core、Provider 扩展及所选 Harness 策略依赖；`cm-agent-server` 已承担这项运行时装配职责。

### 3.1 执行模式、动态策略与隔离

`AgentScopeRuntimeAdapter.create(...)` 的静态工厂支持：
- 传入固定 `AgentScopeRuntimeOptions` 或动态 `Supplier<AgentScopeRuntimeOptions>`（供 V3 系统配置页在线热生效超时、重试与审批开关；单次 Run 启动时读取一次并冻结本轮配置）。
- 显式传入 `AgentScopeExecutionMode.HARNESS` 与隔离配置切换至受控 Harness（全部旧重载默认 `REACT`）；`RuntimeExecutionProfile` 封装执行模式、模型能力与项目片段审查边界。
- 每次调用解析凭据后可结合凭据指纹核验（审批恢复阶段校验凭据版本一致性）。

两种策略共享治理循环、审批检查点、固定 Skill 桥接和停止信号；取消、只读工作区与本地项目能力均通过 `AgentRuntime` 能力方法显式声明。

Harness 每次运行/恢复创建独占的私有空目录和生产隔离对象。文件系统仅合成 `AGENTS.md` 不存在，消息总线仅提供空 `inboxDrain`，异步登记仅提供空 `findStale`；其他能力调用记录持续失败，即使框架捕获也不能交付成功。关闭只删除自有目录，不跟随符号链接。构建后只保留 CM Agent 本次业务工具、固定 Skill 读取/脚本桥接并核对实例身份，移除默认残留 `wait_async_results`。

Server 使用 `cm-agent.agentscope.execution-mode=react|harness`，属性初始值为 `react`（`application-local.yml` 为 `harness`）；未知值启动失败。嵌入式宿主自行提供模式切换排空门禁；Server 的 JDBC 部署使用 V21 持久化全数据集模式，并在每次凭据解析前核对，不做副作用后自动重跑。T2–T6阶段验收已完成，包含受控审批/Skill、只读上下文、真实Provider、浏览器与排空旧包回退；最新范围及历史来源见 [Harness 模块说明](../docs/harness-module.md)。实际生产部署仍须单独满足身份、原密钥/密文恢复、全部实例排空及正式入口条件，不能用阶段测试代替生产准入。

## 4. 核心类型

### 4.1 `AgentScopeRuntimeAdapter`

[`AgentScopeRuntimeAdapter`](src/main/java/com/cmagent/agentscope/AgentScopeRuntimeAdapter.java) 是模块对 Core 暴露的主要入口，实现 `AgentRuntime`。

它负责：

1. 使用 `request.tenantId()` 和 `request.modelConfig().id()` 解析模型凭据。
2. 将领域请求包装为 `AgentScopeRunSpec`。
3. 调用内部 `AgentScopeExecutor`。
4. 使用注入的 `Clock` 补充开始和结束时间。
5. 将内部执行终态映射为 `AgentRunResult`。

凭据缺失或不可解密时，`ModelCredentialUnavailableException` 会被转换为固定的 `FAILED` 结果，错误文本为“模型凭据不可用”。异常原因、密文和 API Key 都不会进入对外结果。

适配器同时覆盖 `AgentRuntime` 的流式方法。非流式与流式调用使用同一执行链，区别仅在于是否向上层传递文本增量。

### 4.2 `AgentScopeRunSpec`

[`AgentScopeRunSpec`](src/main/java/com/cmagent/agentscope/AgentScopeRunSpec.java) 是 `AgentRunRequest` 的轻量只读视图，提供运行标识、租户标识、Agent 标识、主体标识和用户输入等常用字段。

这些字段不会在适配层复制保存，而是统一从已经完成领域校验的请求派生，避免出现两份不一致的租户或主体上下文。

### 4.3 `AgentScopeExecutor`

[`AgentScopeExecutor`](src/main/java/com/cmagent/agentscope/AgentScopeExecutor.java) 是包内执行策略接口，用于隔离 `AgentScopeRuntimeAdapter` 与 ReAct/Harness 实现。

- 三参数 `execute` 是唯一抽象方法，便于测试使用 Lambda 或 Fake Executor。
- 四参数 `execute` 增加文本增量消费者；默认实现回退到非流式路径。
- 该接口是适配器内部测试缝隙，不是对外公开 SPI。

### 4.4 `AgentScopeModelFactory`

[`AgentScopeModelFactory`](src/main/java/com/cmagent/agentscope/AgentScopeModelFactory.java) 根据领域模型配置创建 AgentScope `Model`。每次运行都会创建新的模型实例，不跨租户缓存带凭据的模型。

OpenCode Go 兼容规则：`OPENAI_COMPATIBLE` 的基础地址主机精确为 `opencode.ai`、路径为
`/zen/go/v1`（可带末尾 `/`）时，使用 `OpenCodeGoChatFormatter` 省略端点不支持的
`messages[].name`，避免 HTTP 400。角色、正文、工具定义名称、工具调用名称、参数和结果关联保持不变，
原始会话消息不被修改。此规则不依赖 `runId`；其他网关及 OpenCode Zen 继续使用默认格式。
现有 `x-opencode-session` 仍由服务端 `runId` 提供，同一运行重试保持一致。升级后需重新启动服务加载新类。

当前映射规则：

| `ModelProviderType` | AgentScope 实现 | 生成选项入口 |
| --- | --- | --- |
| `OPENAI_COMPATIBLE` | `OpenAIChatModel` | `generateOptions` |
| `DASHSCOPE_NATIVE` | `DashScopeChatModel` | `defaultOptions` |

两种 Provider 都会映射：

- API Key：来自当前运行解析出的 `ModelCredential`。
- Base URL：来自当前租户的 `ModelConfig`。
- 模型名：优先使用 `AgentDefinition.modelName`，为空时回退到 `ModelConfig.modelName`。
- 温度：来自 `AgentDefinition.temperature`。
- `stream(true)`：用于向 ReAct 事件流提供模型文本增量，不代表 HTTP 接口必然采用流式响应。

### 4.5 `AgentScopeRuntimeOptions`

[`AgentScopeRuntimeOptions`](src/main/java/com/cmagent/agentscope/AgentScopeRuntimeOptions.java) 保存四项运行策略（在 Server 中可由 `Supplier<AgentScopeRuntimeOptions>` 动态提供以支持 V3 白名单热生效，单轮 Run 启动时冻结）：

| 选项 | 默认值（Server） | 作用 |
| --- | --- | --- |
| `modelTimeout` | `60s` | 单次模型执行超时 |
| `toolTimeout` | `30s` | 单次 AgentScope 工具执行超时 |
| `modelMaxAttempts` | `2` | AgentScope 模型最大尝试次数，允许范围为 `1` 到 `5` |
| `permissionEnabled` | `false` | 是否开启 HIGH 风险工具审批门控（持久化会话 `ASK`、非交互 Run/TEST 显式 `DENY`） |

工具执行的 `maxAttempts` 在执行器中固定为 `1`。工具可能产生外部副作用，适配器不会让 AgentScope 隐式重试；如果某类工具允许重试，应在受治理网关或具体执行器中基于幂等策略显式实现。

此外，适配器还通过以下辅助类承载运行期安全治理：
- **`ProjectDisclosureModel` / `ProjectModelDisclosureState`**：按 [ADR 0003](../docs/adr/0003-desktop-project-model-disclosure.md) 包装在线模型调用，在包含项目片段的 Run 发送前按本轮授权模式拦截并触发人工确认或受控放行。
- **`ProviderSessionHeaderHttpTransport`**：为 `opencode.ai` 端点按本次运行 `runId` 附加 `x-opencode-session` 请求头，不泄露到其他网关。
- **`ModelFailureSummary`**：将底层 HTTP/Provider 异常提炼为脱敏的状态码与结构化原因摘要。
- **`AgentScopeHarnessExecutor` / `AgentScopeHarnessIsolation` / `AgentScopeSkillSession`**：分别承担受控 Harness 包装、宿主能力隔离与固定 Skill 只读盒桥接。

`permissionEnabled` 默认 `false`，保留兼容放行策略；设为 `true` 后，持久化会话中的 HIGH 工具使用显式 ASK，无会话 Run/TEST 的 HIGH 工具使用显式 DENY。AgentScope 2.0.2 的 `DONT_ASK` 只影响默认决策，不能覆盖显式 ASK。审批能力只取当前可信运行请求；LOW/MEDIUM 和关闭此开关的工具仍经过 `ToolInvocationGateway` 二次授权。

原生 DENY 不会进入工具桥接器，执行器按框架事件和可信工具定义补充未授权的 `ToolCallRecord`，不虚构耗时或回显参数。即使框架后续生成最终回答，Run 仍返回 `DENIED` 和固定中文原因，并删除检查点；拒绝日志使用 `errorId=runId` 与 `errorCode=FORBIDDEN` 关联。该合同由正式ReAct/Harness策略共用；早期[隔离实验](../experiments/harness-compatibility-2.0.2/README.md)保留为历史证据，生产隔离使用正式对象，不能采用测试替身。

### 4.6 `AgentScopeReActExecutor`

[`AgentScopeReActExecutor`](src/main/java/com/cmagent/agentscope/AgentScopeReActExecutor.java) 是真实执行核心，负责创建 Toolkit、Model、RuntimeContext 和 ReActAgent，订阅事件流，处理超时与中断，并映射最终结果。

每次运行都会创建独立的：

- `Toolkit`
- `ObjectMapper`
- `AgentScopeRunGate`
- 一组 `AgentScopeToolBridge`
- AgentScope `Model`
- `RuntimeContext`
- `ReActAgent`

这种“每次运行独立实例”的策略使并发运行之间不共享可变工具记录、上下文和带凭据模型，也让模型配置变更与凭据轮换能够在下一次运行生效。

`RuntimeContext` 的映射如下：

| AgentScope 字段 | 值 | 原因 |
| --- | --- | --- |
| `userId` | `tenantId:principalId` | 防止不同租户的同名主体发生碰撞 |
| `sessionId` | `runId` | 当前是单轮运行，不复用跨运行会话 |
| `tenantId` extra | 当前租户 ID | 为框架扩展保留可信租户上下文 |
| `agentId` extra | 当前 Agent ID | 关联 Agent |
| `principalId` extra | 当前认证主体 ID | 关联调用主体 |
| `runId` extra | 当前 Run ID | 关联运行、工具和诊断 |

ReActAgent 的关键设置：

- `name`、`sysPrompt`、`maxIters` 来自 `AgentDefinition`。
- 模型执行配置使用 `modelTimeout` 和 `modelMaxAttempts`。
- 工具执行配置使用 `toolTimeout`，并固定单次尝试。
- `enableMetaTool(false)`、`enableTaskList(false)`，避免未经 CM Agent 治理的旁路能力。

AgentScope 返回的是 Reactor 事件流，但 Core 的 `AgentRuntime` 当前仍是同步契约。执行器使用 `blockLast()` 等待事件流结束，因此调用线程会阻塞到运行完成或失败。

AgentScope 2.0.2 的 `ReActAgent.close()` 当前为空实现，执行器仍在 `finally` 中统一调用它，以保持稳定生命周期顺序，并兼容后续版本或测试替代实现可能增加的资源释放行为。

### 4.7 `AgentScopeToolBridge`

[`AgentScopeToolBridge`](src/main/java/com/cmagent/agentscope/AgentScopeToolBridge.java) 把一个 `ToolDefinition` 适配为 AgentScope `AgentTool`。

暴露给 AgentScope 的只有：

- 工具名称
- 工具描述
- 输入 JSON Schema

模型发起调用后，桥接器使用领域请求中的可信上下文构造 `ToolInvocationRequest`：

- `tenantId`
- `agentId`
- `principal`
- `runId`
- AgentScope 生成的 `toolCallId`
- 领域工具 ID
- 模型提交的工具名称
- JSON 输入

桥接器不会根据 `ToolDefinition.endpoint` 自动发起网络请求。请求必须交给 `ToolInvocationGateway`，由 Server 实现重新核对工具定义、租户归属、Agent 授权、注册执行器和审计要求。

工具 Schema 在桥接器构造阶段解析，根节点必须显式为 `type: object`。无效 Schema 会在模型调用开始前失败，避免模型拿到一个实际无法执行的工具。

`callAsync` 使用 `Mono.fromCallable` 包装同步网关。这个包装提供延迟订阅和响应式取消信号，但不会自动切换线程，也不会把同步网关变成非阻塞调用；实际调度由 AgentScope 工具执行链决定。

工具记录只保存排序后的输入字段名摘要，不保存参数值。未知异常统一转换为“工具调用失败”，避免输入值、异常堆栈或内部实现细节进入运行结果。

### 4.8 `AgentScopeRunGate`

[`AgentScopeRunGate`](src/main/java/com/cmagent/agentscope/AgentScopeRunGate.java) 是一次运行内所有工具桥接器共享的并发与中止门控。

它解决四类问题：

1. **串行进入治理网关**：公平 `ReentrantLock` 保证同一运行的工具网关调用按顺序进入，等待线程可响应中断。
2. **首次基础设施失败优先**：审计或持久化等基础设施失败一旦发生，会被原子保存；后续工具调用不会继续越过网关。
3. **抑制迟到结果**：网关调用前后都检查超时和取消状态。即使外部调用忽略中断并迟到返回，也不会再创建成功记录。
4. **Agent 中断去重**：超时事件和异常处理可能同时请求中断，实际 `interrupt` 最多执行一次；中断失败会被保留。

AgentScope 2.0.2 的工具超时不能只依赖通用取消信号判断。执行器会按 `toolCallId` 聚合 `ToolResultTextDeltaEvent`，在 `ToolResultEndEvent` 到达时，同时检查：

- 该调用尚未由桥接器形成成功、失败或拒绝记录。
- 完整文本精确等于 AgentScope 根据当前 `toolTimeout` 生成的超时包装。

这种精确识别可以防止普通工具错误或模型文本伪造超时信号。

### 4.9 `AgentScopeExecutionResult`

[`AgentScopeExecutionResult`](src/main/java/com/cmagent/agentscope/AgentScopeExecutionResult.java) 是适配器内部执行快照，包含状态（含 `WAITING_APPROVAL` 审批暂停与各终态）、输出、工具记录、Token 用量聚合（`promptTokens` / `completionTokens` / `totalTokens`）与安全错误说明。

- 不允许使用 `RUNNING`，因为它只表示上层持久化流程的中间状态。
- 工具记录通过 `List.copyOf` 防御性复制。
- 成功、等待审批、失败、取消和拒绝均通过命名工厂创建。
- 工具授权拒绝优先于最终模型消息，避免模型在拒绝后生成说明文本时把 Run 误判为成功。

## 5. 一次完整运行的执行顺序

```mermaid
sequenceDiagram
    participant S as RunExecutionService
    participant A as AgentScopeRuntimeAdapter
    participant C as ModelCredentialProvider
    participant E as AgentScopeReActExecutor
    participant R as ReActAgent
    participant B as AgentScopeToolBridge
    participant G as ToolInvocationGateway

    S->>A: run(AgentRunRequest, deltaConsumer)
    A->>C: resolve(tenantId, modelConfigId)
    C-->>A: ModelCredential
    A->>E: execute(runSpec, credential, gateway, consumer)
    E->>E: 创建 Toolkit、Model、RuntimeContext、ReActAgent
    E->>R: streamEvents(UserMessage, context)
    loop ReAct 推理与工具循环
        R-->>E: TextBlockDeltaEvent
        E-->>S: 已形成的模型文本增量
        R->>B: callAsync(ToolCallParam)
        B->>G: invoke(ToolInvocationRequest)
        G-->>B: 成功、失败或拒绝结果
        B-->>R: ToolResultBlock
        R-->>E: 工具结果事件
    end
    R-->>E: AgentResultEvent
    E->>R: close()
    E-->>A: AgentScopeExecutionResult
    A-->>S: AgentRunResult
```

上层 `RunExecutionService` 在进入适配器之前已经完成：

1. 从认证主体取得可信 tenant。
2. 查询并校验当前租户的 Agent 和模型配置。
3. 根据授权关系筛选本次运行可见工具。
4. 创建 `RUNNING` 记录，获得最终 `runId`。

适配器返回后，上层继续负责：

1. 对最终输出和工具记录执行脱敏。
2. 将 Run 更新为终态并保存 ToolCall。
3. 写入严格审计事件。
4. 返回普通 HTTP 结果，或发送 SSE `completed` 事件。

## 6. 事件与流式输出

执行器只处理和转发明确需要的 AgentScope 事件，并严格区分最终正文增量通道（`deltaConsumer`）与运行进度通道（`progressConsumer`）：

| 事件 | 用途 | 输出通道 |
| --- | --- | --- |
| `TextBlockDeltaEvent` | 最终回答文本增量 | `deltaConsumer`（非空时输出） |
| `ThinkingBlockStartEvent` / `DeltaEvent` / `EndEvent` | 模型受控思考过程事件 | 仅 `progressConsumer`（`AgentProgressEvent`），不混入最终正文 `deltaConsumer` |
| `ToolResultTextDeltaEvent` / `ToolResultEndEvent` | 聚合工具结果文本、识别框架超时与桥接完成状态 | 仅内部治理与受控进度摘要，不经正文通道发送原始输出 |
| `RequireUserConfirmEvent` | HIGH 风险工具或项目片段外发暂停等待人工确认 | 触发 `WAITING_APPROVAL` 快照与审批事件 |
| `ModelCallEndEvent` | 累加本次 Run 的 Prompt / Completion / Total Token 用量 | 汇总至 `AgentScopeExecutionResult` |
| `AgentResultEvent` | 保存最终 `Msg` | 汇总至 `AgentRunResult` |

工具原始参数与未脱敏工具输出不会通过正文增量通道发送给控制台。

适配器支持文本增量与进度回调，但不实现 HTTP。Server 通过会话或运行 SSE 将事件推送给浏览器；浏览器断开只停止推送，不代表后台运行被取消，显式停止须通过取消 API 触发。

### 6.1 只读工作区参考快照

`AgentRunRequest.workspaceContext`为可选的可信`WorkspaceContextSnapshot`，身份必须匹配tenant、Agent、原Run与原主体，正文是有界UTF8资料。旧7–11参数构造器默认不携带；record组件新增后，使用record pattern的SDK调用方需调整匹配。内置ReAct/Harness明确声明`supportsWorkspaceContext()`，旧Runtime/策略默认false，Server显式启用而能力缺失时拒绝启动。

快照由宿主负责权限、冻结、加密恢复与清理，adapter从不读取其中的宿主路径。资料只作为首次用户消息里的`CM_WORKSPACE_REFERENCE_V1` JSON数据，系统只加可信的数据使用规则；恢复沿用已保存消息，不再次追加。它不能授予工具/Skill/文件权限；原HIGH审批、非交互拒绝与治理门禁不变。资料注入的角色与权限合同不等同模型质量保证。

Server管理员配置及本地/远端证据见[配置说明](../docs/configuration.md)和[T5账本](../docs/superpowers/progress/2026-10-12-harness-t5-ledger.md)。资料不进入Harness原生工作目录或固定Python沙箱，也不作为普通日志正文。Rocky两库/Linux合同及T6真实Provider、浏览器和排空回退验收已完成；实际部署仍需单独满足生产准入，最新边界见[模块说明](../docs/harness-module.md)。

## 7. 受治理 Skill 读取

运行携带 Skill 快照时，`AgentScopeSkillSession` 为本次 Run 创建独立只读 `SkillBox`。目录提示只包含技能名称、固定版本和允许路径；`SKILL.md` 与资源正文不会预先拼入系统提示。

`AgentScopeSkillLoadBridge` 取代原生 `load_skill_through_path`：它只接受本次快照的 AgentScope 内部技能标识和已登记路径，先通过 `SkillAccessGateway` 校验 tenant、Agent、Run、版本、撤销状态与预算，再委托内存只读仓储加载内容。保存、删除、代码执行、自动上传和目录写入均不开放。普通拒绝返回受控工具错误；审计、持久化或读取基础设施失败由 `AgentScopeRunGate` 记录为致命失败并中断本次运行。format 2 快照还固定逻辑依赖到工具 ID 的解析结果；目录提示只显示逻辑名称、已授权工具名称和必需性，绝不包含 endpoint、请求头、密钥或工具原始配置。

Skill 不改变 `ToolInvocationGateway` 的业务工具授权语义，也不为模型自动增加 HTTP、LOCAL、MCP 或 Shell 能力。无绑定 Skill 的既有运行仍使用原有执行路径。

部署环境显式开放沙箱时，独立注册 `run_skill_script`，只接受当前目录的技能 ID、已登记 `.py` 路径和 stdin。
该工具使用 `SkillAccessGateway.execute` 与本轮共享门控；原生 `run_skill_code` 始终关闭。
旧的网关实现默认不开放执行，直接嵌入调用方须自行实现授权、严格审计、沙箱隔离、超时与清理。

ReAct 与 Harness 继续复用同一固定版本、读取预算、防重及撤销入口。Server 的实际 Python、审批恢复、候选 TEST、加密文件及下载归属合同见 [T4 账本](../docs/superpowers/progress/2026-10-11-harness-t4-ledger.md)。文件通过 CM Agent 的 `PENDING/READY` 与受鉴权下载交付，不进入 Harness 原生文件系统；沙箱准备记录不能冒充成功读取或试运行通过。

Server 对实际脚本停止的分类依赖可信 `CANCELLING` 状态、线程真实中断与成功资源清理，正常停止返回 `RunCancellation.StoppedException`；取消审计或状态读取故障、附加清理失败仍是致命失败。嵌入式网关须自行维护同等边界；不能仅因收到停止请求就抹去执行错误。
Server 通过 Docker 执行固定版本资源，准备读取记录不代表脚本执行成功，终态以执行审计与 Run 状态为准。

## 8. 工具结果与运行终态

| 场景 | ToolCall 状态 | Run 状态 | 对外错误 |
| --- | --- | --- | --- |
| 模型完成且无工具拒绝 | 按各次调用实际结果 | `SUCCEEDED` | 空 |
| 工具普通执行失败，但模型形成最终回答 | `FAILED` | 可以是 `SUCCEEDED` | Run 可无错误 |
| 任一工具被授权策略拒绝 | `DENIED` | `DENIED` | 使用受控拒绝原因 |
| 事件流结束但没有最终消息 | 保留已完成记录 | `FAILED` | “Agent 运行失败” |
| 模型或工具超时 | 保留超时前记录 | `FAILED` | “Agent 运行超时” |
| 已知模型 Provider 或 HTTP 传输故障 | 保留已完成记录 | `FAILED` | HTTP 状态和上游结构化错误说明的脱敏摘要；无安全摘要时明确提示未提供说明 |
| 模型凭据不可用 | 无工具调用 | `FAILED` | “模型凭据不可用” |
| 工具审计、持久化等基础设施失败 | 不伪造普通失败记录 | 向上抛出 | 由 Server 严格失败边界处理 |
| 未知编程错误 | 视发生阶段而定 | 不在适配器内伪装成已知错误 | 向上抛出并由 Server 记录诊断 |

失败优先级中有两个重要原则：

- 基础设施失败不能被 AgentScope 响应式链消费后降级成普通工具错误。
- 授权拒绝决定整个 Run 的 `DENIED` 终态，即使模型随后生成了可读说明。

## 9. 凭据与多租户安全

适配器依赖 `ModelCredentialProvider`，但不限定凭据存储方式。Server 默认使用 `DatabaseModelCredentialProvider`：

1. 按 `tenantId + modelConfigId` 查询当前租户模型配置的 API Key 密文。
2. 使用由部署环境提供的 AES-256 主密钥执行 AES/GCM 解密。
3. 创建只供当前模型调用使用的 `ModelCredential`。
4. 缺失、损坏、版本不支持或主密钥不匹配统一转换为 `ModelCredentialUnavailableException`。

安全边界：

- 明文 API Key 不进入 `AgentRunRequest`、`AgentRunResult`、ToolCall、DTO、日志或审计。
- `AgentScopeRuntimeAdapter` 只使用领域请求中的 tenant 和模型配置 ID，不接受客户端覆盖 tenant。
- 每次运行创建独立带凭据模型，不跨租户复用。
- 工具输入记录只保存字段名，原始值仍只在受控调用链中使用。
- Provider 原始响应、内部 URL、异常堆栈和密钥不会作为受控错误文本返回。

生产环境也可以提供自定义 `ModelCredentialProvider` Bean，对接外部 Secret Manager；适配器无需修改。

## 10. Server 装配与配置

`AgentScopeRuntimeConfiguration` 仅在 `cm-agent.agentscope.enabled=true` 时生效，并在没有用户自定义 `AgentRuntime` 时创建 `AgentScopeRuntimeAdapter`。

推荐配置结构：

```yaml
cm-agent:
  fake-runtime-enabled: false
  agentscope:
    enabled: true
    model-timeout: 60s
    tool-timeout: 30s
    model-max-attempts: 2
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
```

约束：

- 真实 AgentScope Runtime 与 fake runtime 不能同时启用。
- 模型和工具超时必须为正数。
- 模型最大尝试次数必须为 1 到 5。
- 默认数据库凭据提供者需要 Base64 编码的 256 位 AES 主密钥。
- `CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY` 是加密主密钥，不是 Provider API Key。
- Provider API Key 通过模型配置管理流程加密写入数据库，不通过 YAML 明文列表配置，也不会由查询接口回显。

直接嵌入时，可以绕过 Server 的 Spring 装配并自行创建适配器：

```java
AgentScopeRuntimeOptions options = new AgentScopeRuntimeOptions(
        Duration.ofSeconds(60),
        Duration.ofSeconds(30),
        2
);

AgentRuntime runtime = AgentScopeRuntimeAdapter.create(
        credentialProvider,
        toolInvocationGateway,
        options,
        Clock.systemUTC()
);
```

嵌入式调用方必须自行保证 `ModelCredentialProvider` 和 `ToolInvocationGateway` 的租户隔离、授权、审计、敏感信息保护及失败语义。

## 11. 测试结构

本模块全部测试基于 JUnit 5、AssertJ 与本地受控 HTTP Stub，无需真实模型 API Key 或公网访问，按主题覆盖：

- **模型工厂与选项策略**：OpenAI Compatible / DashScope 映射、OpenCode Go 兼容格式化与会话头、动态 `Supplier<AgentScopeRuntimeOptions>` 热生效、模型名回退与凭据脱敏。
- **ReAct 与受控 Harness 隔离**：`AgentScopeHarnessIsolation` 宿主能力拦截、工具白名单、并发运行隔离、事件流与 Token 用量统计、超时中断与异常优先级。
- **工具治理与权限审批**：`AgentScopeToolBridge` Schema/上下文/迟到抑制、HIGH 审批暂停（`WAITING_APPROVAL`）与恢复、非交互显式 `DENY`、外部停止信号。
- **Skill、工作区与项目片段出站**：固定 Skill 只读盒与脚本桥接、只读工作区快照注入、`ProjectDisclosureModel` 出站审查拦截。

运行模块及其上游测试：

```powershell
$env:JAVA_HOME = '<JDK-21>'
mvn -pl cm-agent-agentscope-adapter -am test
```

## 12. 当前能力边界

当前适配器提供：

- AgentScope Java 2.0.2 的 **ReAct** 与 **受控 Harness** 双执行策略及宿主能力严格隔离。
- OpenAI Compatible 与 DashScope Native Provider（含 OpenCode Go 兼容协议与会话头）。
- 正文文本增量（`deltaConsumer`）、思考/工具进度（`progressConsumer`）与 Run Token 用量统计。
- 受治理工具桥接、固定 Skill 只读/脚本桥接、只读工作区参考快照注入与项目片段出站审查（`ProjectDisclosureModel`）。
- HIGH 工具与项目片段人工逐调用审批暂停/恢复（依赖宿主持有的加密短期检查点）及显式取消信号（等待实际在途工具退出后再收口）。
- 动态运行时选项热生效（单轮冻结）、并发运行隔离、迟到结果抑制与模型/工具/基础设施故障分层映射。

当前不提供：

- 多轮会话持久化、长期 Memory 或跨 Run 的 AgentScope 状态复用。
- AgentScope 原生文件工具、Shell、Meta Tool、Task List、动态 Skill 或上下文自动压缩。
- 根据工具 `endpoint` 元数据自动发起 MCP、A2A 或 HTTP 网络请求。
- 对外 HTTP/SSE 路由、认证授权、数据库持久化、严格审计存储或跨实例自动接管。

超时或中断只能停止本地执行链继续接受结果，不能证明外部工具副作用已经回滚。具有副作用的工具必须使用 `runId`、`toolCallId` 或业务幂等键完成去重和补偿设计。阶段验收与旧包回退证据见 [Harness 模块说明](../docs/harness-module.md)。

## 13. 扩展注意事项

### 新增模型 Provider

新增 Provider 通常需要同时修改：

1. Core 的 `ModelProviderType`。
2. 本模块 POM 中对应的 AgentScope Provider 扩展依赖。
3. `AgentScopeModelFactory` 的 Builder 映射。
4. Provider 配置、错误分类和合同测试。

升级 AgentScope 版本前，必须重新核对以下行为：

- Provider Builder 的默认选项入口。
- `streamEvents` 的事件类型和顺序。
- 模型与工具 `ExecutionConfig` 的超时和尝试语义。
- 工具超时包装文本与 `ToolResultEndEvent` 状态。
- `interrupt(RuntimeContext)` 和 `close()` 的生命周期行为。

### 新增工具执行方式

不要在 `AgentScopeToolBridge` 中根据 endpoint 直接联网。新的 LOCAL、HTTP、MCP 或 A2A 执行方式应注册到 Server 的受治理工具执行层，并继续由 `ToolInvocationGateway` 完成：

- tenant、tool ID 和名称一致性校验
- Agent 工具授权复核
- 风险策略与审计
- 超时、幂等和敏感数据处理

### 模型接口错误返回

模型 HTTP 失败从上游响应的 `error.message/code/type` 或顶层 `message/code` 提取摘要，脱敏后限制为 512 个 Unicode 字符；完整响应、其他字段、异常消息、内部地址、宿主路径与堆栈不返回。非 JSON、HTML、无响应或超过 32768 字符的响应使用安全兜底。只具有状态码的 Provider 仍返回实际 HTTP 状态，不猜测响应内容。

例如模型网关返回 HTTP 429 和 `{"error":{"message":"额度不足","code":"insufficient_quota"}}`，`run.errorMessage` 会保存为“模型接口请求失败（HTTP 429）：额度不足（上游错误码：insufficient_quota）”。同步结果、SSE completed 和历史 Run 详情返回同一说明；失败结果增加派生的 `errorCode=RUNTIME_EXECUTION_FAILED` 与 `errorId=runId`，不新增数据库列。停止、拒绝和成功不会伪造失败编号。历史已保存的泛化说明无法恢复上游原文。

AgentScope 2.0.2 的 `JdkHttpTransport` 会在 WARN 记录完整错误响应与 URL。Server 默认将该 logger 设为 ERROR，保留其安全告警；DashScope 原生 Provider 的 WARN/ERROR 也会包含 SSE 原文或异常堆栈，默认将 `io.agentscope.extensions.model.dashscope` 设为 OFF。模型失败由适配器在转换边界记录一次脱敏关联日志。嵌入式宿主需自行配置相同 logger 级别，不要开启会打印原始请求/响应的第三方调试日志。

### 修改失败映射

修改异常、超时、取消或关闭逻辑时，应同时覆盖：

- Run 与 ToolCall 状态是否一致。
- 基础设施失败是否仍保持严格传播。
- 拒绝是否优先于普通成功或 Provider 失败。
- 对外错误摘要是否仍然脱敏、限长，并且与日志使用相同错误编号。
- 中断和关闭失败是否保留正确的主异常与 suppressed exception。
- 迟到工具结果是否仍被拒绝记录。

## 14. 常见问题

### 为什么 AgentScope 模型已经配置流式，运行方法仍然阻塞？

模型的 `stream(true)` 决定是否产生文本增量；`AgentScopeReActExecutor` 仍使用 `blockLast()` 等待完整事件流，以满足 Core 当前的同步 `AgentRuntime` 契约。Server 可以把增量转成 SSE，但最终终态仍在运行结束后持久化。

### 为什么工具调用需要串行？

同一次 Run 的所有桥接器共享公平门控。串行进入治理网关可以确保第一次严格基础设施失败或超时发生后，等待中的工具不会继续执行，也使失败传播和工具记录更可预测。不同 Run 使用独立门控，仍可并发执行。

### 为什么工具失败后 Run 仍可能成功？

普通工具失败会作为错误结果返回给 ReActAgent，模型可能基于该错误形成有效最终回答。只有授权拒绝、超时、Provider 故障、缺少最终消息或严格基础设施失败会按各自规则改变 Run 终态。

### 为什么不能把响应式取消直接当成工具超时？

AgentScope 2.0.2 的取消信号可能来自超时、订阅释放或其他执行控制。适配器只有在桥接器未完成且框架结果文本与当前超时包装精确一致时才认定工具超时，避免误报。

### 为什么适配器不直接读取数据库中的模型 API Key？

数据库与加密属于 Server 基础设施职责。适配器只依赖 `ModelCredentialProvider`，既能保持无 JDBC/Spring 依赖，也允许生产部署替换为外部 Secret Manager，而不改变 AgentScope 执行逻辑。

### Harness 恢复是否读取原工作区或重新拼接历史？

恢复使用新私有空目录，但检查点从宿主持有的同一 `AgentStateStore` 读取；`userId` 固定为可信 `tenantId:principalId`、`sessionId` 固定为 `runId`。恢复不再拼接会话历史或新增用户消息。AgentScope 2.0.2 默认状态加载会捕获读取异常并回退空状态，适配器因此在审批恢复前直接校验原槽，保留状态读取故障并阻止新执行。成功、拒绝、停止及失败删除状态，ASK 只有资源关闭也成功才保留状态。宿主仍须负责审批事实创建/通知失败时的事务补偿；Server 的 T3 编排已补齐该边界。
