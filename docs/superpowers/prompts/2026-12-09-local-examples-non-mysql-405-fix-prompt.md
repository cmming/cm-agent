# 非 MySQL 环境 `/api/tools/local-examples` 405 修复执行提示词

- 需求日期：2026-12-09
- 主题：`local-examples-non-mysql-405-fix`
- 修订号：`R0`
- 工作模式：`mode=default`
- 说明：本文件仅保存 `R0` 修订的完整执行输入；生成或阅读本提示词不代表自动执行实施、提交、推送或部署操作。当前实时状态与测试证据见[进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)。
- 关联文档：
  - [待办清单](../checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md)
  - [设计](../specs/2026-12-09-local-examples-non-mysql-405-fix-design.md)
  - [计划](../plans/2026-12-09-local-examples-non-mysql-405-fix.md)
  - [实现说明](../implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md)
  - [进度账本](../progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md)

```text
仓库：f:/java/cm-agent
需求：修复桌面客户端及所有非 mysql+jdbc 环境下工具治理页访问 GET /api/tools/local-examples 返回 405 Method Not Allowed 的路由缺陷。
工作模式：mode=default（依据当前证据自主取舍并记录假设，不主动逐步征询确认；遇外部环境阻塞如实记录）。
工作包文档：
- 清单：docs/superpowers/checklists/2026-12-09-local-examples-non-mysql-405-fix-checklist.md
- 设计：docs/superpowers/specs/2026-12-09-local-examples-non-mysql-405-fix-design.md
- 计划：docs/superpowers/plans/2026-12-09-local-examples-non-mysql-405-fix.md
- 实现说明：docs/superpowers/implementation/2026-12-09-local-examples-non-mysql-405-fix-implementation-design.md
- 进度账本：docs/superpowers/progress/2026-12-09-local-examples-non-mysql-405-fix-ledger.md

请严格遵守仓库 AGENTS.md 规范，按 T0 → T1 → T2 顺序执行：
1. 保持 MysqlLocalExampleService 与 MysqlLocalExampleRegistrationConfiguration 的非生产 mysql+jdbc 条件边界不变，绝不在非 MySQL 或生产类 profile 注册内置示例执行器或开放安装。
2. 使 LocalToolExampleController 常驻装配并通过 ObjectProvider<MysqlLocalExampleService> 判断服务可用性：认证与 tool:read / tool:grant 权限校验及拒绝审计必须先于可用性判断；服务不可用时 GET 返回 200 空数组，POST 返回 404。
3. 补齐单元测试、条件装配测试（含 local、mysql+memory 及生产类 profile）与完整 MVC（含 ToolController）回归测试；使用 JDK 21 执行验证，若工作区存在用户未提交的本地调试 application*.yml，保持原文件不动并在测试时隔离干净 HEAD 配置。
4. 将全部实时状态、命令结果、验证证据、遗留限制与提交状态只写入进度账本，不在其他五份文档复制状态表；禁止泄露密钥或凭据，未经用户明确授权不执行提交、推送或覆写既有桌面安装包。
```
