# 技能管理支持从 Codex 读取账本

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

本账本是任务状态、验证证据、阻塞与提交信息的唯一入口。

## 基线与提交状态

- **基线提交**：`f48594a`（`master`）；R1 与[V3 技能管理页优化](2026-12-15-v3-skills-page-optimization-ledger.md)合并前端导入入口并同步实施。
- **交付提交状态**：随本次变更提交，实际提交编号以本账本的 Git 历史为准。
- **验证环境**：Microsoft OpenJDK `21.0.11` LTS + Maven `3.9.4` + Node.js（本地 Windows）。

## 修订记录（R0 → R1，2026-12-15）

| 差异 | 类别 | 变更摘要 | 依据 | 采用状态 |
|---|---|---|---|---|
| C1 | 调整 | 前端入口与[V3 技能管理页优化](2026-12-15-v3-skills-page-optimization-ledger.md) T2 合并为宽敞导入弹窗 `<dialog id="skillImportDialog">`（ZIP + Codex 双分区，共享 `/api/skills/capabilities`） | 用户决策“先合并再启动编码”与 V3 实机审查证据 | 已采用 |
| C2 | 澄清 | 查证 `CODEX_HOME`、`audit_events.message`（`TEXT NOT NULL`）与 JDK 21 可用性 | CLI 与源码查证 | 已采用 |
| C3 | 调整 | 按用户指令启动编码实施并完成 T1–T7 交付 | 用户指令 | 已采用 |

## 任务状态

| 编号 | 状态 | 依据或继续条件 |
|---|---|---|
| T0 | 完成 | R0 生成与 R1 合并修订完成，严格校验无错误无警告 |
| T1 | 完成 | `SkillCodexImportProperties`、`SkillProperties`、`ProfileSafetyValidator`、`ApiErrorCode`、`ApiExceptionHandler` 及三份 YAML 已落地并通过配置元数据与 Profile 门禁测试 |
| T2 | 完成 | `SkillPackageParser#parseEntries` 与 `CodexSkillSourceService` 已落地并通过三态分类、安全边界（含符号链接/联接点）、TOCTOU 摘要与审计单测 |
| T3 | 完成 | `SkillCodexSourceController` 与 `SkillController#capabilities` 扩展已落地并通过 MockMvc 认证/授权审计/租户隔离/脱敏测试 |
| T4 | 完成 | 已与优化工作包 T2 合并落地 V3 宽敞导入弹窗与 Codex 读取面板，保持 V2 兼容并通过前端单测与实机验收 |
| T5 | 完成 | 后端定向 86 项与服务端非容器回归 282 项、控制台 341 项 JS 单测及 `cm-agent-console` Java 测试全部通过 |
| T6 | 完成 | 已更新 `docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/release-notes.md` 与 `docs/superpowers/README.md` |
| T7 | 完成 | 独立端口 `18088` 夹具浏览器端到端导入验收与端口 `18089` 本机真实 `~/.codex/skills` 只读列出验收均通过，临时进程与夹具目录已清理 |

## 验证命令与结果

- **后端定向回归（JDK 21）**：
  - `mvn -pl cm-agent-server -am test "-Dtest=ConfigurationMetadataCompletenessTest,ApplicationProfileConfigurationTest,SkillPackageParserTest,CodexSkillSourceServiceTest,SkillCodexSourceControllerTest,SkillControllerTest,SkillSandboxCapabilitiesTest" "-Dsurefire.failIfNoSpecifiedTests=false"`：`Tests run: 86, Failures: 0, Errors: 0, Skipped: 0`（含符号链接/Windows 联接点阻断用例）。
- **跨模块非容器回归（JDK 21）**：
  - `mvn -pl cm-agent-core,cm-agent-console test`：全部通过（`BUILD SUCCESS`）。
  - `mvn -pl cm-agent-server test "-Dtest=*Skill*Test,*Configuration*Test,*Profile*Test,PlatformSettingsServiceTest,SystemSettingsControllerTest,JwtSecurityConfigurationTest,!*Jdbc*,!*IntegrationTest" "-Dsurefire.failIfNoSpecifiedTests=false"`：`Tests run: 282, Failures: 0, Errors: 0, Skipped: 1`（1 项跳过为既有 `SkillImportDescriptionTest` 未提供外部第三方 ZIP 路径的条件跳过）。
- **控制台前端校验与单测**：
  - `node --check` 覆盖 `skills.js` 与 `sandbox-endpoints.js`：通过。
  - `node --test cm-agent-console/src/test/js/*.test.cjs`：`tests 341, pass 341, fail 0`。
- **源码运行浏览器端到端验收（`test` Profile，夹具目录，端口 `18088`）**：
  - 宽敞导入弹窗展示能力限制；Codex 页签扫描 4 个夹具技能（用户 3 + 默认折叠 `.system` 1），三态分类正确且页面零宿主机绝对路径；未勾选确认忽略时提交按钮保持禁用；勾选后成功导入 2 个默认停用候选技能，左侧列表刷新且 Codex 列表即时标记同名不可导入；0 控制台报错。验收后已终止进程并删除临时夹具目录。
- **本机真实 `~/.codex/skills` 只读列出核对（端口 `18089`，开启沙箱白名单 `.py`，严禁导入）**：
  - 扫描 14 个技能（用户 7 + 默认折叠 `.system` 7：可直接导入 2 项、需确认忽略 11 项、不可导入 1 项 `a-stock-data` 因 `SKILL.md` 534.0 KB 超 32.0 KB 上限），来源标签仅显示 `~/.codex/skills`，整页零宿主机绝对路径、0 控制台报错；验收后已终止进程。
- **工作包一致性与空白检查**：`python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-15-skill-codex-import --topic 2026-12-15-v3-skills-page-optimization --strict` 通过（2 包共 159 条链接，0 错误、0 警告）；`git diff --check` 通过。
- **未运行项与原因**：
  - `cm-agent-persistence` Testcontainers 与 `cm-agent-server` `*Jdbc*` 容器测试未运行：本需求为零数据库迁移，且本地无 Docker 环境（按规范容器测试须在 `ssh rocky` 执行）。
  - Windows 桌面安装包（`scripts/package-windows-desktop.ps1`）实机验收：明确不在本批范围。

## 验证覆盖边界

- 本轮实机验收仅覆盖**源码运行形态**；Windows 离线桌面安装包及容器化/远程部署场景的实机体验未覆盖。
- 夹具目录完成了真实导入写入验收；本机真实 `~/.codex/skills` 仅执行只读扫描分类验证，未导入真实技能。
- 不涉及在线大模型调用与数据库迁移。

## 工作包归档状态

- **归档结论**：`已归档`
- **核定日期**：2026-12-15
- **责任范围与依据**：T0–T7 全部约定范围与验收已结束，后端单测、MockMvc、前端 341 项单测及源码运行双实例实机验收均通过，文档与发布说明已同步。
- **验收与证据限制**：打包后的 Windows 桌面版实机验收、数据库容器回归（零迁移）及未纳入本包的扩展（同名升级为新版本、浏览器目录选择、客户端设备通道）仍为保留限制。
- **后继入口**：无移交（协同的前端优化见[V3 技能管理页优化账本](2026-12-15-v3-skills-page-optimization-ledger.md)）。

关联：[待办清单](../checklists/2026-12-15-skill-codex-import-checklist.md) · [设计](../specs/2026-12-15-skill-codex-import-design.md) · [计划](../plans/2026-12-15-skill-codex-import.md) · [执行提示词](../prompts/2026-12-15-skill-codex-import-prompt.md) · [实现说明](../implementation/2026-12-15-skill-codex-import-implementation-design.md)
