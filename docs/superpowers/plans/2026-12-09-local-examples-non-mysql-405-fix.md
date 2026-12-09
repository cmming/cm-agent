# 非 MySQL 环境 `/api/tools/local-examples` 405 修复实施计划

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 关联文档：
  - [待办清单](../checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md)
  - [设计](../specs/2026-12-09-local-examples-non-mysql-405-fix-design.md)
  - [执行提示词](../prompts/2026-12-09-local-examples-non-mysql-405-fix-prompt.md)
  - [实现说明](../implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md)
  - [进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)

## 1. 实施顺序

1. **`T0` 控制器装配与降级修复**（无前置依赖）
   - 修改 `cm-agent-server/src/main/java/com/cmagent/server/web/LocalToolExampleController.java`：
     - 移除类级 `@Profile` 与 `@ConditionalOnProperty` 注解，保持控制器常驻映射 `/api/tools/local-examples`。
     - 构造参数由 `MysqlLocalExampleService` 改为 `ObjectProvider<MysqlLocalExampleService>`。
     - `list` 与 `install` 保持先执行 `principal` 和 `authorize`，随后通过 `serviceProvider.getIfAvailable()` 判断服务是否可用；不可用时 `list` 返回 `List.of()`，`install` 抛出 `ResponseStatusException(HttpStatus.NOT_FOUND, "内置 LOCAL 示例不可用")`。
     - 补充符合仓库注释规范的中文 JavaDoc 与安全边界注释。
2. **`T1` 测试更新与端到端回归补充**（依赖 `T0`）
   - 更新 `cm-agent-server/src/test/java/com/cmagent/server/web/LocalToolExampleControllerTest.java`：适配 `ObjectProvider` 构造器，并新增服务未启用时权限拒绝审计、目录空列表及安装 `404` 用例。
   - 更新 `cm-agent-server/src/test/java/com/cmagent/server/web/MysqlLocalExampleAvailabilityConfigurationTest.java`：调整 `mysql+memory` 断言为不装配 `MysqlLocalExampleService` 且控制器返回 `200 []` / `404`；新增 `local`、`mysql,prod`、`mysql,production`、`mysql,supabase` 条件装配测试。
   - 补充 `cm-agent-server/src/test/java/com/cmagent/server/web/ToolControllerTest.java`：在完整 Spring Boot MVC 上下文中验证 `GET /api/tools/local-examples`（401、403 审计、200 `[]`）与 `POST /api/tools/local-examples/echo`（403 审计、404 脱敏 `ApiErrorResponse`），覆盖与 `ToolController` 共存场景。
3. **`T2` 文档与工作包收口**（依赖 `T1`）
   - 更新 `docs/release-notes.md` 与 `docs/superpowers/README.md`。
   - 补齐并核对本主题六份工作包文档及链接，确保状态与测试证据只写入账本。

## 2. 预期验证方法

- 使用 JDK 21 运行控制台 Java 测试与前端 Node.js 测试：
  - `mvn -pl cm-agent-console test`
  - `node --test cm-agent-console/src/test/js/*.test.cjs`
- 使用 JDK 21 与隔离的 `HEAD` 基线配置运行服务端工具示例、路由与 Profile 安全测试：
  - `mvn -pl cm-agent-server "-DargLine=-Dspring.config.location=file:///<clean-config-dir>/" "-Dtest=LocalToolExampleControllerTest,MysqlLocalExampleAvailabilityConfigurationTest,ToolControllerTest,MysqlLocalExampleServiceTest,MysqlLocalExampleCatalogTest,MysqlLocalExampleRegistrationConfigurationTest,ApplicationProfileConfigurationTest" test`
- 使用 JDK 21 运行全模块快速打包：
  - `mvn -q "-DskipTests" package`

实时执行进度、实际命令结果与未验证范围统一记录于[进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。
