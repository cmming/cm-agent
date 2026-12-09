# 非 MySQL 环境 `/api/tools/local-examples` 405 修复设计

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 关联文档：
  - [待办清单](../checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md)
  - [计划](../plans/2026-12-09-local-examples-non-mysql-405-fix.md)
  - [执行提示词](../prompts/2026-12-09-local-examples-non-mysql-405-fix-prompt.md)
  - [实现说明](../implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md)
  - [进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)

## 1. 背景与根因

桌面客户端通过 `WindowsPilotLauncher` 以 `--spring.profiles.active=local`（配合内嵌 PostgreSQL 16 或外部 JDBC）启动后端，控制台工具治理页（`app.js`）打开或刷新时会调用 `GET /api/tools/local-examples`。

在历史提交 `ab2ff9e` 中，`LocalToolExampleController` 被增加了 `@Profile("mysql & !prod & !production & !supabase")` 和 `@ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "jdbc")`。当服务运行在桌面版 `local`、`test`、`postgres`、`memory` 或生产类 profile 时，该 Controller 不会注册；Spring MVC 进而将 `GET /api/tools/local-examples` 匹配至 `ToolController` 的 `PUT/DELETE /api/tools/{id}`，因缺少 `GET /{id}` 抛出 `HttpRequestMethodNotSupportedException`，返回 HTTP `405 Method Not Allowed`。

该实际行为违背了既有设计 [MySQL Profile 内置 LOCAL 工具设计](2026-07-30-mysql-builtin-local-tools-design.md) 第 8.1/8.2 节的预期契约：非 MySQL 或生产类 profile 应返回空目录（`200 []`）且安装接口返回 `404 Not Found`。

## 2. 目标与非目标

- 目标：
  - 在所有非 `mysql + jdbc` 环境（包含桌面端 `local` + PostgreSQL 16、`test`、`memory` 及生产类 profile）中，`GET /api/tools/local-examples` 对已认证且具 `tool:read` 权限的主体稳定返回 `200 []`，消除工具治理页 `405` 报错。
  - `POST /api/tools/local-examples/{key}` 在服务未启用时稳定返回统一脱敏 `404 Not Found`，不暴露安装能力。
  - 认证、权限校验（`tool:read` / `tool:grant`）与拒绝审计始终先于服务可用性判断执行。
- 非目标：
  - 不在非 MySQL 或生产类 profile 中启用内置 LOCAL 示例执行器注册或安装能力。
  - 不修改 `ToolController` 路径契约、前端错误提示降级逻辑、数据库 Schema 或已构建的桌面安装包文件。

## 3. 方案选择与决定

| 编号 | 决定 | 选择 | 理由与影响 |
|---|---|---|---|
| `D1` | 路由承接与条件边界分离 | `LocalToolExampleController` 常驻装配，通过 `ObjectProvider<MysqlLocalExampleService>` 延迟读取服务；`MysqlLocalExampleService` 与 `MysqlLocalExampleRegistrationConfiguration` 保留原有 `@Profile` 和 `@ConditionalOnProperty` | 直接恢复既有 8.1/8.2 契约，避免 `/api/tools/local-examples` 落入 `ToolController` 的 `/{id}` 触发 405；浏览器与桌面客户端零红字且零 404/405 网络错误，同时严格维持非允许环境零执行器、零安装服务的安全边界 |
| `D2` | 权限与审计前置顺序 | `list` 与 `install` 均在 `serviceProvider.getIfAvailable()` 之前执行 `principal()` 与 `authorize()` | 防止未认证或无权限主体通过响应码差异探测后端激活的 profile 或持久化模式 |

## 4. 调用链与约束

```text
GET /api/tools/local-examples
  → SecurityConfig (JWT 认证)
  → LocalToolExampleController#list
      → principal(authentication)
      → authorize(principal, "tool:read", "local-examples")  // 拒绝时写审计并返回 403
      → serviceProvider.getIfAvailable()
          ├─ null (非 mysql+jdbc 或生产类 profile) → 200 []
          └─ MysqlLocalExampleService             → 示例租户返回 [echo, add]，其他租户返回 []

POST /api/tools/local-examples/{key}
  → SecurityConfig (JWT 认证)
  → LocalToolExampleController#install
      → principal(authentication)
      → authorize(principal, "tool:grant", key)              // 拒绝时写审计并返回 403
      → serviceProvider.getIfAvailable()
          ├─ null (非 mysql+jdbc 或生产类 profile) → 404 (ApiExceptionHandler 统一脱敏响应)
          └─ MysqlLocalExampleService             → 按原租户/冲突/事务/审计链路执行
```

## 5. 验收标准

- `mysql + jdbc`（非生产 profile）：仍装配 `MysqlLocalExampleService` 并按既有行为提供示例目录与安装能力。
- `local + jdbc`、`test`、`mysql + memory`、`mysql + prod/production/supabase`：不装配 `MysqlLocalExampleService`，`GET /api/tools/local-examples` 返回 `200 []`，`POST /api/tools/local-examples/{key}` 返回 `404`。
- 完整 MVC 上下文同时存在 `ToolController` 与 `LocalToolExampleController` 时，不再发生 `/api/tools/local-examples` 的 `405` 路由冲突。
- 未认证返回 `401`，缺少 `tool:read` 或 `tool:grant` 返回 `403` 并记录拒绝审计。

当前执行状态与验证结果统一见[进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。
