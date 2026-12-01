# V3 系统配置页面（一期）执行提示词

- 需求日期：2026-12-01
- 主题：`v3-system-settings-page`
- 修订号：`R0`
- 工作模式：`mode=default`
- 关联文档：
  - [待办清单](../checklists/2026-12-01-v3-system-settings-page-checklist.md)
  - [设计](../specs/2026-12-01-v3-system-settings-page-design.md)
  - [计划](../plans/2026-12-01-v3-system-settings-page.md)
  - [实现说明](../implementation/2026-12-01-v3-system-settings-page-implementation-design.md)
  - [进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)

```text
仓库路径：f:\java\cm-agent
当前工作模式：mode=default（依据既有仓库规范与已确认决定 D1–D4 自主推进工程细节，不主动停下咨询普通实现细节；遇外部环境阻塞如实记录于账本）。
参考基线与契约：
- 仓库总规范：f:\java\cm-agent\AGENTS.md
- 待办清单：f:\java\cm-agent\docs\superpowers\checklists\2026-12-01-v3-system-settings-page-checklist.md
- 设计说明：f:\java\cm-agent\docs\superpowers\specs\2026-12-01-v3-system-settings-page-design.md
- 实施计划：f:\java\cm-agent\docs\superpowers\plans\2026-12-01-v3-system-settings-page.md
- 实现说明：f:\java\cm-agent\docs\superpowers\implementation\2026-12-01-v3-system-settings-page-implementation-design.md
- 进度账本（状态与证据唯一入口）：f:\java\cm-agent\docs\superpowers\progress\2026-12-01-v3-system-settings-page-ledger.md

本次任务范围（T0–T6）：
1. 按 D1–D4 落实 CM Agent 默认 V3 控制台「系统配置」一期能力：白名单热生效运行策略在线编辑与恢复默认 + 基础设施/部署期开关/安全密钥脱敏只读诊断 + 执行模式只读排空诊断卡片。
2. 权限与安全边界：新增独立平台级权限 settings:read / settings:write；生产由外部身份系统分配，仅非严格 profile 的 bootstrap admin 可通过显式白名单配置可选附带（默认空，不破坏 AuthControllerTest）；所有写入复核硬上限、交叉约束与 ProfileSafetyValidator 生产禁令，强制经 AuditAppender 写入严格审计，审计失败返回 503 且回滚不污染内存；绝不回显或记录任何密钥、密码、完整 JDBC URL 或宿主绝对路径。
3. 持久化与热生效：新增 V36 双数据库（PostgreSQL 16 + MySQL 8.4）Flyway 迁移，表和每列均附非空中文原生注释；提供 JDBC 与 memory 双仓储；改造 AgentScopeRuntimeAdapter、RepositoryAgentStateStore、SkillPackageParser、ModelCatalogDiscoveryService 等构造期固化点并确保热生效字段跨线程可见，且在途 Run 冻结启动时参数快照。
4. V3 前端：仅在 /console/v3/ 新增 settings.html、system-settings.js、system-settings.css 与全部 V3 页面侧栏入口，V1/V2 保持不变；前端禁用 .innerHTML、localStorage、sessionStorage，遵循 V3 中性极简设计规范与原生 dialog 焦点隔离。
5. 保护工作区已有未提交的本地 YAML 配置（application.yml、application-local.yml、application-mysql.yml），不得覆盖或打印其敏感值。

验证与交付要求：
- 本机执行 Maven 时必须显式使用 JDK 21（如 F:\java21），并运行 Node 前端测试（node --test）。
- 涉及 Flyway / Testcontainers 的双库集成测试须按 AGENTS.md 在 ssh rocky 的 maven:3.9.9-eclipse-temurin-21 容器中执行；若因远程环境、Git 未推送同步或其他外部阻塞无法执行，必须如实记录确切原因与未执行范围。
- 仅在进度账本记录任务实时状态、命令输出、验证证据、阻塞与提交状态；同步更新实现说明与相关生产文档（docs/configuration.md、README.md、docs/release-notes.md）。
- 未获用户额外指示前，不执行 git commit、git push 或外部部署操作。
```

> 说明：本文件为执行输入快照；当前执行进度与实际验证结论请统一查阅[进度账本](../progress/2026-12-01-v3-system-settings-page-ledger.md)。
