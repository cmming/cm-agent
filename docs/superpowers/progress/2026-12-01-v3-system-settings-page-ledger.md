# V3 系统配置页面（一期）进度账本

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`
- 归档状态：当前
- Git 基线：`da0b5e8`
- 提交状态：已随本次本地提交落库（仅包含本需求增量文件，不包含用户本地调试配置文件；未推送远端）
- 发布状态：未发布
- 关联文档：
  - [待办清单](../checklists/2026-12-01-v3-system-settings-page-checklist.md)
  - [设计](../specs/2026-12-01-v3-system-settings-page-design.md)
  - [计划](../plans/2026-12-01-v3-system-settings-page.md)
  - [执行提示词](../prompts/2026-12-01-v3-system-settings-page-prompt.md)
  - [实现说明](../implementation/2026-12-01-v3-system-settings-page-implementation-design.md)

## 1. 实时任务状态

| 编号 | 目标摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T0` | 核心领域契约、错误码与 V36 双库 Flyway 迁移 | 已完成 | 新增 `ApiErrorCode` 3 项、核心领域/仓储契约、`V36` PostgreSQL/MySQL 迁移与 `JdbcPlatformSettingRepository`，已在 Rocky 双库 Testcontainers 实测通过 |
| `T1` | 运行时构造期固化点热生效适配 | 已完成 | 完成 `AgentScopeReActExecutor`、`AgentScopeHarnessExecutor`、`AgentScopeRuntimeAdapter`、`RepositoryAgentStateStore`、`SkillPackageParser`、`ModelCatalogDiscoveryService`、`LocalProjectSelections`/`LocalProjectDirectoryTickets` 动态供应器重载及全白名单 `*Properties` `volatile` 化；修复 `WorkspaceImportConfiguration` 空占位符误匹配 |
| `T2` | `PlatformSettingsService` 白名单校验、基线管理与脱敏诊断 | 已完成 | 完成 6 大域白名单热配置与 8 大分组脱敏只读诊断、硬限制与跨字段约束、严格生产 Profile 门禁、多实例版本刷新及严格审计事务协同 |
| `T3` | REST 接口、独立权限码与错误处理 | 已完成 | 新增 `GET/PUT /api/system-settings`（`Cache-Control: no-store`）、`settings:read`/`settings:write` 独立权限门禁、默认空 `bootstrap-admin-settings-permissions`、`ApiExceptionHandler` 同号 `errorId` 诊断日志与 `/console/v3/settings` 短路径 |
| `T4` | V3 系统配置页面与导航接入 | 已完成 | 新增 `console/v3/settings.html`、`system-settings.css`、`system-settings.js`（零 `.innerHTML`/`localStorage`/`sessionStorage`），更新 `app.js` 与全部 10 个 V3 页面预载和按 `settings:read` 显隐的侧栏入口；V1/V2 保持未动 |
| `T5` | 全栈测试与双库容器集成验证 | 已完成 | 本机 JDK 21 + Node.js 与 Rocky Linux `maven:3.9.9-eclipse-temurin-21` 容器（PostgreSQL 16 + MySQL 8.4）全部通过 |
| `T6` | 实现说明、账本与生产文档收口 | 已完成 | 已同步实现说明、进度账本、`README.md`、`docs/configuration.md` 与 `docs/release-notes.md` |

## 2. 环境基线核查记录

- 本机工作区：`git status -s` 保留用户既有未提交修改（`application.yml`、`application-local.yml`、`application-mysql.yml`），全程未改写且未上传至远程环境。
- 本机运行环境：`F:\java21`（OpenJDK 21.0.11 LTS）、Maven 3.9.4、Node.js v24.11.1。
- 远程容器验证环境：`ssh rocky` 连通，Docker Engine 23.0.6，容器镜像 `maven:3.9.9-eclipse-temurin-21`（OpenJDK 21.0.7 + Maven 3.9.9），数据库容器镜像 `postgres:16-alpine`（PostgreSQL 16.14）与 `mysql:8.4`；同步干净 `HEAD=da0b5e8` bundle + 84 个本次任务增量文件至 `/root/cm-agent-v3-settings-20261201/workspace`。

## 3. 验证命令与结果

