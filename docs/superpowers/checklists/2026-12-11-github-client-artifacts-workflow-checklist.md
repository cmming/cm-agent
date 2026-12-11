# GitHub Actions 双端客户端产物构建与 Release 清单

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R2`（2026-12-11）
- 工作模式：`mode=default`
- 需求来源：用户明确确认“两者都要（`cm-agent-local-client` 与 `cm-agent-desktop`）”“默认内嵌 PostgreSQL 16，采用手动触发 + 打 `v*` 标签自动发 Release”。
- Git 基线：`e8b19eb`（分支 `master`）
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)

## 1. 范围与非目标

### 当前范围
1. 新增 `.github/workflows/client-release.yml`：
   - 触发方式：`workflow_dispatch`（手动触发）与 `push.tags: ["v*"]`（标签发布）。
   - `build-local-client`（`ubuntu-latest`）：执行 `mvn -B -pl cm-agent-local-client -am test package`，校验 Fat JAR 主类 `MANIFEST.MF` 并生成 `.sha256` 后上传 Artifact。
   - `build-desktop-windows`（`windows-latest`）：两步构建服务端可执行 JAR（`mvn -B -pl cm-agent-server -am -DskipTests install` + `mvn -B -pl cm-agent-server -DskipTests package spring-boot:repackage`），安装 `cm-agent-desktop` 依赖（`npm ci`），默认下载/缓存并校验 EDB PostgreSQL `16.16-3` Windows x64 二进制压缩包 SHA-256，调用 `scripts/package-windows-desktop.ps1` 打包、校验必需目录与文件并压缩为 `.zip`（附无 BOM LF `.sha256`）上传 Artifact。
   - `release`（`ubuntu-latest`，仅 `refs/tags/v*`）：下载两类产物，汇总并执行 `sha256sum -c SHA256SUMS.txt` 校验，生成中文发布说明并幂等创建或更新 GitHub Release。
2. 同步更新 [运维说明](../../operations.md#github-actions-客户端产物构建与发布) 与 [发布说明](../../release-notes.md)。
3. 落地本次需求六份工作包文档并更新 [工作包索引](../README.md)。

### 非目标
- 不修改 Java 业务代码、Electron 主进程代码或 `scripts/package-windows-desktop.ps1` 打包逻辑。
- 不在本轮引入 Windows 代码签名证书、MSI 安装器（`package-windows-pilot.ps1`）或自动修改 POM 版本号提交。
- 不修改 `ClientProjectRootStore` 对非 Windows 平台的产品边界限制（仅在测试层补充 OS 平台条件注解与非 Windows 显式拒绝契约测试）。
- 不在本地代替 GitHub Hosted Runners 执行实际 Tag 推送与 Release 创建（须由用户后续授权推送或手动在 GitHub Actions 验证）。

## 2. 事实、假设与未验证项

- **已核实事实**：
  - `cm-agent-local-client/pom.xml` 已配置 `maven-shade-plugin`（`shadedClassifierName=all`、`mainClass=com.cmagent.localclient.LocalClientApplication`）。
  - `scripts/package-windows-desktop.ps1` 已实现 Windows x64 Electron 35 + `jlink` 精简 JRE 21 + `cm-agent-server.jar`（自动剔除 `application*`/`.env*` 本地配置）+ 可选 `-PostgresZip`（校验 PG 16 并裁剪 `bin/lib/share`）打包。
  - EDB 官方地址 `https://get.enterprisedb.com/postgresql/postgresql-16.16-3-windows-x64-binaries.zip` 实测可达（HTTP 200，378,063,326 字节），仓库本地缓存实测 SHA-256 为 `aef2668e9caf7cb7106335b57b098cb400afe9796912a28f9404de0f5d075ac1`。
- **自主假设（`mode=default`）**：
  - 采用手动触发默认 `include_postgres=true`、`postgres_version=16.16-3` 与对应实测 SHA-256；支持手动覆写 `postgres_version` 时强制同步覆写 `postgres_sha256`。
  - 留空 `artifact_version` 的手动触发使用确定性格式 `dev-run<github.run_number>-<7位short_sha>`，避免两个并行 Job 跨 UTC 午夜产生版本号不一致。
- **未验证项（环境限制）**：
  - GitHub Hosted Runners 实际执行（`build-local-client`、`build-desktop-windows`、`release` 联跑）无法在本机离线完成，需推送后在 GitHub Actions 实测。

## 3. 任务拆解表

| 编号 | 目标 | 涉及文件 | 依赖 | 验收条件 | 验证方法 |
|---|---|---|---|---|---|
| T0 | 落地 `.github/workflows/client-release.yml` 三 Job 工作流 | `.github/workflows/client-release.yml` | 无 | 支持 `workflow_dispatch` 与 `v*` Tag；包含版本确定性解析、PG 16 SHA-256 强制校验、两步 `repackage`、产物结构校验、无 BOM LF `.sha256` 及幂等 `gh release` | Python `yaml.safe_load` 解析与关键结构断言；GitHub Actions 实跑（远程待验） |
| T1 | 同步更新生产运维与发布文档 | `docs/operations.md`、`docs/release-notes.md` | T0 | 文档准确记录触发方式、参数约束、产物命名、SmartScreen 提醒与本地配置剥离机制；`mkdocs` 链接有效 | `mkdocs build --strict` 或静态相对链接校验 |
| T2 | 核验本机客户端构建链路与六份工作包一致性 | `cm-agent-local-client/**`、`docs/superpowers/**` | T0, T1 | `mvn -B -pl cm-agent-local-client -am test package` 通过并产出可执行 `-all.jar`；六份工作包完整且实时状态只在账本维护 | `mvn` 测试打包命令、工作树与链接检查 |
| T3 | 修复 `ubuntu-latest` 本机客户端测试平台断言并升级工作流 Action 至 Node 24 | `cm-agent-local-client/src/test/java/com/cmagent/localclient/ClientProject*.java`、`.github/workflows/client-release.yml` | T0 | Windows 专属测试标注 `@EnabledOnOs(OS.WINDOWS)`，补充 `@DisabledOnOs(OS.WINDOWS)` 显式拒绝测试；工作流无 `@v4` 残留且升级至 `checkout@v7`、`setup-java@v6`、`setup-node@v7`、`cache@v6`、`upload-artifact@v7`、`download-artifact@v8` | JDK 21 定向测试与 Fat JAR 打包；PyYAML 与无 `@v4` 断言；GitHub Actions 实跑复验 |
| T4 | 修复 `release` Job 缺少仓库上下文并显式指定 `--repo` 与 `--verify-tag` | `.github/workflows/client-release.yml` | T0, T3 | `release` Job 增加轻量 `actions/checkout@v7`（`fetch-depth: 1`），`gh release` 命令显式传入 `--repo "${REPO}"`、`GH_REPO` 与 `--verify-tag` 并采用数组参数组装 | PyYAML 结构与关键字检查；重推 `v*` 标签在 GitHub Actions 实跑发布验证 |

## 4. 门禁与关联入口

- **必须门禁**：YAML 语法合法；`cm-agent-local-client` 测试打包通过；不提交 `dist/`、`target/`、`output/`、`.env` 或任何敏感凭据；六份工作包职责与相对链接一致。
- **关联文档**：
  - [设计](../specs/2026-12-11-github-client-artifacts-workflow-design.md)
  - [计划](../plans/2026-12-11-github-client-artifacts-workflow.md)
  - [提示词](../prompts/2026-12-11-github-client-artifacts-workflow-prompt.md)
  - [实现说明](../implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md)
  - [进度账本](../progress/2026-12-11-github-client-artifacts-workflow-ledger.md)
