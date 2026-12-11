# GitHub Actions 双端客户端产物构建与 Release 执行提示词

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R2`（2026-12-11）
- 工作模式：`mode=default`
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)

> 以下代码块保存本需求修订 `R2` 的可执行输入；生成或读取本提示词本身不构成新的执行、提交、推送或发布授权。

```text
仓库路径：f:\java\cm-agent
任务主题：2026-12-11-github-client-artifacts-workflow（修订 R2）
工作模式：mode=default（默认自主取舍并记录假设与依据；无法自行验证的远程 CI 执行记录为未验证/外部依赖限制，不编造通过结论）。

需求与范围：
1. 在 `.github/workflows/client-release.yml` 落地客户端构建与发布工作流，同时覆盖：
   - 本机客户端 `cm-agent-local-client`（`ubuntu-latest` 构建 Fat JAR 并检验 `MANIFEST.MF` 主类入口）；
   - Windows 离线单机桌面端 `cm-agent-desktop`（`windows-latest` 两步构建 `cm-agent-server` 可执行 JAR、安装 Electron 依赖、默认内嵌经 SHA-256 校验的 EDB PostgreSQL 16.16-3 Windows x64 运行时，并调用 `scripts/package-windows-desktop.ps1` 打包压缩）。
2. 触发策略采用 `workflow_dispatch`（手动触发上传 30 天保留期 Artifacts）与 `push.tags: ["v*"]`（自动汇总校验 `SHA256SUMS.txt` 并幂等创建或更新 GitHub Release）。
3. 同步更新 `docs/operations.md`、`docs/release-notes.md` 与 `docs/superpowers/README.md`，按契约维护当前六份中文工作包文档。
4. （`R1` 新增 `T3`）修复 GitHub Actions Run `48726725699` 暴露的 `ubuntu-latest` 本机客户端测试平台条件问题（Windows 专属测试加 `@EnabledOnOs(OS.WINDOWS)` 并补 `@DisabledOnOs(OS.WINDOWS)` 显式拒绝契约测试），并将工作流 Action 升级至原生 Node 24 主版本。
5. （`R2` 新增 `T4`）修复标签发布 Run `48730188449` 中 `release` Job 因缺少仓库上下文报 `not a git repository` 的问题：增加轻量 `actions/checkout@v7` 并显式传递 `GH_REPO`、`--repo` 与 `--verify-tag`。

相关规范与约束：
- 严格遵守 `AGENTS.md` 与 `.agents/skills/requirement-workpack/references/artifact-contract.md`。
- 实时任务状态、实际命令结果、未运行原因、提交和发布状态仅写入 `docs/superpowers/progress/2026-12-11-github-client-artifacts-workflow-ledger.md`，其余五份文档不复制状态表。
- 禁止提交真实密钥、`.env`、`target/`、`dist/` 或 `output/` 临时产物；不得在未获用户明确指令时执行 `git commit`、`git push` 或打 Tag。
- 涉及 `cm-agent-server` 打包必须先 `mvn -B -pl cm-agent-server -am -DskipTests install` 再执行 `mvn -B -pl cm-agent-server -DskipTests package spring-boot:repackage`。

按清单任务 `T0` -> `T1` -> `T2` -> `T3` -> `T4` 顺序执行并校验：
- 清单：`docs/superpowers/checklists/2026-12-11-github-client-artifacts-workflow-checklist.md`
- 设计：`docs/superpowers/specs/2026-12-11-github-client-artifacts-workflow-design.md`
- 计划：`docs/superpowers/plans/2026-12-11-github-client-artifacts-workflow.md`
- 实现说明：`docs/superpowers/implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md`
- 进度账本：`docs/superpowers/progress/2026-12-11-github-client-artifacts-workflow-ledger.md`
```

## 关联文档

- [待办清单](../checklists/2026-12-11-github-client-artifacts-workflow-checklist.md)
- [设计](../specs/2026-12-11-github-client-artifacts-workflow-design.md)
- [实施计划](../plans/2026-12-11-github-client-artifacts-workflow.md)
- [实现说明](../implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md)
- [进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)
