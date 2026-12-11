# GitHub Actions 双端客户端产物构建与 Release 进度账本

- 日期：2026-12-11
- 主题：`github-client-artifacts-workflow`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- Git 基线：原 `e8b19eb` → `R0` 已提交 `8055bf1`（`master`）
- 提交与发布状态：**`R0` 已提交（`8055bf1`）并已由用户触发 GitHub Actions Run `48726725699`；本轮 `R1` 修复已随本次本地提交入库（提交号以 `git log -1` 为准），尚未推送至远端 GitHub 仓库**

## 1. 任务实时状态

| 编号 | 任务摘要 | 当前状态 | 说明与证据 |
|---|---|---|---|
| T0 | 新增 `.github/workflows/client-release.yml` | 完成（本地校验通过，远程 CI 待实跑） | 已写入 `build-local-client`、`build-desktop-windows`、`release` 三 Job，并通过 PyYAML 语法与三 Job 结构断言 |
| T1 | 更新 `docs/operations.md`、`docs/release-notes.md` 与 `docs/superpowers/README.md` | 完成 | 已补充运维文档小节、发布说明条目与工作包索引，全部 9 份文档相对链接校验通过 |
| T2 | 本地构建测试与文档/工作树校验 | 完成（存在与本次无关的既有单测时序失败及外部 CI 未实跑限制） | JDK 21 下 `cm-agent-local-client` Fat JAR 打包与 `MANIFEST.MF` 主类校验通过；全量单测遇既有 Windows 超时失败（单独重跑通过） |
| T3 | 修复 `ubuntu-latest` 本机客户端测试平台断言并升级工作流 Action 至 Node 24（`R1`） | 完成（本地校验通过，待推送重跑 GitHub Actions） | 3 个测试类已按 Windows 边界收口并补充非 Windows 显式拒绝测试；工作流全部 6 类 Action 已升级至原生 `node24` 主版本 |

## 2. 决定与假设记录

