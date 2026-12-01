# V3 系统配置页面（一期）待办清单

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`（前序设计关键取舍 `D1`–`D4` 已由用户明确确认）
- Git 基线：`da0b5e8`
- 关联文档：
  - [设计](../specs/2026-12-01-v3-system-settings-page-design.md)
  - [计划](../plans/2026-12-01-v3-system-settings-page.md)
  - [执行提示词](../prompts/2026-12-01-v3-system-settings-page-prompt.md)
  - [实现说明](../implementation/2026-12-01-v3-system-settings-page-implementation-design.md)
  - [进度账本（实时状态与证据唯一入口）](../progress/2026-12-01-v3-system-settings-page-ledger.md)

## 1. 需求范围与已确认决定

在默认 V3 控制台新增「系统配置」管理页（`/console/v3/settings.html`），向具备平台级配置权限的管理员提供：
1. **白名单热生效运行策略的在线修改与恢复部署默认**（`D1`：一期仅开放热生效白名单在线修改，不包含“需重启生效持久化覆盖”）；
2. **基础设施、部署期开关与安全密钥的脱敏只读诊断**（含 `execution-mode` 独立只读排空状态诊断卡片，绝不回显密钥、密码、完整 JDBC URL 或宿主绝对路径）；
3. **独立平台级 RBAC 权限码** `settings:read` / `settings:write`（`D2`：生产由外部身份系统分配，仅 `local`/`test` 等非严格 profile 的 bootstrap admin 可通过显式白名单配置可选附带）；
4. **仅新增于默认 V3 控制台**（`D3`：V1/V2 页面与入口保持原样）；
5. **8 大配置分组 + 顶部 4 张摘要卡 + 独立执行模式排空诊断卡片 + 保存前差异核对与审计确认弹窗**（`D4`）。

## 2. 当前事实与假设

- **已核实事实**：
  - 服务端全部系统配置分布在 20 个 `*Properties` 类中（详见[设计](../specs/2026-12-01-v3-system-settings-page-design.md)）；模型配置、动态 HTTP 工具、沙箱租户端点、项目默认模型已有独立管理入口，不重复建设。
  - 当前最新 Flyway 迁移版本为 `V35`（`cm-agent-persistence/src/main/resources/db/migration/{postgresql,mysql}/V35__*.sql`），下一可用版本为 `V36`。
  - 构造期固化配置参数的消费者主要有 4 处：`AgentScopeRuntimeAdapter`/`AgentScopeReActExecutor`/`AgentScopeHarnessExecutor`（`AgentScopeRuntimeOptions`）、`RepositoryAgentStateStore`（`approvalTtl`）、`SkillPackageParser`（`allowedResourceTypes`）、`ModelCatalogDiscoveryService`（默认 `HttpToolUrlPolicy` 快照）。
  - 工作区存在用户本地未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml`，实施过程必须保持这三份文件原样不动。
- **假设与边界**：
  - 本期不开放修改 `server.*`、`spring.profiles.active`、`cm-agent.persistence.*`、所有 AES/JWT/Secret 密钥、宿主路径、`.exe` 工具链及 `@ConditionalOnProperty` 启动期开关。
  - 多实例 JDBC 部署通过数据库全局版本号与读前同步实现配置一致性，不引入额外消息中间件。

## 3. 任务清单

