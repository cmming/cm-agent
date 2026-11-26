# Console V3 前端专项优化执行提示词

- 日期：`2026-11-25`
- 主题：`console-v3-frontend-optimization`
- 修订：`R1`（修订日期：`2026-11-25`）
- 工作模式：`mode=default`

> 说明：本文件保存 `R1` 修订的执行输入；生成提示词本身不构成自动执行、提交、推送或部署授权。当前实时进度与验证证据唯一见[进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)。

```text
仓库：f:\java\cm-agent
需求：Console V3 前端专项优化（R1 第二轮视觉与令牌深度收敛；纯前端范围，后端与 V1/V2 保持零改动兼容，且严禁提交）
工作模式：mode=default（合理工程细节自主决策并记录假设，不逐步询问；外部无法验证的阻塞如实记录）
清单：docs/superpowers/checklists/2026-11-25-console-v3-frontend-optimization-checklist.md
设计：docs/superpowers/specs/2026-11-25-console-v3-frontend-optimization-design.md
计划：docs/superpowers/plans/2026-11-25-console-v3-frontend-optimization.md
实现说明：docs/superpowers/implementation/2026-11-25-console-v3-frontend-optimization-implementation-design.md
权威账本：docs/superpowers/progress/2026-11-25-console-v3-frontend-optimization-ledger.md
当前有效新增范围：T6 ~ T8（历史任务 T0 ~ T5 保持已完成基线，不重做）

规范与硬约束：
1. 遵守根目录 AGENTS.md：全部新增/修改注释、文档、测试说明使用简体中文；不覆盖无关脏文件；不向任何代码、测试或文档写入真实凭据。
2. 严禁修改任何后端 Java/SQL/Flyway 文件，严禁修改 V1 index.html、V1 assets/styles.css、V2 console/v2/*.html、V2 CSS 文件及 V2 DESIGN.md。
3. 安全与兼容契约：app.js、console-core.js、workspace.js、chat-workspace.js 禁止出现 .innerHTML、localStorage、sessionStorage；11 个 V3 HTML 必须保留一致的 14 个 defer 预载脚本顺序及所有 V2 共享业务控件 ID。
4. 按 T6 → T7 → T8 依赖顺序推进：
   - T6：清理 compatibility.css 中残留 V2 顶栏/头像/登录壳层死规则与海军蓝阴影，清零全部残留 V2 蓝灰/深海军蓝硬编码色值（仅保留语义绿/琥珀/红及 #fff），修复 #projectsPage 左栏固定高度导致的短视口“项目会话”裁切与列表挤压。
   - T7：在 workspace.css 中新增 --v3-focus 令牌并显式拦截 V1 styles.css 向 V3 渗漏的蓝底渐变/深蓝字色/海军蓝阴影（.user-actions、.stat-card、.nav-item.active、#runsPage、.tool-call、.chat-execution-step、.field-help code、.field-example pre）；统一 workspace.css、chat-workspace.css、project-file-preview.css 的语义色与 8px/10px 圆角体系；升级全部 11 个 V3 HTML 样式缓存版本（v=3.2.0/3.6.0/3.9.0/3.6.1）并同步 docs/design/console-v3/DESIGN.md 与 .impeccable/design.json。
   - T8：补充 R1 契约回归测试并完成本地全量验证与六件套 R1 同步。
5. 验证命令：
   - node --test cm-agent-console/src/test/js/*.test.cjs
   - $env:JAVA_HOME='F:\java21'; $env:PATH="F:\java21\bin;$env:PATH"; mvn -pl cm-agent-console test
   - .\.agents\skills\impeccable\scripts\impeccable.cmd detect --json cm-agent-console/src/main/resources/META-INF/resources/console/v3
   - git status --short
6. 交付边界：所有实时任务状态、验证命令结果、未验证限制与提交状态只写入权威账本，其余五份文档不复制状态表；本轮严禁执行 git commit / push / 部署操作。最终回复遵循 AGENTS.md 五段式交付格式。
```

## 关联文档

- [待办清单](../checklists/2026-11-25-console-v3-frontend-optimization-checklist.md)
- [设计说明](../specs/2026-11-25-console-v3-frontend-optimization-design.md)
- [实施计划](../plans/2026-11-25-console-v3-frontend-optimization.md)
- [实现说明](../implementation/2026-11-25-console-v3-frontend-optimization-implementation-design.md)
- [进度账本](../progress/2026-11-25-console-v3-frontend-optimization-ledger.md)
