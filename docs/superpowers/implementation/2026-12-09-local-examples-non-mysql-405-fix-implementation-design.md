# 非 MySQL 环境 `/api/tools/local-examples` 405 修复实现说明

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 关联文档：
  - [待办清单](../checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md)
  - [设计](../specs/2026-12-09-local-examples-non-mysql-405-fix-design.md)
  - [计划](../plans/2026-12-09-local-examples-non-mysql-405-fix.md)
  - [执行提示词](../prompts/2026-12-09-local-examples-non-mysql-405-fix-prompt.md)
  - [进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)

## 1. 实际代码与文档改动

1. **`cm-agent-server/src/main/java/com/cmagent/server/web/LocalToolExampleController.java`**
   - 移除类级 `@Profile("mysql & !prod & !production & !supabase")` 和 `@ConditionalOnProperty(prefix = "cm-agent.persistence", name = "mode", havingValue = "jdbc")`，使 `/api/tools/local-examples` 路由在所有运行环境下均由 `LocalToolExampleController` 承接，不再回退落入 `ToolController` 的 `PUT/DELETE /api/tools/{id}`。
   - 依赖注入改为 `ObjectProvider<MysqlLocalExampleService>`；`list` 与 `install` 维持先执行认证解析和 `tool:read`/`tool:grant` 权限校验（拒绝记录审计），再调用 `serviceProvider.getIfAvailable()`。
   - 当 `MysqlLocalExampleService` 未装配时，`list` 返回 `List.of()`（HTTP `200 []`），`install` 抛出 `ResponseStatusException(HttpStatus.NOT_FOUND, "内置 LOCAL 示例不可用")`，经 `ApiExceptionHandler` 返回统一脱敏 `404` 响应。
   - 补充说明常驻装配原因与安全边界的中文 JavaDoc 与行内注释。
2. **`cm-agent-server/src/test/java/com/cmagent/server/web/LocalToolExampleControllerTest.java`**
   - 适配 `ObjectProvider<MysqlLocalExampleService>` 构造器，并新增 `服务未启用时仍校验权限并返回空目录或404` 用例。
3. **`cm-agent-server/src/test/java/com/cmagent/server/web/MysqlLocalExampleAvailabilityConfigurationTest.java`**
   - 更新 `mysql+memory` 测试用例，校验不装配 `MysqlLocalExampleService`、装配 `LocalToolExampleController` 且 `GET` 返回 `200 []`、`POST` 返回 `404`。
   - 新增 `非mysql或生产profile不装配安装服务且目录返回空列表安装返回404`，覆盖 `local`、`mysql+prod`、`mysql+production`、`mysql+supabase` 组合。
4. **`cm-agent-server/src/test/java/com/cmagent/server/web/ToolControllerTest.java`**
   - 新增 `非mysql环境访问内置示例目录返回空数组而非落入工具路径触发405`，在完整 `@SpringBootTest` + MockMvc（同时加载 `ToolController`、`LocalToolExampleController`、`SecurityConfig`、`ApiExceptionHandler`）中验证 401、403 审计、200 `[]` 与安装 404 统一错误体。
5. **文档与索引**
   - 更新 `docs/release-notes.md` 与 `docs/superpowers/README.md`，生成本工作包六份文档。

## 2. 与设计及历史实现的差异

- 与本次设计 `2026-12-09-local-examples-non-mysql-405-fix-design.md` 一致，无偏离。
- 与历史说明 `docs/superpowers/implementation/2026-07-30-mysql-builtin-local-tools-implementation-design.md` 第 8 节（描述提交 `ab2ff9e` 为 Controller 添加 `@Profile` 与 `@ConditionalOnProperty` 且其他 profile 不创建 API Bean）存在明确纠偏：本次保留历史原文不批量改写，由本工作包记录路由回归原因并恢复原设计文档 [2026-07-30-mysql-builtin-local-tools-design.md](../specs/2026-07-30-mysql-builtin-local-tools-design.md) 第 8.1/8.2 节的预期行为。

实时任务状态、实际验证命令结果与提交/发布记录统一见[进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。
