# GitHub Actions 双端客户端产物构建与 Release 实现说明

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R2`（2026-12-11）
- 工作模式：`mode=default`
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)

## 1. 实际产出文件与关键实现

1. **新增工作流 [`.github/workflows/client-release.yml`](../../../.github/workflows/client-release.yml)**：
   - **触发条件**：`push.tags: ["v*"]` 与 `workflow_dispatch`（参数：`include_postgres` 默认 `true`、`artifact_version`、`postgres_version` 默认 `16.16-3`、`postgres_sha256` 默认 `aef2668e9caf7cb7106335b57b098cb400afe9796912a28f9404de0f5d075ac1`）。
   - **权限与并发**：顶层固定 `contents: read`，仅 `release` Job 声明 `contents: write`；并发按工作流和引用隔离，非 Tag 运行启用 `cancel-in-progress`，Tag 发布禁止并发取消。
   - **版本解析**：优先使用手动传入且匹配 `^[A-Za-z0-9._-]+$` 的 `artifact_version`；其次使用 Tag 名（`GITHUB_REF_NAME`）；否则统一生成 `dev-run<run_number>-<7位short_sha>`，保证并行双 Job 版本号一致。
   - **本机客户端 Job（`build-local-client`）**：在 `ubuntu-latest` 配置 JDK 21 与 Maven 缓存，执行 `mvn -B -pl cm-agent-local-client -am test package`，校验唯一 `-all.jar` 的 `META-INF/MANIFEST.MF` 包含 `Main-Class: com.cmagent.localclient.LocalClientApplication`，生成 `.sha256` 后上传 Artifact（保留 30 天）。
   - **Windows 桌面端 Job（`build-desktop-windows`）**：在 `windows-latest` 配置 JDK 21 与 Node 20，依次执行 `mvn -B -pl cm-agent-server -am -DskipTests install`、`mvn -B -pl cm-agent-server -DskipTests package spring-boot:repackage`、`npm ci`（`cm-agent-desktop`），在启用 `include_postgres` 时按版本+哈希键缓存并校验 EDB PostgreSQL 16 二进制包 SHA-256，调用 `scripts/package-windows-desktop.ps1` 构建并核查必需文件（`CM Agent.exe`、`resources/app/main.js`、`resources/backend/runtime/bin/java.exe`、`resources/backend/cm-agent-server.jar` 及 PG `bin/*.exe`），优先使用 `7z` 压缩为 `cm-agent-desktop-<version>-win-x64-standalone.zip`（或 `*-external-db.zip`），输出无 BOM UTF-8 + LF `.sha256` 后上传 Artifact（保留 30 天）。
   - **发布 Job（`release`）**：仅在 `refs/tags/v*` 执行，汇总双端 Artifact 后运行 `sha256sum -c SHA256SUMS.txt` 校验，生成包含使用与 SmartScreen 提示的中文说明，通过 `gh release view` 实现幂等创建或覆盖上传附件（含 `-` 的 Tag 附加 `--prerelease`）。
2. **文档更新**：
   - [`docs/operations.md`](../../operations.md#github-actions-客户端产物构建与发布)：补充工作流触发方式、参数约束、双端产物说明及 SmartScreen 校验提示。
   - [`docs/release-notes.md`](../../release-notes.md)：顶部补充 2026-12-11 未发布变更条目。
   - [`docs/superpowers/README.md`](../README.md)：在 `2026-11-13 之后的工作包` 补充本主题入口。
3. **R1 修复改动（`T3`）**：
   - [`ClientProjectChangeOperationsTest.java`](../../../cm-agent-local-client/src/test/java/com/cmagent/localclient/ClientProjectChangeOperationsTest.java)：类级添加 `@EnabledOnOs(OS.WINDOWS)`。
   - [`ClientProjectCommandOperationsTest.java`](../../../cm-agent-local-client/src/test/java/com/cmagent/localclient/ClientProjectCommandOperationsTest.java)：类级添加 `@EnabledOnOs(OS.WINDOWS)`。
   - [`ClientProjectRootStoreTest.java`](../../../cm-agent-local-client/src/test/java/com/cmagent/localclient/ClientProjectRootStoreTest.java)：为 5 个依赖 `register` 的测试方法添加 `@EnabledOnOs(OS.WINDOWS)`，保留 3 个平台无关方法全平台运行，并新增 `@DisabledOnOs(OS.WINDOWS)` 方法 `非Windows平台登记本机项目目录显式拒绝`。
   - [`.github/workflows/client-release.yml`](../../../.github/workflows/client-release.yml)：全部 6 类官方 Action（9 处引用）升级至原生 Node 24 主版本（`checkout@v7`、`setup-java@v6`、`setup-node@v7`、`cache@v6`、`upload-artifact@v7`、`download-artifact@v8`）。
4. **R2 修复改动（`T4`）**：
   - [`.github/workflows/client-release.yml`](../../../.github/workflows/client-release.yml) 中 `release` Job：开头增加 `actions/checkout@v7`（`fetch-depth: 1`），`幂等创建或更新 GitHub Release` 步骤注入 `GH_REPO: ${{ github.repository }}` 并为 `gh release view/upload/create` 显式传入 `--repo "${REPO}"`、`--verify-tag`（采用 `CREATE_ARGS` 数组参数化）。

## 2. 与原设计的差异说明

- 无重大结构偏离。实施过程中细化了未指定版本号时的跨 Job 一致性方案（采用 `dev-run<run_number>-<short_sha>`），并在 PowerShell 生成 `.sha256` 文件时显式采用无 BOM UTF-8 与 LF 换行符，消除跨平台 `sha256sum -c` 兼容隐患。

## 3. 关联文档

- [待办清单](../checklists/2026-12-11-github-client-artifacts-workflow-checklist.md)
- [设计](../specs/2026-12-11-github-client-artifacts-workflow-design.md)
- [实施计划](../plans/2026-12-11-github-client-artifacts-workflow.md)
- [执行提示词](../prompts/2026-12-11-github-client-artifacts-workflow-prompt.md)
- [进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)
