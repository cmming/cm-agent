# V3 系统配置页面（一期）设计说明

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`
- Git 基线：`da0b5e8`
- 关联文档：
  - [待办清单](../checklists/2026-12-01-v3-system-settings-page-checklist.md)
  - [计划](../plans/2026-12-01-v3-system-settings-page.md)
  - [执行提示词](../prompts/2026-12-01-v3-system-settings-page-prompt.md)
  - [实现说明](../implementation/2026-12-01-v3-system-settings-page-implementation-design.md)
  - [进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)

## 1. 背景与目标

CM Agent 已有 20 个配置属性类（涵盖 AgentScope 运行时、审批扫描、模型目录发现、动态 HTTP 工具、MCP、Skill 与沙箱/产物、工作区参考资料与导入、本机客户端与本地/设备项目、安全与持久化）。模型配置、动态 HTTP 工具定义、沙箱租户端点和项目默认模型已具备独立业务管理页，但其余平台级运行策略与部署状态长期散落于 YAML 与环境变量中，不便于日常核查与受控调优。

本期目标是在默认 V3 控制台新增「系统配置」页面（`/console/v3/settings.html`），在严守项目安全红线和 Spring 启动生命周期边界的前提下，提供**白名单热生效运行策略在线管理**与**部署/密钥/执行模式排空状态只读诊断**。

## 2. 已确认决策记录

| 编号 | 决策问题 | 已采用方案 | 影响范围 |
|---|---|---|---|
| `D1` | 一期配置管理范围 | 采用「白名单热生效在线改 + 基础设施/密钥/部署期开关只读诊断」，不包含“需重启生效持久化覆盖” | 避免改写 Spring 启动前置加载链与多实例重启漂移；所有可写项保存后即刻生效 |
| `D2` | 权限隔离模型 | 新增平台级独立权限码 `settings:read` / `settings:write`；生产仅由外部身份系统授予；`local`/`test` 等非严格 profile 下可通过 `cm-agent.security.bootstrap-admin-settings-permissions` 显式可选附带给 bootstrap admin（默认空） | 不向既有租户角色或默认测试权限集隐式扩权，零破坏既有认证测试 |
| `D3` | 控制台版本覆盖 | 仅在默认 V3 控制台新增 `/console/v3/settings.html` 及侧栏入口，V1/V2 保持不变 | 减少多版本前端维护负担，保持 V2 资源断言零回归 |
| `D4` | UI 布局与交互形态 | 8 大配置分组 + 顶部 4 张摘要卡 + 独立 `execution-mode` 只读排空诊断卡片 + 搜索与筛选（全部/热生效/只读/已覆盖）+ 保存前差异核对与必填原因审计确认弹窗 | 复用 V3 中性极简视觉令牌，防误操作并直观呈现生效边界 |

## 3. 范围与非目标

### 本期范围
- **8 大配置分组**（`runtime`、`outbound`、`mcp`、`skills`、`workspace`、`clients`、`baseline`、`security`）：
  - **热生效白名单（支持在线编辑与一键恢复部署默认）**：
    - `runtime`：`cm-agent.agentscope.model-timeout`、`tool-timeout`、`model-max-attempts`、`permission-enabled`、`approval-ttl`；`cm-agent.approval-expiry.enabled`、`batch-size`
    - `outbound`：`cm-agent.http-tools.enabled`、`allow-http`（严格生产锁定 `false`）、`allowed-hosts`、`min-timeout`、`max-timeout`、`max-response-bytes`、`max-redirects`；`cm-agent.model-catalog-discovery.allow-http`（严格生产锁定 `false`）、`allowed-hosts`、`timeout`、`max-response-bytes`、`max-models`
    - `mcp`：`cm-agent.mcp.allowed-origins`、`allowed-hosts`（MCP 已启用时均不可清空）
    - `skills`：`cm-agent.skills.enabled`、`allowed-resource-types`、`max-zip-bytes`、`max-expanded-bytes`、`max-files`、`max-instruction-bytes`、`max-resource-bytes`、`max-path-length`、`max-bound-skills`、`max-run-bytes`、`max-load-attempts`、`max-loaded-bytes`；`cm-agent.skills.sandbox.timeout`、`max-input-bytes`、`max-output-bytes`、`allowed-targets`；`cm-agent.skills.sandbox.artifacts.retention`、`collection-timeout`
    - `workspace`：`cm-agent.workspace-context.max-files`、`max-file-bytes`、`max-total-bytes`、`read-timeout`；`cm-agent.workspace-context.imports.enabled`（需顶层工作区启用且私有存储已就绪）、`max-imports-per-owner`、`max-imports-per-tenant`、`max-bytes-per-owner`、`max-bytes-per-tenant`、`draft-ttl`、`ready-ttl`
    - `clients`：`cm-agent.local-client.pairing-ttl`、`challenge-ttl`、`run-grant-ttl`、`operation-timeout`；`cm-agent.local-projects.selection-ttl`；`cm-agent.client-projects.selection-ttl`、`query-ttl`、`status-retention`、`command-task-ttl`、`command-barrier-timeout`
  - **只读脱敏诊断项**：
    - 部署与启动基线：`spring.profiles.active`、`server.port`/`server.address`/`forward-headers-strategy`、`cm-agent.persistence.mode`/JDBC 脱敏状态、`cm-agent.agentscope.enabled`/`fake-runtime-enabled`、`logging.level.io.agentscope.*`、`cm-agent.default-tenant-code`
    - 密钥与认证状态：`jwt-secret`、`bootstrap-admin-*`、`public-api-docs-enabled`、`model-credentials.encryption-key`、`skills.sandbox.encryption-key`、`skills.sandbox.artifacts.encryption-key`、`workspace-context.imports.encryption-key`、`http-tools.secrets`（仅返回就绪/条目数，永不回显明文）
    - 部署期开关与宿主路径：`approval-expiry.interval`、`agentscope.studio.*`、`mcp.enabled/endpoint`、`skills.sandbox.enabled/image/runtime/max-concurrent/connection`、`artifacts.enabled/storage/root-directory/cleanup-interval`、`workspace-context.enabled/root-directory/catalog/imports.root-directory/cleanup-interval`、`local-client.enabled/audience`、`local-projects.enabled/node-id/state-directory/commands.tools`、`client-projects.enabled`
    - 独立排空诊断卡片：`runtime_execution_modes` 当前模式与三项聚合计数（`nonTerminalRuns`、`nonTerminalTrials`、`checkpoints`），仅面向 `settings:read` 返回聚合数字，不泄露租户业务明细。

### 明确非目标
- 不支持在线修改需重启生效的 `@ConditionalOnProperty` 开关、Servlet 路径、数据源连接、端口或定时任务周期。
- 不支持在线切换 `cm-agent.agentscope.execution-mode`（一期仅提供排空状态只读诊断）。
- 不允许在 Web 页面提交或回显任何密钥原文、密码、完整 JDBC URL、宿主绝对路径或 `.exe` 可执行文件路径。
- 不重复建设模型配置、HTTP 工具、沙箱租户端点或项目模型设置页面（仅在页面顶部提供跳转菜单）。

## 4. 架构与数据流设计

### 4.1 配置生效优先级
`代码安全硬上限 > 严格 Profile 门禁 > 数据库在线热覆盖（白名单内） > 部署外部 YAML/环境变量 > 属性默认值`

### 4.2 热生效机制与构造期固化点改造
- **属性同步模型**：`PlatformSettingsService` 在启动阶段（Flyway 完成迁移之后）先捕获全部白名单配置项的不可变**部署基线快照**，再从 `PlatformSettingRepository` 加载已持久化的覆盖记录并应用到 Spring 单例 `*Properties` Bean（白名单对应字段加 `volatile` 确保跨线程立即可见）。
- **4 处构造期固化点改造（零破坏兼容）**：
  1. `AgentScopeRuntimeAdapter` / `AgentScopeReActExecutor` / `AgentScopeHarnessExecutor`：新增接收 `Supplier<AgentScopeRuntimeOptions>` 的重载；每次 `executeInternal` 开始时读取一次并冻结于本次 Run，在途 Run 不受中途调参影响。
  2. `RepositoryAgentStateStore`：新增接收 `Supplier<Duration> ttlSupplier` 的重载，保存检查点时读取最新 `approval-ttl`。
  3. `SkillPackageParser`：新增接收 `Supplier<Collection<String>>` 的重载，解析 ZIP 时读取最新 `allowed-resource-types`。
  4. `ModelCatalogDiscoveryService`：默认装配路径按次动态构造 `HttpToolUrlPolicy(properties.toUrlPolicyProperties())`；保留测试注入自定义 `HttpToolUrlPolicy` 的构造器。
- **多实例一致性**：JDBC 模式下 `PlatformSettingsService` 在读接口和周期性轻检中比对 `platform_settings_meta.version`，发现其他实例更新后自动将最新覆盖同步至本实例 `*Properties` Bean（已移除覆盖的键还原为部署基线）。

### 4.3 数据库结构（Flyway V36，PostgreSQL 16 + MySQL 8.4）
- `platform_settings_meta`：全局单行元数据表（`id=1` 主键、`version` 乐观锁版本号初始化为 `0`、`updated_by`、`updated_at`），提供串行化写行锁（`FOR UPDATE`）。
- `platform_setting_overrides`：热生效覆盖明细表（`setting_key` 主键、`value_json`、`updated_by`、`updated_at`）。
- `permissions`：登记 `settings:read` 与 `settings:write`（不自动赋给旧角色）。
- 两表及每个字段均提供非空中文原生数据库注释。
- `memory` 模式提供 `InMemoryPlatformSettingRepository`，修改仅在当前进程内存生效，界面明确提示“当前为 memory 持久化，重启后将还原为部署默认配置”。

### 4.4 API 契约与严格审计
- `GET /api/system-settings`（需 `settings:read`，响应头 `Cache-Control: no-store`）：返回 `version`、`persistenceMode`、`strictProfile`、`activeProfiles`、`writable`、`overriddenCount`、`updatedBy`、`updatedAt`、`executionMode`（排空诊断对象）、`categories` 与 `items`（脱敏只读项 + 热生效项及其 `effectiveValue`/`baselineValue`/`overridden`/`lockedByProfile`/`constraints`）。
- `PUT /api/system-settings`（需 `settings:write`）：请求体为 `{ expectedVersion, reason, updates, resetKeys }`。
  - **事务与审计顺序**：①全量校验白名单键、数据类型、硬上下界、交叉约束（如 `minTimeout <= maxTimeout`、`maxFileBytes <= maxTotalBytes`、`maxImportsPerOwner <= maxImportsPerTenant`、MCP 启用时白名单非空、`imports.enabled` 需存储就绪）与严格生产 Profile 禁令；②开启短事务，行锁比对 `expectedVersion` 并写入数据库覆盖；③同一事务内通过 `AuditAppender` 写入严格审计事件（`SETTINGS_UPDATE`，包含更新键列表、恢复默认键列表、版本号与脱敏变更原因，不含敏感值）；④事务提交成功后再同步应用到内存 `*Properties` Bean；若数据库或审计失败则完整回滚，内存运行态不受污染。
  - **错误语义**：
    - 未认证：`401 / UNAUTHORIZED`
    - 无权限：`403 / FORBIDDEN`（写 `ACCESS_DENIED` 审计）
    - 严格生产禁令拒绝：`403 / SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE`
    - 未知键、类型错误或超硬上限：`400 / SYSTEM_SETTINGS_INVALID`
    - 乐观锁版本不匹配：`409 / SYSTEM_SETTINGS_CONFLICT`
    - 审计不可用：`503 / AUDIT_UNAVAILABLE`
    - 数据库不可用：`503 / PERSISTENCE_UNAVAILABLE`

## 5. 前端交互设计（V3）

- 新增 `/console/v3/settings.html`、`console/v3/assets/system-settings.js`、`console/v3/assets/system-settings.css`。
- 所有 V3 HTML 侧栏「平台管理」尾部追加「系统配置」链接，带 `data-require-permission="settings:read" hidden`，由 `app.js` 在会话认证完成后按 `currentUser.permissions` 控制显隐。
- 严格遵循安全渲染红线：禁用 `.innerHTML`、`localStorage`、`sessionStorage`；确认弹窗采用原生 `<dialog>` 保证无障碍焦点隔离与 Escape 关闭；提交时携带防重锁。

> 当前任务执行状态与实际验证证据请统一查阅[进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)。
