# 非 MySQL 环境 `/api/tools/local-examples` 405 修复待办清单

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 需求来源：用户反馈桌面客户端（工具治理页面）访问 `/api/tools/local-examples` 返回 `405 Method Not Allowed`
- Git 基线：`eb31f7f`
- 关联文档：
  - [设计](../specs/2026-12-09-local-examples-non-mysql-405-fix-design.md)
  - [计划](../plans/2026-12-09-local-examples-non-mysql-405-fix.md)
  - [执行提示词](../prompts/2026-12-09-local-examples-non-mysql-405-fix-prompt.md)
  - [实现说明](../implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md)
  - [进度账本（唯一状态与证据入口）](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)

## 1. 当前范围与事实基线

- 已核实现状：
  - `cm-agent-console/src/main/resources/META-INF/resources/assets/app.js` 在工具治理页加载与刷新时调用 `GET /api/tools/local-examples`。
  - `cm-agent-server/src/main/java/com/cmagent/server/WindowsPilotLauncher.java` 桌面离线单机与外部试装模式均以 `--spring.profiles.active=local` 启动服务，未激活 `mysql` profile。
  - `cm-agent-server/src/main/java/com/cmagent/server/web/LocalToolExampleController.java` 在历史提交 `ab2ff9e` 被附加 `@Profile("mysql & !prod & !production & !supabase")` 与 `@ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "jdbc")`，导致非 `mysql + jdbc` 环境下控制器未装配。
  - `cm-agent-server/src/main/java/com/cmagent/server/web/ToolController.java` 映射了 `PUT/DELETE /api/tools/{id}` 但没有 `GET /api/tools/{id}`；控制器缺失时 `GET /api/tools/local-examples` 匹配到 `/api/tools/{id}` 并触发 HTTP 405。
  - 既有设计规范 [MySQL Profile 内置 LOCAL 工具设计](../specs/2026-07-30-mysql-builtin-local-tools-design.md) 第 8.1/8.2 节要求非 MySQL 或生产类 profile 查询返回空目录、安装返回 `404`。
- 默认模式假设：
  - 保持 `MysqlLocalExampleService` 和 `MysqlLocalExampleRegistrationConfiguration` 的非生产 `mysql + jdbc` 激活边界不变，不在非 MySQL 环境开放安装能力。
  - 不修改控制台既有 500 局部降级展示策略，不涉及数据库迁移或已打包桌面产物的直接覆写。

## 2. 任务清单

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| `T0` | 恢复 `LocalToolExampleController` 常驻装配并经 `ObjectProvider<MysqlLocalExampleService>` 降级 | `cm-agent-server/src/main/java/com/cmagent/server/web/LocalToolExampleController.java` | 无 | 1. 认证与 `tool:read`/`tool:grant` 权限校验及拒绝审计始终在服务可用性判断之前执行；2. 服务不可用时 `GET /api/tools/local-examples` 返回 `200 []`，`POST /api/tools/local-examples/{key}` 返回 `404`；3. `MysqlLocalExampleService` 与执行器注册条件保持非生产 `mysql + jdbc` 不变 | 单元测试与条件装配测试 |
| `T1` | 补齐单元、条件装配与完整 MVC 路由回归测试 | `cm-agent-server/src/test/java/com/cmagent/server/web/LocalToolExampleControllerTest.java`、`MysqlLocalExampleAvailabilityConfigurationTest.java`、`ToolControllerTest.java` | `T0` | 1. 覆盖 `mysql+memory`、`local+jdbc`、`mysql+prod/production/supabase` 下不装配 `MysqlLocalExampleService` 且目录返回 `[]`、安装返回 `404`；2. 在含 `ToolController` 的完整 `@SpringBootTest` + MockMvc 上下文中验证非 `mysql` 环境 `GET /api/tools/local-examples` 返回 `200 []` 而非 `405`，并覆盖未认证 401、缺权限 403 审计及安装 404 统一脱敏响应 | JDK 21 下运行服务端与控制台测试及多模块打包 |
| `T2` | 同步发布说明、工作包索引与六份需求工作包文档 | `docs/release-notes.md`、`docs/superpowers/README.md` 及本主题六份文档 | `T1` | 发布说明记录该路由修复；六份工作包职责、链接与单一状态源一致；不修改工作区无关脏配置文件 | 核对 `git status`、相对链接与账本证据 |

## 3. 必要门禁

- 使用 JDK 21 运行相关服务端单元测试、条件装配测试、`ToolControllerTest` 完整 MVC 测试（在工作区存在本地调试 YAML 时隔离干净 `HEAD` 配置）、控制台 Java/Node.js 测试及多模块打包。
- 不覆盖用户本地未提交的 `application.yml`、`application-local.yml`、`application-mysql.yml`。
- 不弱化生产类 profile 或权限审计边界。

## 4. 当前状态与证据

任务实时状态、执行命令、实际测试结果、限制及提交/发布状态统一见[进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。
