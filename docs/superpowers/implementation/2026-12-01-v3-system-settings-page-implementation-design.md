# V3 系统配置页面（一期）实现说明

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`
- 关联文档：
  - [待办清单](../checklists/2026-12-01-v3-system-settings-page-checklist.md)
  - [设计](../specs/2026-12-01-v3-system-settings-page-design.md)
  - [计划](../plans/2026-12-01-v3-system-settings-page.md)
  - [执行提示词](../prompts/2026-12-01-v3-system-settings-page-prompt.md)
  - [进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)

## 1. 实际落地改动记录

### 1.1 API 与 Core 领域契约 (`cm-agent-api`, `cm-agent-core`)
- `cm-agent-api/src/main/java/com/cmagent/api/ApiErrorCode.java`：新增 `SYSTEM_SETTINGS_INVALID`、`SYSTEM_SETTINGS_CONFLICT`、`SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE`。
- `cm-agent-core/src/main/java/com/cmagent/core/domain/`：新增 `PlatformSettingOverride`、`PlatformSettingsState`、`ExecutionModeDrainSnapshot` 不可变领域记录及不变量校验。
- `cm-agent-core/src/main/java/com/cmagent/core/repository/`：新增 `PlatformSettingRepository`、`PlatformSettingsVersionConflictException`；在 `RuntimeExecutionModeRepository` 新增 `drainSnapshot()` 默认方法提供排空聚合计数能力。
- `cm-agent-core/src/test/java/com/cmagent/core/domain/PlatformSettingsDomainTest.java`：覆盖领域不变量与排空判断。

### 1.2 双库持久化与 Flyway V36 (`cm-agent-persistence`)
- `cm-agent-persistence/src/main/resources/db/migration/postgresql/V36__add_platform_settings.sql` 与 `mysql/V36__add_platform_settings.sql`：新增单行全局版本元信息表 `platform_settings_meta`（初始化 `id=1, version=0`）、白名单热覆盖表 `platform_setting_overrides`，逐表逐列补齐中文原生数据库注释，并在 `permissions` 字典表插入 `settings:read` 与 `settings:write`（幂等兼容 PG `ON CONFLICT DO NOTHING` / MySQL `INSERT IGNORE`）。
- `cm-agent-persistence/src/main/java/com/cmagent/persistence/JdbcPlatformSettingRepository.java`：使用行锁 `SELECT ... FROM platform_settings_meta WHERE id = 1 FOR UPDATE` 实现条件乐观锁与跨数据库兼容的覆盖写入/重置删除。
- `cm-agent-persistence/src/main/java/com/cmagent/persistence/JdbcRuntimeExecutionModeRepository.java`：实现 `drainSnapshot()` 聚合查询当前 `runtime_execution_modes` 模式及非终态 Run / TEST / 检查点数量。
- `cm-agent-persistence/src/test/java/com/cmagent/persistence/MigrationTest.java` 与 `JdbcPlatformSettingRepositoryTest.java`：同步阶段迁移版本至 `36`、校验新表索引/中文注释/权限字典，以及双库覆盖、恢复默认与乐观锁冲突行为。

### 1.3 运行时热生效适配 (`cm-agent-agentscope-adapter`, `cm-agent-server`)
- `cm-agent-agentscope-adapter`：`AgentScopeReActExecutor`、`AgentScopeHarnessExecutor`、`AgentScopeRuntimeAdapter` 均新增 `Supplier<AgentScopeRuntimeOptions>` 重载，在每次 Run 启动时冻结 `activeOptions` 快照，既保证在途 Run 稳定又令后续新 Run 立即应用热更新；保留所有既有构造器签名兼容嵌入式调用方。
- `cm-agent-server`：
  - `RepositoryAgentStateStore` 新增 `Supplier<Duration>` 重载，`AgentScopeRuntimeConfiguration` 接入动态 `AgentScopeRuntimeOptions` 与 `approvalTtl` 供应器；
  - `SkillPackageParser` 新增 `Supplier<Collection<String>>` 重载并由 `SkillConfiguration` 注入动态 `SkillProperties#getAllowedResourceTypes`；
  - `ModelCatalogDiscoveryService` 改为按次构建 `HttpToolUrlPolicy` 并使用单请求动态超时；
  - `LocalProjectDirectoryTickets`、`LocalProjectSelections` 与 `LocalProjectConfiguration` 接入动态 `Supplier<Duration>` 使 `selection-ttl` 对新发起目录选择热生效；
  - 全部白名单热生效 `*Properties` 字段补齐 `volatile` 并发可见性；`SkillProperties` 增加 `getConfiguredAllowedResourceTypes()` 区分显式配置扩展名与沙箱自动补入的 `.py`；
  - 顺带修复 `WorkspaceImportConfiguration#workspaceImportStorage` 的条件注解（从 `@ConditionalOnProperty` 改为 `@ConditionalOnExpression("!'${cm-agent.workspace-context.imports.root-directory:}'.trim().isEmpty()")`），避免 `application.yml` 空值占位符 `${CM_AGENT_WORKSPACE_IMPORT_ROOT:}` 在 `test` profile 误触发私有卷校验。

