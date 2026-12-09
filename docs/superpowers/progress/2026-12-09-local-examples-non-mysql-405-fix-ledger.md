# 非 MySQL 环境 `/api/tools/local-examples` 405 修复进度账本

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 归档状态：已归档（核定日期：2026-12-09；本工作包范围、自动化验收与本地 Windows 桌面客户端重建均已完成，无未移交事项；远程 MySQL 容器联调见下方限制记录）
- Git 基线：`eb31f7f`
- 提交状态：已随本次本地提交落库（仅包含本需求增量文件，不包含用户本地调试配置文件；未推送远端）
- 发布状态：未发布
- 关联文档：
  - [待办清单](../checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md)
  - [设计](../specs/2026-12-09-local-examples-non-mysql-405-fix-design.md)
  - [计划](../plans/2026-12-09-local-examples-non-mysql-405-fix.md)
  - [执行提示词](../prompts/2026-12-09-local-examples-non-mysql-405-fix-prompt.md)
  - [实现说明](../implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md)

## 1. 实时任务状态

| 编号 | 目标摘要 | 状态 | 实际证据与备注 |
|---|---|---|---|
| `T0` | 恢复 `LocalToolExampleController` 常驻装配并经 `ObjectProvider<MysqlLocalExampleService>` 降级 | 完成 | 已更新 `cm-agent-server/src/main/java/com/cmagent/server/web/LocalToolExampleController.java`，移除类级 `@Profile`/`@ConditionalOnProperty` 并改为 `ObjectProvider<MysqlLocalExampleService>`，保持认证与权限审计前置，保留 `MysqlLocalExampleService` 及注册配置的非生产 `mysql + jdbc` 边界 |
| `T1` | 补齐单元、条件装配与完整 MVC 路由回归测试 | 完成 | 已更新 `LocalToolExampleControllerTest`、`MysqlLocalExampleAvailabilityConfigurationTest` 并在 `ToolControllerTest` 新增完整 Spring Boot MVC 回归测试；本机 JDK 21 服务端 7 组测试 106/106 通过、控制台 Java 19/19 与 Node.js 331/331 通过、全模块快速打包退出码 0 |
| `T2` | 同步发布说明、工作包索引与六份需求工作包文档 | 完成 | 已更新 `docs/release-notes.md`、`docs/superpowers/README.md` 及本主题六份文档，未改动工作区既有本地调试 YAML |

## 2. 事实冲突与裁决记录

- **实际行为（修复前）**：提交 `ab2ff9e` 为 `LocalToolExampleController` 增加了 `@Profile("mysql & !prod & !production & !supabase")` 和 `@ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "jdbc")`，导致桌面版（`local` + 内嵌 PostgreSQL 16）及其他非 `mysql + jdbc` 环境下该 Controller 缺失，`GET /api/tools/local-examples` 匹配至 `ToolController` 的 `PUT/DELETE /api/tools/{id}` 并返回 `405 Method Not Allowed`。
- **预期行为**：[MySQL Profile 内置 LOCAL 工具设计](../specs/2026-07-30-mysql-builtin-local-tools-design.md) 第 8.1/8.2 节要求非 MySQL 或生产类 profile 查询返回空目录、安装返回 `404`。
- **裁决**：判定为提交 `ab2ff9e` 引入的实现缺陷；本次按既有设计恢复 `LocalToolExampleController` 常驻装配与 `ObjectProvider` 降级，不批量改写历史工作包，由本包承接记录。

## 3. 环境基线与验证命令结果

