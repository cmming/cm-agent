# V3 下线独立项目管理页（方案 A）执行提示词

- 日期：2026-12-01
- 主题：`v3-retire-projects-page`
- 当前修订：`R0`
- 工作模式：`mode=default`
- 关联产物：[待办清单](../checklists/2026-12-01-v3-retire-projects-page-checklist.md) · [设计](../specs/2026-12-01-v3-retire-projects-page-design.md) · [计划](../plans/2026-12-01-v3-retire-projects-page.md) · [实现说明](../implementation/2026-12-01-v3-retire-projects-page-implementation-design.md) · [进度账本](../progress/2026-12-01-v3-retire-projects-page-ledger.md)

> 说明：本文件保存修订 `R0` 的可执行提示词输入；生成本文件本身不构成再次执行、提交、推送或部署授权。

```text
仓库：f:\java\cm-agent
需求：V3 下线独立项目管理页（方案 A，全量迁移原 V3 projects.html 的 6 项独有能力并安全收敛旧书签）
清单：docs/superpowers/checklists/2026-12-01-v3-retire-projects-page-checklist.md
设计：docs/superpowers/specs/2026-12-01-v3-retire-projects-page-design.md
计划：docs/superpowers/plans/2026-12-01-v3-retire-projects-page.md
实现说明：docs/superpowers/implementation/2026-12-01-v3-retire-projects-page-implementation-design.md
进度账本：docs/superpowers/progress/2026-12-01-v3-retire-projects-page-ledger.md
任务范围：T1–T7（修订 R0）
工作模式：mode=default（默认自主作出合理工程决策并记录假设与依据，不逐步征询确认；如用户后续显式切换为 mode=interactive，则对未决事项提供选项并等待明确答复后再定稿）

请严格遵守以下约束与执行要求：
1. 语言与注释规范：遵循仓库 AGENTS.md，新增/修改的中文注释、JavaDoc 与文档使用简体中文，命中触发清单（如 record 组件语义、安全与多租户边界、框架隐式行为、异常与防重策略）必须同步补齐注释。
2. 安全与兼容边界：
   - 保留 V1/V2 控制台页面及资产完整兼容，不修改既有 Flyway 迁移，不引入新数据库表。
   - /console/v3/projects 与 /console/v3/projects.html 的 302 兼容跳转仅放行标准 UUID 格式的 projectId/clientProjectId，丢弃非法值以防止开放重定向或响应头注入。
   - RunController 返回的 projectContext 必须校验 project:read 权限及当前主体 tenantId/ownerId 一致性，并保留 RunDetailResponse 原有构造器兼容。
   - 不覆盖、不回滚工作树中既有的无关修改（含本地 application*.yml 及前期未提交工作包改动）；严禁在代码、日志、测试断言或文档中写入任何真实凭据或密钥。
3. 按依赖顺序推进 T1–T7：
   - 先完成后端路由跳转与 RunController 项目上下文；
   - 再完成侧栏项目治理与多来源项目登记、工作台正文脱敏搜索与页内管理收口、可复用受控项目操作面板（工作台运行记录 Tab + runs.html）以及工具页固定项目工具目录登记；
   - 删除 console/v3/projects.html 并同步更新全部 10 个 V3 页面壳层、defer 脚本清单与缓存版本号；
   - 同步更新 DESIGN.md、docs/superpowers/README.md 与六份工作包文档。
4. 状态源与验证要求：
   - 仅将实时任务状态、实际验证命令、测试输出、阻塞项与提交状态回写至进度账本，不在其余五份文档中复制状态表或测试结论。
   - 使用 Node 运行全量控制台前端单测（node --test cm-agent-console/src/test/js/*.test.cjs），并使用 JDK 21 运行 cm-agent-console 及 cm-agent-server 受影响控制器测试。
   - 如涉及 Docker/Testcontainers/数据库集成测试，严禁在本机 Docker Desktop 运行；若未在 ssh rocky 虚拟机容器环境验证，须在账本与最终回复中明确说明未执行范围及原因。
5. 未获用户明确指令前，不执行 git commit、git push 或远端部署。
6. 最终回复遵循仓库 AGENTS.md 的五段结构（变更摘要、验证命令与结果、影响范围、风险与注意事项、后续建议），提供所有涉及文件的可点击链接与交付快捷入口。
```
