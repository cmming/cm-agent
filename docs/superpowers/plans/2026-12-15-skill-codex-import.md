# 技能管理支持从 Codex 读取实施计划

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

按 R1 合并执行顺序推进（先完成优化包 T3 速赢，再依次执行本包 T1→T2→T3，随后与优化包 T2 合并实施本包 T4，并随阶段补齐 T5，最后与优化包统一完成 T6/T7 验收）。本文件只写方法与预期命令，实际结果写入[进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)。

## T0 需求分析与工作包（R0→R1）

- 产出与合并修订六份文档，更新 `docs/superpowers/README.md`，运行 `python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-15-skill-codex-import --strict`。

## T1 配置、Profile 门禁与错误码

1. 新增顶层 `SkillCodexImportProperties`（`enabled` 默认 `false`、`roots` 默认空、`maxListedSkills` 默认 `100`、硬上限校验），经 `@NestedConfigurationProperty` 挂在 `SkillProperties.codexImport` 下，不纳入 `PlatformSettingsService` 热设置；补充完整中文 JavaDoc 说明安全边界。
2. `application.yml` 写入默认值与中文注释；`application-local.yml` 以 `${CM_AGENT_SKILL_CODEX_IMPORT_ENABLED:true}` 开启；`application-production.yml` 保持关闭。
3. `ProfileSafetyValidator` 增加 `@Value("${cm-agent.skills.codex-import.enabled:false}") boolean skillCodexImportEnabled`：严格 Profile 下启用即抛明确中文异常。
4. `ApiErrorCode` 新增 `SKILL_CODEX_SOURCE_UNAVAILABLE`、`SKILL_CODEX_SOURCE_CHANGED`（补枚举 JavaDoc）；`ApiExceptionHandler#skillFailure` 分别映射为 503 与 409。
- 预期验证（JDK 21）：`mvn -pl cm-agent-server -am test -Dtest=ConfigurationMetadataCompletenessTest,ApplicationProfileConfigurationTest,SkillPropertiesTest -Dsurefire.failIfNoSpecifiedTests=false`。

## T2 Codex 技能源服务与解析复用

1. `SkillPackageParser` 增加 `parseEntries(Map<String, byte[]> files, SkillPackageLimits limits)`，复用路径安全校验、大小写冲突检查、限额校验与 `buildPackage`，ZIP 路径逻辑保持不变。
2. 新增 `CodexSkillSourceService`：
   - 根目录解析：配置 `roots` 非空优先，否则 `$CODEX_HOME/skills`（非空时），否则 `${user.home}/.codex/skills`；规范化并核验为非符号链接目录。
   - 受限扫描：深度 ≤2、技能总数 ≤`maxListedSkills`；不跟随符号链接，在 Windows 额外检测重解析点；`.system` 子目录归为 `group=SYSTEM`，顶层归为 `group=USER`。
   - 预检分类：按元数据先判数量/大小/路径，读取 `SKILL.md`（先判大小）校验 frontmatter 与同名状态；产出 `IMPORTABLE`/`NEEDS_CONFIRMATION`/`BLOCKED`、忽略文件及 `HIGH/LOW` 影响等级、阻断原因、`previewDigest`。
   - 导入：重新校验 `sourceId` 格式与真实路径归属、重新计算摘要核对 `previewDigest`（不一致抛 `SKILL_CODEX_SOURCE_CHANGED`）、过滤经用户确认的忽略文件、调用 `SkillPackageParser#parseEntries` 与 `SkillCandidateService#createCandidate`，记录包含 `sourceId`（不含绝对路径）的来源审计。
- 预期验证（JDK 21）：`mvn -pl cm-agent-server -am test -Dtest=SkillPackageParserTest,CodexSkillSourceServiceTest -Dsurefire.failIfNoSpecifiedTests=false`。

## T3 REST 接口与审计

1. 扩展 `SkillResponses.Capabilities` 新增 `CodexImportCapabilities codexImport`（`available`、`reason`、`sourceLabel`），保留全部旧字段与旧构造兼容重载（如测试需要）。
2. 新增 `SkillCodexSourceController`：`GET /api/skills/codex-source/skills` 与 `POST /api/skills/codex-source/imports`（最多 20 条，请求体 `record` + `@Valid`）；均强制 `skill:write` 授权、租户取自 JWT 主体、拒绝写 `accessDenied` 审计；技能或 Codex 开关关闭返回受控错误码。
3. 逐条返回 `CREATED/FAILED`、`skillId`、`errorCode`、`errorId`、脱敏中文消息；失败在最终边界经 `ErrorDiagnosticLogger` 记录一次结构化日志，不含绝对路径与文件正文。
- 预期验证（JDK 21）：`mvn -pl cm-agent-server -am test -Dtest=SkillControllerTest,SkillCodexSourceControllerTest -Dsurefire.failIfNoSpecifiedTests=false`。

## T4 V3 宽敞导入弹窗与 Codex 面板（与优化包 T2 合并）

1. 在 `console/v3/skills.html` 列表顶部/页头提供显眼的「导入技能」按钮，新增 `<dialog id="skillImportDialog">`（内含“ZIP 包导入”与“从 Codex 读取”双页签），保留 `#skillUploadForm` 与 `#skillFile` 兼容现有脚本和单测；V2 `skills.html` 保持原 `#skillImport` 不变。
2. 在 `skills.js` 实现共享能力读取（`/api/skills/capabilities`）、ZIP 限制显示与客户端预检、以及 Codex 分区的加载/分组展示（用户技能 + 默认折叠的 `.system` 系统技能）/勾选确认忽略（`HIGH` 强提示）/批量导入/逐条结果与 `errorId` 展示；导入成功后刷新列表并自动选中首个新技能。
3. 在 `compatibility.css` 补齐导入弹窗与 Codex 列表样式，确保 `1440×900`、`960×640`、`390×844` 无溢出；递增改动资源版本号并同步所有引用的 V2/V3 页面与 `ConsoleResourceTest`。
- 预期验证：`node --check cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js`、`node --test cm-agent-console/src/test/js/*.test.cjs`、`mvn -pl cm-agent-console test`。

## T5 自动化测试

- 后端全量回归：`mvn -pl cm-agent-server -am test`（JDK 21），覆盖元数据、Profile 门禁、源服务安全边界（符号链接/联接点、`..`、根外文件不可达、超限、TOCTOU）、MockMvc（401/403 审计/租户隔离/功能关闭/部分失败/响应与日志脱敏）。
- 前端回归：`node --test cm-agent-console/src/test/js/*.test.cjs` 与 `mvn -pl cm-agent-console test`。

## T6 文档与发布说明

- 同步 `docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/release-notes.md` 与 `docs/superpowers/README.md`。

## T7 源码运行端到端验收

- 独立端口 + `test` Profile + 夹具 Codex 目录完成浏览器端到端导入验证（确认停用候选与详情可见）；另在 `local` Profile 只读列出真实 `~/.codex/skills` 验证三态分类（不执行导入）。验收后清理临时进程与夹具目录；Windows 桌面安装包实机验收记为未覆盖。

关联：[待办清单](../checklists/2026-12-15-skill-codex-import-checklist.md) · [设计](../specs/2026-12-15-skill-codex-import-design.md) · [执行提示词](../prompts/2026-12-15-skill-codex-import-prompt.md) · [实现说明](../implementation/2026-12-15-skill-codex-import-implementation-design.md) · [进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)
