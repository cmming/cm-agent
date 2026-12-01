# V3 系统配置页面（一期）实施计划

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`
- Git 基线：`da0b5e8`
- 关联文档：
  - [待办清单](../checklists/2026-12-01-v3-system-settings-page-checklist.md)
  - [设计](../specs/2026-12-01-v3-system-settings-page-design.md)
  - [执行提示词](../prompts/2026-12-01-v3-system-settings-page-prompt.md)
  - [实现说明](../implementation/2026-12-01-v3-system-settings-page-implementation-design.md)
  - [进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)

## 实施顺序与验证规划

### 阶段 1：`T0` 核心契约与 V36 双库持久化
1. 在 `cm-agent-api/src/main/java/com/cmagent/api/ApiErrorCode.java` 新增 `SYSTEM_SETTINGS_INVALID`、`SYSTEM_SETTINGS_CONFLICT`、`SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE`。
2. 在 `cm-agent-core` 新增：
   - `com.cmagent.core.domain.PlatformSettingOverride`
   - `com.cmagent.core.domain.PlatformSettingsState`
   - `com.cmagent.core.domain.ExecutionModeDrainSnapshot`
   - `com.cmagent.core.repository.PlatformSettingRepository`
   - `com.cmagent.core.repository.PlatformSettingsVersionConflictException`
   - 扩展 `RuntimeExecutionModeRepository` 提供 `default ExecutionModeDrainSnapshot drainSnapshot()`。
3. 在 `cm-agent-persistence` 新增：
   - `db/migration/postgresql/V36__add_platform_settings.sql`
   - `db/migration/mysql/V36__add_platform_settings.sql`
   - `JdbcPlatformSettingRepository.java`
   - 更新 `JdbcRuntimeExecutionModeRepository.java` 实现 `drainSnapshot()`。
4. 在 `cm-agent-persistence/src/test` 更新 `MigrationTest.java` 并新增 `JdbcPlatformSettingRepositoryTest.java`。
5. 验证方法：使用 JDK 21 运行 `mvn -pl cm-agent-api,cm-agent-core -am test`；双库 Testcontainers 迁移与仓储测试安排在 Rocky VM 容器中执行。

### 阶段 2：`T1` 运行时热生效适配
1. 修改 `cm-agent-agentscope-adapter`：`AgentScopeReActExecutor`、`AgentScopeHarnessExecutor`、`AgentScopeRuntimeAdapter` 新增接收 `Supplier<AgentScopeRuntimeOptions>` 重载，单次运行开始冻结快照，原方法全部保留。
2. 修改 `cm-agent-server`：
   - `RepositoryAgentStateStore` 新增 `Supplier<Duration>` 重载；
   - `AgentScopeRuntimeConfiguration` 改传动态 `Supplier`；
   - `SkillPackageParser` 新增 `Supplier<Collection<String>>` 重载，`SkillConfiguration` 改传 `properties::getAllowedResourceTypes`；
   - `ModelCatalogDiscoveryService` 默认构造路径按次读取 `properties.toUrlPolicyProperties()`；
   - 对应白名单 `*Properties` 字段补 `volatile` 保障跨线程可见性。
3. 验证方法：运行 `mvn -pl cm-agent-agentscope-adapter -am test` 及新增热生效单测。

### 阶段 3：`T2` 系统配置编排服务与存储装配
1. 新增 `InMemoryPlatformSettingRepository` 与更新 `InMemoryRuntimeExecutionModeRepository`（实现 `drainSnapshot()`）。
2. 在 `ServerRepositoryConfiguration` 与 `JdbcPersistenceConfiguration` 分别装配 memory / JDBC `PlatformSettingRepository`。
3. 新增 `PlatformSettingsException`、`PlatformSettingsCatalog`（白名单定义、硬上限校验、交叉校验、严格生产门禁判定与脱敏诊断组装）与 `PlatformSettingsService`（启动基线快照捕获、加载应用、多实例版本刷新、事务落库 + 严格审计 + 内存热应用）。
4. 验证方法：新增并执行 `PlatformSettingsServiceTest`。

### 阶段 4：`T3` REST API、独立权限与控制台短路由
1. 更新 `BootstrapAdminProperties` 新增 `bootstrapAdminSettingsPermissions`（默认空，仅 `settings:read`/`settings:write` 白名单校验，生产 profile 禁配）并在 `AuthController` 仅于非严格 profile 且开启 bootstrap admin 时按配置附带。
2. 新增 `SystemSettingsController`（`GET /api/system-settings`、`PUT /api/system-settings`）及请求/响应 record DTO。
3. 更新 `ApiExceptionHandler` 映射 `PlatformSettingsException` 并统一关联日志 `errorId`。
4. 更新 `ConsoleController` 的 V3 短路径正则追加 `|settings`。
5. 验证方法：新增并执行 `SystemSettingsControllerTest`（覆盖认证、权限、审计、冲突、脱敏、生产禁令、日志关联）。

### 阶段 5：`T4` V3 系统配置页与前端集成
1. 新增 `console/v3/settings.html`、`console/v3/assets/system-settings.css`、`console/v3/assets/system-settings.js`。
2. 在 V3 全部现有页面统一预载 `system-settings.css`、`system-settings.js`、更新 `app.js` 版本参数并在侧栏「平台管理」加入受 `settings:read` 控制的「系统配置」入口（V1/V2 保持不变）。
3. 更新 `assets/app.js` 注册 V3 `systemSettingsPage` 路由、页面装载、离开释放与权限显隐控制。
4. 更新 `ConsoleResourceTest.java`、`console-navigation.test.cjs`、`v3-frontend-optimization.test.cjs`，新增 `v3-system-settings.test.cjs`。
5. 验证方法：运行 `mvn -pl cm-agent-console -am test` 与 `node --test cm-agent-console/src/test/js/*.test.cjs`。

### 阶段 6：`T5`–`T6` 全量回归、Rocky 双库验证与文档收口
1. 使用 JDK 21 执行 `mvn -pl cm-agent-api,cm-agent-core,cm-agent-agentscope-adapter,cm-agent-console,cm-agent-server -am test`。
2. 检查并执行 `ssh rocky` 容器环境（`maven:3.9.9-eclipse-temurin-21`）验证 `cm-agent-persistence` 的 PostgreSQL 16 与 MySQL 8.4 测试；如遇远程同步/SSH 限制按规范记录确切原因。
3. 同步更新实现说明、进度账本、`docs/configuration.md`、`README.md` 与 `docs/release-notes.md`。

> 实际执行状态与命令证据请统一查阅[进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)。