| 验证项 | 执行环境 | 命令 | 结果 |
|---|---|---|---|
| 核心领域单元测试 | 本机 Windows JDK 21 | `mvn -pl cm-agent-api,cm-agent-core -am test` | 通过（含 `PlatformSettingsDomainTest` 3/3） |
| 适配器全量 + 动态选项测试 | 本机 Windows JDK 21 | `mvn -pl cm-agent-agentscope-adapter -am test` & `-Dtest=AgentScopeRuntimeDynamicOptionsTest` | 通过（原 188 项 + 新增 2 项热更新/单轮冻结测试，0 失败） |
| V3 控制台资源测试 | 本机 Windows JDK 21 | `mvn -pl cm-agent-console -am test` | 通过（`ConsoleResourceTest` 19/19，0 失败） |
| 前端全量 Node.js 单测 | 本机 Windows Node v24.11.1 | `node --test cm-agent-console/src/test/js/*.test.cjs` | 通过（323/323，含新增 `v3-system-settings.test.cjs` 4/4） |
| 服务端系统配置与回归测试（使用 `HEAD` 干净配置隔离本地脏 YAML） | 本机 Windows JDK 21 | `mvn -pl cm-agent-server -am "-Dtest=PlatformSettingsServiceTest,BootstrapAdminSettingsPermissionTest,SystemSettingsControllerTest,BootstrapAdminSettingsPermissionWebTest,AuthControllerTest,ConsoleControllerRoutingTest,WorkspaceImportConfigurationTest,AgentScopeRuntimeConfigurationTest,SkillPackageParserTest,ModelCatalogDiscoveryServiceTest,LocalProjectSelectionsTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` | 通过（69/69，0 失败，0 错误） |
| 双库 Flyway `V36` 迁移与 JDBC 仓储集成测试 | Rocky Linux `maven:3.9.9-eclipse-temurin-21` + Testcontainers (`postgres:16-alpine`, `mysql:8.4`) | `mvn -pl cm-agent-persistence -am -Dtest=MigrationTest,JdbcPlatformSettingRepositoryTest -Dsurefire.failIfNoSpecifiedTests=false test` | 通过（5/5：`MigrationTest` 3/3 逐表逐列中文注释及 1→36 升级路径、`JdbcPlatformSettingRepositoryTest` 2/2 覆盖/重置/乐观锁冲突/排空聚合，0 失败） |
| 干净 `HEAD` 基线跨模块与 Profile 安全回归 | Rocky Linux `maven:3.9.9-eclipse-temurin-21` | `mvn -pl cm-agent-server -am -Dtest=PlatformSettingsDomainTest,ConsoleResourceTest,AgentScopeRuntimeDynamicOptionsTest,JdbcRuntimeExecutionModeRepositoryTest,ApplicationProfileConfigurationTest,PlatformSettingsServiceTest,BootstrapAdminSettingsPermissionTest,SystemSettingsControllerTest,BootstrapAdminSettingsPermissionWebTest,AuthControllerTest,ConsoleControllerRoutingTest,WorkspaceImportConfigurationTest -Dsurefire.failIfNoSpecifiedTests=false test` | 通过（core 3 + console 19 + adapter 2 + server 77，其中 `ApplicationProfileConfigurationTest` 44/44 全部通过，0 失败） |
| 全模块快速打包验证 | 本机 Windows JDK 21 | `mvn -q "-DskipTests" package` | 通过（全模块打包成功，退出码 0） |

## 4. 阻塞、限制与遗留观察项

1. **未执行真实浏览器手工点击验收**：本次已完成完整 V3 HTML/CSS/JS 静态契约、DOM 交互逻辑单测（323 项）与服务端 MockMvc 端到端接口验证，但未在本机或远端启动真实运行态 Server 进行真人浏览器视觉点击验收；上线前可在本地配置 `cm-agent.security.bootstrap-admin-settings-permissions: [settings:read, settings:write]` 启动服务实机浏览 `/console/v3/settings.html`。
2. **本机工作区用户脏配置隔离**：本机存在用户未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml`（含本地调试开关），本机执行未隔离配置的 `ApplicationProfileConfigurationTest` 会命中用户本地 `allow-http: true` 设置；该套件已在 Rocky 干净基线容器中 44/44 全量通过。
3. **本地提交边界**：本次仅执行本地 Git 提交（不包含用户本地未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml`，亦未推送至远端）；Rocky 临时验证目录 `/root/cm-agent-v3-settings-20261201` 未影响任何宿主机常驻服务或无关容器。
