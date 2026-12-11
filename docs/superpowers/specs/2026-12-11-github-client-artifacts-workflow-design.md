# GitHub Actions 双端客户端产物构建与 Release 设计

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R2`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：`e8b19eb`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)

## 1. 背景与目标

仓库目前仅有一个 GitHub Actions 工作流（`.github/workflows/docs.yml`），尚未提供针对两类客户端（跨平台本机客户端 `cm-agent-local-client` 与 Windows 离线单机桌面壳 `cm-agent-desktop`）的自动化 CI 产物构建与发布流程。

本次设计目标是落地 `.github/workflows/client-release.yml`：
1. 同时构建 `cm-agent-local-client` 可执行 Fat JAR 与 `cm-agent-desktop` Windows x64 桌面端压缩包（默认内嵌 PostgreSQL 16）。
2. 支持 **手动触发（`workflow_dispatch`，生成 30 天保留期的 Artifacts）** 与 **推送 `v*` 标签（自动汇总并创建/更新 GitHub Release）**。
3. 保证版本号一致性、构建命令正确性、外部依赖校验（SHA-256）以及配置隔离。

## 2. 方案设计与关键决策

| 决策编号 | 决定事项 | 依据与取舍 | 影响 |
|---|---|---|---|
| D1 | 拆分 3 个 Job：`build-local-client` (`ubuntu-latest`)、`build-desktop-windows` (`windows-latest`)、`release` (`ubuntu-latest`) | `cm-agent-local-client` 为纯 Java 21 模块，在 Linux Runner 构建速度快；`scripts/package-windows-desktop.ps1` 强制检查 Windows x64 且需 `jlink.exe`、Windows Electron 与 PG 16 Windows 二进制，必须在 `windows-latest` 执行；`release` 汇总两者产物并生成统一 `SHA256SUMS.txt` | 兼顾构建效率与平台约束，避免把全部步骤塞入 Windows Runner |
| D2 | 手动触发未填 `artifact_version` 时采用确定性版本 `dev-run<github.run_number>-<7位short_sha>` | 并行 Job 若各自拼接 UTC 日期，跨 UTC 午夜会导致两个产物版本号不一致；基于 `github.run_number` 与 `github.sha` 可保证两 Job 完全一致 | 手动触发 Artifact 命名稳定、可追溯 |
| D3 | 服务端 JAR 采用两步构建：`mvn -B -pl cm-agent-server -am -DskipTests install` 后接 `mvn -B -pl cm-agent-server -DskipTests package spring-boot:repackage` | 仓库历史与 `docs/operations.md` 明确指出 `-am` 与 `spring-boot:repackage` 合用会让未配置 boot repackage 的依赖模块报错；且 `cm-agent-server/pom.xml` 未绑定默认 `repackage` 执行阶段 | 避免 CI 打包阶段因模块插件配置差异失败 |
| D4 | 默认内嵌 EDB PostgreSQL `16.16-3` Windows x64 二进制压缩包并强制校验 SHA-256 | 实测 `https://get.enterprisedb.com/postgresql/postgresql-16.16-3-windows-x64-binaries.zip` 可达，本地压缩包 SHA-256 为 `aef2668e9caf7cb7106335b57b098cb400afe9796912a28f9404de0f5d075ac1`；工作流命中 `actions/cache` 后仍重新校验 SHA-256，防止缓存污染或上游文件篡改 | 确保离线单机包完整性与可重复性；用户更换 `postgres_version` 时须同步传新 `postgres_sha256` |
| D5 | Windows 端输出无 BOM UTF-8 + LF 的 `.sha256` 文件，`release` Job 合并后执行 `sha256sum -c SHA256SUMS.txt` | PowerShell 默认 `Out-File` 可能写入 UTF-8 BOM 或 CRLF，导致 Linux `sha256sum -c` 校验失败 | 跨 OS 校验稳定通过 |
| D6 | 最小权限模型：工作流顶层 `contents: read`，仅 `release` Job 声明 `contents: write`，且支持 `gh release view` 幂等判断 | 遵循最小权限；若同一 Tag 重跑 CI，可安全 `--clobber` 覆盖上传附件而不会因 Release 已存在报错 | 提高 Tag 发布重试鲁棒性 |
| D7 | 为依赖 `ClientProjectRootStore#register` 的 Windows 专属测试补充 `@EnabledOnOs(OS.WINDOWS)`，并在 `ClientProjectRootStoreTest` 新增 `@DisabledOnOs(OS.WINDOWS)` 反向拒绝契约测试 | GitHub Actions Run `48726725699` 实测 `ubuntu-latest` 上 13 处失败均源于 `ClientProjectRootStore#register` 抛出的“首版只支持 Windows 本机项目目录”；不放松产品边界，只在测试层对齐平台契约 | Linux Runner 不再执行 Windows 专属目录测试，同时验证非 Windows 显式拒绝语义 |
| D8 | 将工作流中的官方 Action 统一升级至原生 `node24` 主版本（`checkout@v7`、`setup-java@v6`、`setup-node@v7`、`cache@v6`、`upload-artifact@v7`、`download-artifact@v8`） | Run `48726725699` 触发 Node 20 与 `setup-java@v4` 弃用告警；已通过 `gh api` 核实上述主版本均使用 `node24` 且保持输入兼容 | 消除运行期弃用警告，提升工作流长期兼容性 |
| D9 | 为 `release` Job 补充轻量仓库检出（`actions/checkout@v7`，`fetch-depth: 1`）并显式传递 `GH_REPO`、`--repo` 与 `--verify-tag` | Run `48730188449`（Tag `v0.1.0-rc.1`）实测 `gh release create` 因工作目录无 `.git` 且未指定 `--repo` 报 `fatal: not a git repository` | 确保无本地构建上下文的独立 `release` Job 稳定创建或更新 GitHub Release |