### 1.4 配置服务、权限控制、REST 接口与严格审计 (`cm-agent-server`)
- `InMemoryPlatformSettingRepository`、`InMemoryPlatformStore`、`InMemorySkillStore`、`InMemoryRuntimeCheckpointRepository`、`InMemoryRuntimeExecutionModeRepository`、`ServerRepositoryConfiguration`、`JdbcPersistenceConfiguration`：补全 memory/JDBC 双模式仓储装配与内存态排空计数聚合。
- `PlatformSettingsModels`、`PlatformSettingsException`、`PlatformSettingsService`：
  - 统一注册 6 大分组白名单热生效项（覆盖运行时/审批、出站网络/发现、MCP 白名单、技能与沙箱预算、工作区/导入预算与配额、本机客户端/项目 TTL）及全部 8 大分组脱敏只读诊断；
  - 实现单项硬限制校验、跨字段联合约束（如 `min-timeout <= max-timeout`、`max-file-bytes <= max-total-bytes`、`owner <= tenant` 配额、MCP 启用时白名单非空）、严格生产 Profile 门禁（锁定 `allow-http` 关闭并忽略历史残留覆盖）、启动基线捕获与恢复部署默认值、多实例版本刷新同步；
  - 写路径与 `AuditAppender#appendControlled` 协同：JDBC 模式共处同一短事务（审计失败触发事务回滚且不修改内存），memory 模式先严格写审计再更新内存与属性对象。
- `BootstrapAdminProperties` 与 `AuthController`：新增默认空的 `cm-agent.security.bootstrap-admin-settings-permissions`（仅接受 `settings:read` / `settings:write`，无重复，且 `prod`/`production`/`supabase` 启动期强制拒绝）。
- `SystemSettingsController`、`ApiExceptionHandler`、`ConsoleController`：提供 `GET/PUT /api/system-settings`（显式 `Cache-Control: no-store`、RBAC 授权、拒绝审计、结构化 WARN 诊断日志同号关联 `errorId`）及 `/console/v3/settings` 短路径跳转。

### 1.5 V3 控制台前端与导航 (`cm-agent-console`)
- 新增 `console/v3/settings.html`、`console/v3/assets/system-settings.css`（遵循 V3 中性色板无 V2 蓝底残留）、`console/v3/assets/system-settings.js`（零 `.innerHTML`、零 `localStorage`/`sessionStorage`）。
- 页面实现 4 张摘要指标卡、8 个配置分组导航、搜索与生效模式筛选（全部/即时热生效/只读诊断/仅看已覆盖）、独立只读 `execution-mode` 排空诊断卡、行内范围校验、单项恢复部署默认、原生 `<dialog>` 差异复核与必填中文审计原因弹窗、409 乐观锁冲突一键重载及 `settings:read` 只读降级。
- 更新 `assets/app.js`（仅 V3 注册 `systemSettingsPage` 路由与组件生命周期 `mount`/`dispose`，在 `initializeMultiPage` 同步 `[data-require-permission]` 侧栏显隐）及全部 10 个既有 V3 HTML 入口（统一预载 `system-settings.css?v=3.1.0`、`system-settings.js?v=3.1.0`、`app.js?v=2.0.61`，非登录页侧栏新增默认 `hidden` 且绑定 `data-require-permission="settings:read"` 的「系统配置」入口）。V1 与 V2 页面及版本未做改动。

## 2. 与原设计的差异与补充

1. **`LocalProjectSelections` / `LocalProjectDirectoryTickets` 同步动态化**：原设计主要列举 AgentScope、Skill、ModelCatalog 构造期固化点；实施时顺手补齐了 `cm-agent.local-projects.selection-ttl` 的 `Supplier<Duration>` 重载，确保所有 6 大白名单域均实现真实端到端热生效。
2. **修复既有 `WorkspaceImportConfiguration` 空占位符条件误匹配**：核查集成测试时发现 `application.yml` 中的 `root-directory: ${CM_AGENT_WORKSPACE_IMPORT_ROOT:}` 解析为空字符串会被 `@ConditionalOnProperty` 误判为已配置，现以 `@ConditionalOnExpression` 精确判空，保留原有私有卷校验与测试契约。
3. **不触碰用户本地未提交 YAML**：本机工作区既有 `application.yml`、`application-local.yml`、`application-mysql.yml` 未作任何修改；远程容器验证同步的是干净 `HEAD` 基线与本次任务增量文件，确保不引入本地临时配置或敏感值。

> 实时任务状态、测试验证命令/结果与提交状态统一记录于[进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)。
