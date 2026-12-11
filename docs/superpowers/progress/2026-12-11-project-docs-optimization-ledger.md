# 全项目活跃文档分析与整体优化进度账本

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`1a7fee7`
- 提交状态：未提交
- 发布状态：未发布（纯文档与配置参考同步优化；未改动 Java/JS 业务代码、运行期 YAML 或数据库迁移）

> 本账本是任务实时状态、验证命令结果、遗留问题、提交状态与归档结论的唯一权威入口。

## 1. 任务执行状态

| 编号 | 目标 | 状态 | 证据与说明 |
| --- | --- | --- | --- |
| `T0` | 全仓盘点活跃文档、测试断言与跨文档锚点 | 完成 | 已完成双维度全量审计与初始 21 份活跃文档 369 条链接扫描，识别 P0/P1/P2 问题与保护边界 |
| `T1` | 优化根文档、文档入口与 MkDocs 站点导航 | 完成 | 已更新 `AGENTS.md`、`PRODUCT.md`、`DESIGN.md`、`GLOSSARY.md`、`docs/README.md`、`mkdocs.yml` |
| `T2` | 修复配置说明、全量配置参考与部署指南硬错误并同步最新基线 | 完成 | 已更新 `docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/deployment.md` |
| `T3` | 优化运维说明、技能沙箱端点与工具开发指南 | 完成 | 已更新 `docs/operations.md`、`docs/skill-sandbox-endpoints.md`、`docs/tool-development-guide.md` |
| `T4` | 同步架构、Harness、路线图、V3 视觉规范、发布说明与模块 README | 完成 | 已更新 `docs/technical-architecture.md`、`docs/harness-module.md`、`docs/roadmap.md`、`docs/design/console-v3/DESIGN.md` + `design.json`、`docs/release-notes.md`、`cm-agent-core/README.md`、`cm-agent-agentscope-adapter/README.md` 与 `README.md` 迁移计数微调 |
| `T5` | 生成本次任务六份工作包文档并更新索引 | 完成 | 已生成同日期、同主题六件套并登记至 [工作包索引](../README.md) |
| `T6` | 执行全仓文档链接/锚点校验、前端单测与后端文档契约测试 | 完成 | 35 份文档 604 条本地链接与锚点零失败；`mkdocs.yml` 覆盖全部 14 份核心 `docs/` 文档；`console-core.test.cjs` 75/75 通过；JDK 21 后端文档与配置元数据契约测试 3/3 通过 |

## 2. 决定与差异核定记录

