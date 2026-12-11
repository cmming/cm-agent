# 全项目活跃文档分析与整体优化设计说明

- 日期：2026-12-11
- 主题：`project-docs-optimization`
- 当前修订：`R0`
- 工作模式：`mode=default`
- Git 基线：`1a7fee7`

> 本设计记录全仓活跃文档的系统性问题诊断、优化原则、方案决定与保护边界，不维护执行进度或测试结果；实时状态与验证证据见[进度账本](../progress/2026-12-11-project-docs-optimization-ledger.md)。

## 1. 背景与系统性诊断

在完成根 `README.md` 优化后，对仓库其余 19 份活跃文档与 `mkdocs.yml`、`docs/application-custom-reference.yml`、`docs/design/console-v3/.impeccable/design.json` 对照 `1a7fee7` 源码基线做了全量交叉审计，发现以下五大系统性隐患，直接影响后续项目演进和人机协作效率：

1. **多处 P0 硬错误（直接导致配置、构建或契约测试失败）**：
   - `docs/tool-development-guide.md:349-350`：`cm-agent.http-tools.secrets` 漏写 `<tenantId>|` 复合键前缀，按文档配置必致 `ExternalHttpToolSecretProvider` 解析失败；同文档 L621 将 MCP 锚点错指至过期工作树快照。
   - `docs/configuration.md:678-679` 环境变量少写复数 `S`（`CM_AGENT_LOCAL_PROJECT_*` 实为 `CM_AGENT_LOCAL_PROJECTS_*`）；L136 键名误写为 `cm-agent.approvals.expiry.*`（实为 `cm-agent.approval-expiry.{enabled,batch-size}`）；正文缺失 `"JSON Pointer"` 导致 `DynamicToolDocumentationContractTest` 契约失配。
   - `docs/deployment.md:22` 构建示例仅写 `mvn package` 缺少 `spring-boot:repackage`，直接 `java -jar` 将报 `no main manifest attribute`。
   - `PRODUCT.md:30` 存在全仓实测坏锚点 `docs/operations.md#windows-x64-桌面试装`。
   - `docs/operations.md:381` 将单方言 37 个 Flyway 迁移（8 公共 + 29 方言）误写为“29 个”。
   - `docs/application-custom-reference.yml` 附录三 `example.http-tool.*` 键名与 `HttpToolExampleProperties` 完全不符，且 5 处范围/默认值注释与 `application.yml` / `PlatformSettingsService` 漂移。
2. **V2 / V3 定位分裂与入口误导**：默认入口已切至 V3（且下线独立 `/console/v3/projects.html`、新增 `/console/v3/settings.html` 与双栏 `runs.html`），但根 `DESIGN.md`、`PRODUCT.md`、`docs/technical-architecture.md`、`docs/README.md`、`mkdocs.yml` 与多处生产文档仍将 V2 视作默认唯一入口。
3. **高腐化风险的“手写统计数字”与多处重复维护**：`cm-agent-core/README.md` 仍写 AgentScope 2.0.0、66 类型（实 205）、10 仓储（实 47 类型）、4 态 `RunStatus`（实 7 态）、小写 `MessageContentType` 与 16 测试类（实 44）；`cm-agent-agentscope-adapter/README.md` 第 12 节自相矛盾且测试表停留在 4 类（实 23）。
4. **近期重大架构演进未贯穿全链文档**：`1a7fee7` Profile 收敛与 `.env`、V37 工作区/导入硬上限放宽、`9220b1d` DataSize 单位支持与 `541bdc2` Windows 离线单机桌面版（Electron + 内嵌 PG 16）在多份核心文档中处于缺失或冲突状态；`docs/release-notes.md` 缺失 12 月多条重要变更且末尾暴露本机私有盘符路径。
5. **站点导航盲区与历史混写**：`mkdocs.yml` 漏挂 5 份核心活文档；`docs/operations.md` 混入 50 行个人开发机历史排查流水账；`docs/harness-module.md` 第 10–12 节历史冻结快照未与现行设计区分。

## 2. 优化目标与方案决定（`mode=default`）

| 编号 | 决定项 | 采用方案 | 依据与影响 |
| --- | --- | --- | --- |
| `D1` | 执行单点权威（SSOT）与去硬编码计数 | 模块 README 取消手写类/接口/测试总数，改为稳定的包职责与子域分组；Profile 与配置优先级统一锚定 `docs/configuration.md` 与 `docs/application-custom-reference.yml` | 彻底降低后续功能演进带来的文档腐化成本 |
| `D2` | 明确 V3 默认主视角并保护 V2 兼容基线 | 根 `DESIGN.md` 顶部明确定位为 V2 兼容控制台并互链 `docs/design/console-v3/DESIGN.md`；`PRODUCT.md`、`docs/README.md`、`mkdocs.yml` 与生产/架构文档统一以 V3 为主、标注 V2/V1 兼容边界 | 消除开发者与 AI 编码代理误用 V2 视觉/路由规范的风险 |
| `D3` | 严格保留历史锚点与自动化测试契约 | 清理 2026-11-17 过时工作树快照并更新所有活文档引用；保留 `configuration.md`/`operations.md`/`deployment.md`/`skill-sandbox-endpoints.md` 全部既有被引用锚点；在 `configuration.md` 补全 V7 移除历史 JSON Pointer 映射说明以同时恢复 `DynamicToolDocumentationContractTest` | 零破坏跨文档导航并保障后端/前端文档契约测试全绿 |
| `D4` | 严格区分活文档与历史冻结证据 | 不改写 `docs/adr/0001..0003` 与历史 `docs/superpowers/`；`docs/harness-module.md` 第 10–12 节标注历史冻结快照；`docs/operations.md` 保留通用时钟/排空规程并清理个人 IP/盘符流水账；`docs/release-notes.md` 保留原历史条目，顶部按日期倒序补齐 12 月未发布变更并对 L473 盘符脱敏 | 符合 ADR 0001 与 `AGENTS.md` 安全/历史追溯规则 |
| `D5` | 补齐 MkDocs 站点导航与验证防回归 | 将 5 份漏挂活文档纳入 `mkdocs.yml` 导航；在 `T6` 中增加全仓活跃文档链接/锚点及 `mkdocs.yml` 覆盖率脚本检查 | 防止未来新增活文档再次静默漏出在线文档站点 |

## 3. 验收标准

1. P0 硬错误全部消除（Secret 复合键、环境变量拼写、`approval-expiry` 键名、`spring-boot:repackage`、`PRODUCT.md` 坏锚点、37 个 Flyway 迁移数、附录三配置键、`DynamicToolDocumentationContractTest` 契约）。
2. 全仓活跃文档及新增工作包的站内相对链接与标题锚点 100% 有效；`mkdocs.yml` 覆盖全部核心非 `superpowers` 活文档。
3. 自动化测试通过：`node --test cm-agent-console/src/test/js/console-core.test.cjs` 与 `mvn -pl cm-agent-server -Dtest=DynamicToolDocumentationContractTest test`。
4. 全程未读取 `.env`、未写入真实凭据或私密盘符路径，不触碰 ADR 与历史工作包正文。

## 关联文档

- [待办清单](../checklists/2026-12-11-project-docs-optimization-checklist.md)
- [实施计划](../plans/2026-12-11-project-docs-optimization.md)
- [执行提示词](../prompts/2026-12-11-project-docs-optimization-prompt.md)
- [实现说明](../implementation/2026-12-11-project-docs-optimization-implementation-design.md)
- [进度账本（状态与证据唯一入口）](../progress/2026-12-11-project-docs-optimization-ledger.md)