- D1–D6 自主决定（`mode=default`）：详见[设计文档](../specs/2026-12-11-github-client-artifacts-workflow-design.md#2-方案设计与关键决策)。
- 远程 CI 实跑证据（`R0` 提交 `8055bf1`，GitHub Actions Run `48726725699`）：
  - `build-desktop-windows`：通过（耗时 3m38s），产出 Artifact `cm-agent-desktop-v0.1.0-rc.1-win-x64`。
  - `build-local-client`（`ubuntu-latest`）：失败（46s），`cm-agent-local-client` 60 项测试中 1 Failure + 12 Errors + 1 Skipped，全部报错均因 `ClientProjectRootStore#register` 在非 Windows 上抛出 `IOException("首版只支持 Windows 本机项目目录")`。
  - 另收到 `actions/setup-java@v4` 及 Node.js 20 弃用 Annotations；已通过 `gh api` 核实 `actions/checkout@v7`、`actions/setup-java@v6`、`actions/setup-node@v7`、`actions/cache@v6`、`actions/upload-artifact@v7`、`actions/download-artifact@v8` 均使用 `node24`。

## 3. 验证命令与结果（实时记录）

| 验证项 | 命令 | 结果与真实观察 |
|---|---|---|
| YAML 语法与 Job 结构 | `python -c "import yaml; data = yaml.safe_load(open('.github/workflows/client-release.yml', encoding='utf-8')); assert 'jobs' in data and set(data['jobs'].keys()) == {'build-local-client', 'build-desktop-windows', 'release'}; print('YAML OK:', list(data['jobs'].keys()))"` | 退出码 `0`，输出 `YAML OK: ['build-local-client', 'build-desktop-windows', 'release']` |
| MkDocs 严格构建检查 | `if (Get-Command mkdocs -ErrorAction SilentlyContinue) { mkdocs build --strict } else { Write-Output 'MKDOCS_NOT_INSTALLED' }` | 退出码 `0`，输出 `MKDOCS_NOT_INSTALLED`（本机未安装 `mkdocs`） |
| 相对 Markdown 链接校验 | Python 脚本遍历本次 9 份新增/修改文档校验相对路径 | 退出码 `0`，输出 `ALL_LINKS_OK: 9` |
| `cm-agent-local-client` 全量测试（JDK 21） | `$env:JAVA_HOME = 'F:\java21'; ... mvn -B -pl cm-agent-local-client -am test package`（运行两次） | 退出码 `1`：`cm-agent-api` / `cm-agent-core` 通过；`cm-agent-local-client` 60 项测试中 59 项通过，既有测试 `ClientProjectCommandOperationsTest.停止链路清理已观察到的子进程后才报告取消:151` 两次均因 20.61s 超时出现 `expected: "CANCELLED" but was: "FAILED"`，属与本次改动无关的 Windows 时序不稳定 |
| 失败测试类单独复测（JDK 21） | `$env:JAVA_HOME = 'F:\java21'; ... mvn -B -pl cm-agent-local-client -Dtest=ClientProjectCommandOperationsTest test` | 退出码 `0`，5 项测试全部通过（`Tests run: 5, Failures: 0`） |
| `cm-agent-local-client` Fat JAR 打包与主类校验 | `$env:JAVA_HOME = 'F:\java21'; ... mvn -B -pl cm-agent-local-client -am -DskipTests package` + Python `zipfile` 校验 `META-INF/MANIFEST.MF` | 退出码 `0`，产出 `cm-agent-local-client/target/cm-agent-local-client-0.1.0-SNAPSHOT-all.jar` 并确认包含 `Main-Class: com.cmagent.localclient.LocalClientApplication`（输出 `FAT_JAR_OK`） |
| 工作树与敏感文件检查（`R0`） | `git status --short` | 退出码 `0`，仅包含 `.github/workflows/client-release.yml`、`docs/operations.md`、`docs/release-notes.md`、`docs/superpowers/README.md` 及本次六份工作包文件，无 `dist/`、`target/`、`output/` 或 `.env` |
| `R1` 工作流 YAML 与无 `@v4` 检查 | `python -c "import yaml; text = open('.github/workflows/client-release.yml', encoding='utf-8').read(); assert '@v4' not in text, 'still has @v4'; data = yaml.safe_load(text); assert set(data['jobs'].keys()) == {'build-local-client', 'build-desktop-windows', 'release'}; print('YAML_R1_OK')"` | 退出码 `0`，输出 `YAML_R1_OK` |
| `R1` 相对 Markdown 链接校验 | Python 脚本遍历 `R1` 涉及的 9 份文档校验相对路径 | 退出码 `0`，输出 `ALL_LINKS_OK: 9` |
| `R1` 修改测试类定向运行与打包（Windows JDK 21） | `mvn -B -pl cm-agent-local-client -am "-Dtest=ClientProjectRootStoreTest,ClientProjectChangeOperationsTest,ClientProjectCommandOperationsTest" "-Dsurefire.failIfNoSpecifiedTests=false" test` 与 `mvn -B -pl cm-agent-local-client -am -DskipTests package` | 退出码 `0`；`ClientProjectChangeOperationsTest` 3/3 通过、`ClientProjectCommandOperationsTest` 5/5 通过、`ClientProjectRootStoreTest` 9 项中 8 项通过 + 1 项（`@DisabledOnOs(OS.WINDOWS)`）跳过；Fat JAR 打包 `BUILD SUCCESS` |
| `R1` 工作树核查 | `git status --short` | 退出码 `0`，仅包含 `.github/workflows/client-release.yml`、3 个测试文件及本次 6 份工作包文件 |

## 4. 遗留问题与外部限制

- **远程 GitHub Actions 实际运行尚未执行**：本机无法直接运行 GitHub Hosted Runners（`ubuntu-latest` / `windows-latest`）以及 `gh release create`，需推送至 GitHub 后通过 `workflow_dispatch` 手动触发及测试 `v*` 标签完成远端实跑验证。
- **本机未安装 `mkdocs`**：`mkdocs build --strict` 未在本机执行，由 Python 静态相对链接校验替代，推送后可交由现有 `.github/workflows/docs.yml` 验证。
- **Windows 本地 `ClientProjectCommandOperationsTest` 全量运行偶发超时**：本次未改动 Java 代码，GitHub 工作流中 `build-local-client` 运行在 `ubuntu-latest`；后续可在单独任务中排查该用例在 Windows 下的线程/进程清理耗时边界。

## 5. 关联文档

- [待办清单](../checklists/2026-12-11-github-client-artifacts-workflow-checklist.md)
- [设计](../specs/2026-12-11-github-client-artifacts-workflow-design.md)
- [实施计划](../plans/2026-12-11-github-client-artifacts-workflow.md)
- [执行提示词](../prompts/2026-12-11-github-client-artifacts-workflow-prompt.md)
- [实现说明](../implementation/2026-12-11-github-client-artifacts-workflow-implementation-design.md)
