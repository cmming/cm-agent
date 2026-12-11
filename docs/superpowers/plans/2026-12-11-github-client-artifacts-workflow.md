# GitHub Actions 双端客户端产物构建与 Release 计划

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R2`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：`e8b19eb`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)

## 1. 实施顺序与步骤

### 阶段 1：新增工作流文件（对应 `T0`）
- 目标文件：`.github/workflows/client-release.yml`
- 操作内容：
  1. 定义 `push.tags: ["v*"]` 与 `workflow_dispatch`（含 `include_postgres` 默认 `true`、`artifact_version`、`postgres_version` 默认 `16.16-3`、`postgres_sha256`）触发规则。
  2. 配置 `build-local-client`（`ubuntu-latest`）：JDK 21 + Maven 缓存、版本解析、执行 `mvn -B -pl cm-agent-local-client -am test package`、`MANIFEST.MF` 校验、`sha256sum` 生成、Artifact 上传（保留 30 天）。
  3. 配置 `build-desktop-windows`（`windows-latest`）：JDK 21 + Node 20、参数校验、两步 Maven 构建与重封装、`npm ci`、EDB PostgreSQL 16 缓存/下载/SHA-256 强制校验、调用 `./scripts/package-windows-desktop.ps1`、必需文件断言、压缩及无 BOM LF `.sha256` 生成、Artifact 上传（保留 30 天）。
  4. 配置 `release`（`ubuntu-latest`，仅 `refs/tags/v*`）：汇聚双端产物、校验 `SHA256SUMS.txt`、生成中文说明、`gh release` 幂等创建/更新（带 `-` 的 Tag 标记为 `--prerelease`）。

### 阶段 2：同步运维与发布文档（对应 `T1`）
- 目标文件：`docs/operations.md`、`docs/release-notes.md`
- 操作内容：
  1. 在 `docs/operations.md` 的 `## Windows x64 桌面版与试装` 末尾新增 `### GitHub Actions 客户端产物构建与发布`。
  2. 在 `docs/release-notes.md` 顶部新增 `## 2026-12-11（未发布）：GitHub Actions 双端客户端产物构建与自动 Release` 条目，并链接到本次账本。

### 阶段 3：工作包文档与本地验证（对应 `T2`）
- 目标文件：`docs/superpowers/**` 六份文档及 `docs/superpowers/README.md`
- 验证方法：
  1. YAML 解析与结构校验（检查 `jobs`、`on`、关键字段合法性）。
  2. 执行 `java -version`、`mvn -v`、`mvn -B -pl cm-agent-local-client -am test package`，并核对产出 Fat JAR 的 `MANIFEST.MF`。
  3. 若本机可用则执行 `mkdocs build --strict`，不可用时使用脚本验证新增/修改文档的相对链接有效性，并在账本如实记录环境限制。
  4. 检查 `git status --short`，确保不把构建目录或敏感信息纳入待提交范围。

### 阶段 4：修复 Linux CI 平台测试条件与升级工作流 Action（对应 `T3`，修订 `R1`）
- 目标文件：`cm-agent-local-client/src/test/java/com/cmagent/localclient/ClientProjectChangeOperationsTest.java`、`ClientProjectCommandOperationsTest.java`、`ClientProjectRootStoreTest.java`、`.github/workflows/client-release.yml`
- 操作内容：
  1. 为 `ClientProjectChangeOperationsTest`、`ClientProjectCommandOperationsTest`（类级）及 `ClientProjectRootStoreTest` 中 5 个依赖 `register` 的方法添加 `@EnabledOnOs(OS.WINDOWS)`，并在 `ClientProjectRootStoreTest` 新增 `@DisabledOnOs(OS.WINDOWS)` 反向拒绝契约测试。
  2. 将 `.github/workflows/client-release.yml` 中 6 个官方 Action 升级至原生 Node 24 主版本（`checkout@v7`、`setup-java@v6`、`setup-node@v7`、`cache@v6`、`upload-artifact@v7`、`download-artifact@v8`）。
- 验证方法：PyYAML 结构与无 `@v4` 残留检查；Windows JDK 21 下定向运行 3 个测试类及 `cm-agent-local-client` Fat JAR 打包；相对 Markdown 链接校验。

### 阶段 5：修复 `release` Job 仓库上下文缺失（对应 `T4`，修订 `R2`）
- 目标文件：`.github/workflows/client-release.yml`
- 操作内容：
  1. 在 `release` Job 的 `steps` 开头增加 `actions/checkout@v7`（`fetch-depth: 1`）。
  2. 在 `幂等创建或更新 GitHub Release` 步骤中补充 `GH_REPO: ${{ github.repository }}`、为 `gh release view/upload/create` 显式加 `--repo "${REPO}"`，并使用数组 `CREATE_ARGS` 组装 `--verify-tag` 与可选 `--prerelease`。
- 验证方法：PyYAML 校验 `release` Job 含 `checkout@v7`、`--repo` 与 `--verify-tag`；相对 Markdown 链接校验；`git status --short` 核查。

## 2. 关联文档

- [待办清单](../checklists/2026-12-11-github-client-artifacts-workflow-checklist.md)
- [设计](../specs/2026-12-11-github-client-artifacts-workflow-design.md)
- [执行提示词](../prompts/2026-12-11-github-client-artifacts-workflow-prompt.md)
- [实现说明](../implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md)
- [进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)