- 本机运行环境：`F:\java21`（OpenJDK 21.0.11 LTS）、Apache Maven 3.9.4、Node.js（`node --test`）。
- 工作区保护：保留工作区原有未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml` 未修改。

| 验证项 | 执行环境 | 命令 | 结果 |
|---|---|---|---|
| 服务端定向测试（工作区配置，首轮） | 本机 Windows JDK 21 | `mvn -pl cm-agent-server -am "-Dsurefire.failIfNoSpecifiedTests=false" "-Dtest=LocalToolExampleControllerTest,MysqlLocalExampleAvailabilityConfigurationTest,ToolControllerTest,MysqlLocalExampleServiceTest,MysqlLocalExampleCatalogTest,MysqlLocalExampleRegistrationConfigurationTest" test` | 5 组非容器单测 37/37 通过；`ToolControllerTest`（25 项）因工作区未提交的本地调试 `application.yml` 强制开启 `local-projects.enabled: true`（缺少 `JdbcClient`）启动失败，属脏配置干扰 |
| 服务端完整回归测试（隔离 `HEAD` 干净配置） | 本机 Windows JDK 21 | `mvn -pl cm-agent-server "-DargLine=-Dspring.config.location=file:///<scratch-clean-config>/" "-Dtest=LocalToolExampleControllerTest,MysqlLocalExampleAvailabilityConfigurationTest,ToolControllerTest,MysqlLocalExampleServiceTest,MysqlLocalExampleCatalogTest,MysqlLocalExampleRegistrationConfigurationTest,ApplicationProfileConfigurationTest" test` | 通过（106/106，0 失败，0 错误：`ApplicationProfileConfigurationTest` 44、`MysqlLocalExampleCatalogTest` 20、`MysqlLocalExampleRegistrationConfigurationTest` 6、`MysqlLocalExampleServiceTest` 5、`LocalToolExampleControllerTest` 3、`MysqlLocalExampleAvailabilityConfigurationTest` 3、`ToolControllerTest` 25） |
| 控制台 Java 与前端 Node.js 测试 | 本机 Windows JDK 21 + Node.js | `mvn -pl cm-agent-console test; node --test cm-agent-console/src/test/js/*.test.cjs` | 通过（`ConsoleResourceTest` 19/19，Node.js 331/331，0 失败） |
| 全模块快速打包 | 本机 Windows JDK 21 | `mvn -q "-DskipTests" package` | 通过（退出码 0） |
| 服务端可执行 JAR 重打包 | 本机 Windows JDK 21 | `mvn -q -pl cm-agent-server -am "-DskipTests" clean install`（依赖 6 模块全量 `clean install`；`cm-agent-server` 因历史测试临时目录被 IDEA 进程占用跳过 `clean` 并删除旧 JAR 后执行 `mvn -q -pl cm-agent-server "-DskipTests" package spring-boot:repackage`） | 通过（`BOOT-INF/lib/` 全部 136 个依赖齐全，含 `cm-agent-api-0.1.0-SNAPSHOT.jar` 12,014 字节及全部 6 个内部模块，修复了此前首次多模块 `spring-boot:repackage` 失败残留 22 字节空 `cm-agent-api` JAR 导致客户端启动 `ClassNotFoundException: com.cmagent.api.PrincipalRef` 的打包缺陷） |
| Windows 桌面客户端构建与实机启动验证 | 本机 Windows x64 + JDK 21 | `scripts/package-windows-desktop.ps1 -JavaHome F:\java21 -ServerJar ...\cm-agent-server-0.1.0-SNAPSHOT.jar -PostgresZip ...\postgresql-16.16-3-windows-x64-binaries.zip`；随后直连内嵌后端实测 `READY` 握手并拉起 `CM Agent.exe` | 通过（校验 `Start-Class=WindowsPilotLauncher`、0 项本地配置泄露、`libs=136`、`apiLen=12014`；实测内嵌后端走完 `STAGE POSTGRES → STAGE SERVER → READY (http://127.0.0.1:18180)` 并 `SHUTDOWN` 退出码 0；正式拉起 `output/cm-agent-desktop-0.1.0/CM Agent/CM Agent.exe` 12 秒后 `CM Agent.exe`(4)、`java.exe`(1)、`postgres.exe`(16) 稳定运行且 `launcher.log` 零新增错误） |

## 4. 未执行项、限制与后续说明

1. **未执行 Rocky Linux 容器与 MySQL/JDBC 集成测试**：本次未修改数据库迁移、JDBC Repository、`MysqlLocalExampleService` 持久化事务逻辑或 `cm-agent-persistence`，因此未通过 `ssh rocky` 执行 `MysqlLocalExampleServiceJdbcPersistenceTest` 或 `cm-agent-persistence` Testcontainers 套件。
2. **本地桌面客户端已原地更新**：`output/cm-agent-desktop-0.1.0/CM Agent` 已更新为包含本次修复的构建产物并重新启动；历史备份目录 `output/cm-agent-desktop-0.1.0-updated` 保持未动。
3. **本地提交边界**：本次仅将本需求增量代码、测试与文档提交至本地仓库，保留用户未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml` 未暂存且未推送远端。