## 3. 修订差异（2026-12-11）

| 差异编号 | 类别 | 调整前后 | 来源/依据 | 影响范围 |
|---|---|---|---|---|
| R1-1 | 新增 | 在 `R0` 仅含工作流与文档的基础上，补充修复 `cm-agent-local-client` 三个测试类的平台条件与非 Windows 拒绝测试 | GitHub Actions Run `48726725699` 实测失败日志（1 Failure + 12 Errors） | `T3`、3 个测试文件 |
| R1-2 | 调整 | 将 `.github/workflows/client-release.yml` 中的 `@v4` Action 升级至原生 Node 24 最新主版本 | GitHub Actions Run `48726725699` Annotations 告警及 `gh api` 实测 | `T3`、工作流 YAML |
| R2-1 | 修复 | 为 `release` Job 增加 `actions/checkout@v7`（`fetch-depth: 1`）并在 `gh release` 调用中显式传递 `--repo`、`GH_REPO` 与 `--verify-tag`（数组参数化） | GitHub Actions Run `48730188449` 失败日志（`failed to run git: fatal: not a git repository`） | `T4`、`.github/workflows/client-release.yml` |

## 3. 安全与配置边界

- **本地配置隔离**：`scripts/package-windows-desktop.ps1` 会剥离 JAR 中的 `application*.properties/yaml/yml` 与 `.env*`，且 GitHub Runner 工作区干净无本地 `.env`。
- **代码签名边界**：当前 `CM Agent.exe` 不含商业代码签名证书，将在 Release 说明与运维文档中提示用户先核对 `SHA256SUMS.txt`。
- **并发策略**：同一分支/引用上的手动触发允许 `cancel-in-progress: true`，但 `refs/tags/` 触发禁用取消并发，防止发版被误中断。

## 4. 验收标准

1. `.github/workflows/client-release.yml` 通过 YAML 语法及三 Job 结构校验。
2. `cm-agent-local-client` 在本地 JDK 21 + Maven 3.9+ 下可通过 `mvn -B -pl cm-agent-local-client -am test package` 并产出含 `Main-Class: com.cmagent.localclient.LocalClientApplication` 的 `-all.jar`。
3. `docs/operations.md`、`docs/release-notes.md` 与六份工作包文档相互链接有效，且所有产物无敏感信息、无临时生成物入库。
4. 远程 GitHub Actions（`workflow_dispatch` 与 `v*` Tag）实际跑通列为推送后的外部验收项，记录在账本中。

## 5. 关联文档

- [待办清单](../checklists/2026-12-11-github-client-artifacts-workflow-checklist.md)
- [实施计划](../plans/2026-12-11-github-client-artifacts-workflow.md)
- [执行提示词](../prompts/2026-12-11-github-client-artifacts-workflow-prompt.md)
- [实现说明](../implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md)
- [进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)