| 编号 | 目标 | 涉及文件线索 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T0` | 补充错误码、领域对象、仓储契约与 V36 双库 Flyway 迁移 | `cm-agent-api/ApiErrorCode.java`、`cm-agent-core/domain/*`、`cm-agent-core/repository/*`、`cm-agent-persistence/db/migration/{postgresql,mysql}/V36__add_platform_settings.sql`、`JdbcPlatformSettingRepository.java`、`JdbcRuntimeExecutionModeRepository.java`、`MigrationTest.java` | 无 | 1. 新增系统配置错误码；2. `V36` 双库表及每列均有中文原生注释，登记 `settings:read`/`settings:write` 但不自动赋权；3. JDBC 仓储支持行锁乐观锁 CAS 批量保存/删除覆盖，且排空聚合计数查询不泄露租户业务详情 | `mvn -pl cm-agent-api,cm-agent-core -am test`；Rocky 容器跑 `MigrationTest` 与 `JdbcPlatformSettingRepositoryTest` |
| `T1` | 适配运行时构造期固化点支持动态配置快照 | `cm-agent-agentscope-adapter`（`AgentScopeRuntimeAdapter`、`AgentScopeReActExecutor`、`AgentScopeHarnessExecutor`）、`cm-agent-server`（`AgentScopeRuntimeConfiguration`、`RepositoryAgentStateStore`、`SkillPackageParser`、`SkillConfiguration`、`ModelCatalogDiscoveryService`、白名单 `*Properties` `volatile` 可见性） | `T0` | 1. 保留全部既有构造器/工厂向后兼容；2. 热修改运行参数后，新发起 Run/发现/解析/审批读取新值，进行中的 Run 继续使用启动时冻结的参数快照 | `mvn -pl cm-agent-agentscope-adapter,cm-agent-server -am test`（含热生效单测） |
| `T2` | 实现 `PlatformSettingsService` 白名单校验、基线管理、脱敏诊断与严格审计协同 | `cm-agent-server/service/PlatformSettingsService.java`、`PlatformSettingsCatalog.java`、`PlatformSettingsException.java`、`InMemoryPlatformSettingRepository.java`、`ServerRepositoryConfiguration.java`、`JdbcPersistenceConfiguration.java` | `T0`、`T1` | 1. 启动捕获不可变部署基线并加载已有覆盖；2. 严格校验类型、硬上限、交叉约束及严格生产 Profile 禁令；3. 写操作先短事务持久化并写严格审计（`SETTINGS_UPDATE`），失败回滚且不污染内存；4. 脱敏诊断绝不输出密钥、密码、完整 JDBC URL 或宿主路径 | `PlatformSettingsServiceTest` 覆盖校验、禁令、恢复默认、审计失败回滚与热生效 |
| `T3` | 实现系统配置 REST 接口、独立权限与错误处理 | `SystemSettingsController.java`、`ApiExceptionHandler.java`、`BootstrapAdminProperties.java`、`AuthController.java`、`ConsoleController.java` | `T2` | 1. `GET /api/system-settings` 要求 `settings:read`，`PUT /api/system-settings` 要求 `settings:write`，拒访问写 `ACCESS_DENIED` 审计并返 403；2. 冲突返 409/SYSTEM_SETTINGS_CONFLICT，校验失败返 400/SYSTEM_SETTINGS_INVALID，生产禁令返 403/SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE，审计不可用返 503/AUDIT_UNAVAILABLE，所有响应与日志共用 `errorId`；3. `bootstrap-admin-settings-permissions` 默认空，仅非严格 profile 白名单子集有效；4. V3 路由白名单支持 `/console/v3/settings` | `SystemSettingsControllerTest`（MockMvc 认证、权限、审计、冲突、脱敏与日志 `errorId` 断言） |
| `T4` | 开发 V3 系统配置页及侧栏导航接入 | `console/v3/settings.html`、`console/v3/assets/system-settings.js`、`console/v3/assets/system-settings.css`、V3 全部现有 HTML 页面、`assets/app.js` | `T3` | 1. 仅 V3 新增入口，V1/V2 零改动；2. 无 `settings:read` 隐藏导航，仅 `settings:read` 整页只读；3. 支持 8 分组、搜索、热生效/只读/已覆盖筛选、硬上限前端校验、执行模式只读排空卡片、恢复默认、`<dialog>` 差异核对与必填审计原因确认；4. 零 `.innerHTML`、`localStorage`、`sessionStorage` | `ConsoleResourceTest`、`node --test cm-agent-console/src/test/js/*.test.cjs` |
| `T5` | 补齐测试矩阵与双库容器集成验证 | 上述模块全部单元测试、MockMvc 集成测试、JS 测试及 Rocky Linux `maven:3.9.9-eclipse-temurin-21` 容器双库迁移与仓储测试 | `T0`–`T4` | 本地全量单测与 JS 测试通过；Rocky 容器 PostgreSQL 16 与 MySQL 8.4 测试通过（如远程受环境限制则如实记录确切阻塞） | 实际验证命令与输出全部记录于账本 |
| `T6` | 更新实现说明、进度账本与生产文档同步 | `docs/superpowers/implementation/*`、`docs/superpowers/progress/*`、`docs/configuration.md`、`README.md`、`docs/release-notes.md` | `T5` | 文档与实际行为一致，无凭据泄露，单一状态源完整闭合 | 人工与脚本交叉检查链接与差异 |

## 4. 必要门禁

- **安全红线**：任何响应、日志、审计详情或静态页面不得出现真实或本地测试密钥、数据库密码、完整 JDBC URL 或宿主绝对路径。
- **兼容性**：不破坏 `AuthControllerTest` 默认权限集、嵌入式 Starter/Adapter 旧构造器及 V1/V2 控制台资源契约。
- **严格审计与错误诊断**：所有配置写入与权限拒绝均进入严格审计；失败响应具备稳定 `errorCode`、脱敏中文原因及与后台日志一致的 `errorId`。
- **双库注释规范**：`V36` 必须在 PostgreSQL 16 与 MySQL 8.4 上通过逐表逐字段非空中文注释断言。

> 当前任务状态、验证命令结果与提交/阻塞事实请查阅[进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)。