- 工作模式：`mode=default`，`D1`–`D5` 自主决定详见 [设计说明](../specs/2026-12-11-project-docs-optimization-design.md#2-优化目标与方案决定modedefault)。
- 核实并修复的重点实现/文档冲突（全部判定为文档过期、笔误或漏同步，未改写任何已确认需求/ADR）：
  1. `docs/tool-development-guide.md:349-350` 缺失 `<tenantId>|` 复合键导致按文档配置 HTTP Secret 必败 → 已修正为 `"[<tenantId>|secret/...]"`.
  2. `docs/configuration.md:678-679` 环境变量少 `S`（`CM_AGENT_LOCAL_PROJECT_*`）与 L136 错误前缀 `cm-agent.approvals.expiry.*` → 已对照源码修正。
  3. `docs/configuration.md` 原缺失 `"JSON Pointer"` 导致 `DynamicToolDocumentationContractTest` 契约失配 → 已在动态 HTTP 工具段补全 V7 移除历史 JSON Pointer 映射说明并实测通过。
  4. `docs/deployment.md:22` 缺失 `spring-boot:repackage` 导致 `java -jar` 失败 → 已补充完整两步构建命令。
  5. `PRODUCT.md:30` 失效锚点 `docs/operations.md#windows-x64-桌面试装` → 已修复为 `#windows-x64-桌面版与试装`。
  6. `docs/operations.md:381` 将 37 个迁移脚本（8 公共 + 29 PostgreSQL 方言）误写为“29 个” → 已修正（另注：`EmbeddedPostgresManager.java:49` JavaDoc 存在同一笔误，本次未动 Java 源码，记作后续建议）。
  7. `docs/application-custom-reference.yml` 6 处与 `application.yml` / `PlatformSettingsService` / `HttpToolExampleProperties` 漂移 → 已全部对齐。
  8. `cm-agent-core/README.md` 与 `cm-agent-agentscope-adapter/README.md` 严重过时的类/仓储/测试硬编码计数及错误枚举 → 已去硬编码并同步至最新源码。
  9. `docs/release-notes.md:473` 暴露本机盘符路径 `F:\java\cm-jl` → 已脱敏为 `<本地测试项目目录>`，顶部补齐 2026-12-01 至 2026-12-10 重大未发布条目。

## 3. 验证命令与结果

### 已执行验证

1. **后端文档契约与配置元数据完整性测试（JDK 21.0.11 / Maven 3.9.4）**：
   - 命令：`mvn -pl cm-agent-server "-Dtest=DynamicToolDocumentationContractTest,ConfigurationMetadataCompletenessTest" "-Dsurefire.failIfNoSpecifiedTests=false" test`
   - 结果：退出码 `0`，`BUILD SUCCESS`；`ConfigurationMetadataCompletenessTest` 2/2 通过，`DynamicToolDocumentationContractTest` 1/1 通过，合计 **3/3 通过，0 失败**。
2. **前端单元测试（含 `README.md` 与 `docs/release-notes.md` 断言）**：
   - 命令：`node --test cm-agent-console/src/test/js/console-core.test.cjs`
   - 结果：退出码 `0`，**75/75 全部通过**（耗时约 `205ms`）。
3. **全仓活跃与新增文档相对链接及标题锚点校验**：
   - 范围：全部 22 份活跃文档 + `docs/superpowers/README.md` + 2026-12-11 两组工作包共 **35 个文件、604 条本地链接**。
   - 结果：初轮发现 `docs/README.md` 中 1 处含 `+` 号标题锚点跨渲染器歧义，修正为指向稳定标题后复跑 **604/604 全部有效，0 失败**。
4. **MkDocs 站点导航覆盖与 JSON/YAML 语法校验**：
   - `docs/` 下全部 14 份非 `superpowers` 活文档在 `mkdocs.yml` `nav` 覆盖率：**14/14（0 遗漏）**。
   - `docs/design/console-v3/.impeccable/design.json` JSON 解析校验：`VALID`。
   - `docs/application-custom-reference.yml` 与 `mkdocs.yml` 基本结构/敏感信息复查：通过（未读取 `.env`，无真实凭据泄露，ADR 与历史工作包正文均未改动）。

### 未执行验证与原因

- 未执行全量 `mvn test`、Rocky Linux 容器集成测试（JDBC / Flyway / Testcontainers / Docker 沙箱）：本次仅优化文档与参考模板，未修改任何 Java 业务源码、运行期 `application*.yml` 或数据库迁移 SQL。
- 未执行 `mkdocs build --strict`：本机未安装 `mkdocs` CLI；已通过脚本全量校验站内相对链接、标题锚点与 `mkdocs.yml` 导航覆盖。

## 4. 遗留问题与归档结论

- **遗留说明（不在本次文档范围的源码小项）**：
  - `cm-agent-server/src/main/java/com/cmagent/server/desktop/EmbeddedPostgresManager.java` 第 49 行注释仍写“29 个 PostgreSQL Flyway 迁移”，建议下次修改 Java 代码时顺手修正为 37 个（8 公共 + 29 方言）。
  - `cm-agent-server/src/main/resources/application.yml` 第 201/206/496 行注释中的 V3 热改范围/单位（`5s～300s`/`1s～180s`/按天配置）与 `PlatformSettingsService` 实际实现（`1s～600s`/`1s～300s`/按分钟）存在轻微注释差异，本次已先在 `docs/application-custom-reference.yml` 与 `docs/configuration.md` 修正，建议后续改动后端配置资源时顺手对齐。
  - `docs/operations.md` 既有提示的 `SkillArtifactProtocol.read` 异常日志缺少关联编号问题仍属待修代码实现差异，文档继续保留告警。
- **核定日期**：2026-12-11
- **归档结论**：已归档（逻辑归档，不代表已提交或已发布）
- **责任范围**：全项目其余活跃文档的系统分析、重构优化、工作包建档与全量契约/链接验证（`T0`–`T6`）。
- **完成依据**：`T0`–`T6` 全部完成，自动化契约测试、全仓链接/锚点与导航覆盖全部零失败，无未移交事项。
- **验收与证据限制**：已覆盖后端文档/元数据契约单测、前端单测与 35 文件链接/锚点校验；未运行全量 Maven、MkDocs CLI 构建及 Rocky 容器集成测试。
- **后继入口**：无移交。

## 5. 关联文档

- [待办清单](../checklists/2026-12-11-project-docs-optimization-checklist.md)
- [设计说明](../specs/2026-12-11-project-docs-optimization-design.md)
- [实施计划](../plans/2026-12-11-project-docs-optimization.md)
- [执行提示词](../prompts/2026-12-11-project-docs-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-project-docs-optimization-implementation-design.md)
