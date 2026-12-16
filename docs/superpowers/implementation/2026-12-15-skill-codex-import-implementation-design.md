# 技能管理支持从 Codex 读取实现说明

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

## 实际改动

### 后端（`cm-agent-api` / `cm-agent-server`）

- **错误码与 HTTP 状态映射**：
  - [ApiErrorCode.java](../../../cm-agent-api/src/main/java/com/cmagent/api/ApiErrorCode.java)：新增 `SKILL_CODEX_SOURCE_UNAVAILABLE`、`SKILL_CODEX_SOURCE_CHANGED` 枚举常量及中文 JavaDoc。
  - [ApiExceptionHandler.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/ApiExceptionHandler.java)：将上述两个错误码分别映射为 HTTP `503` 与 `409`。
- **启动期只读配置与生产 Profile 安全门禁**：
  - 新增 [SkillCodexImportProperties.java](../../../cm-agent-server/src/main/java/com/cmagent/server/config/SkillCodexImportProperties.java)（`enabled` 默认 `false`、`roots` 默认空、`maxListedSkills` 默认 `100`、硬上限 `500`），通过 `@NestedConfigurationProperty` 挂载在 [SkillProperties.java](../../../cm-agent-server/src/main/java/com/cmagent/server/config/SkillProperties.java) 的 `codexImport` 属性下，不进入 `PlatformSettingsService` 热生效。
  - [application.yml](../../../cm-agent-server/src/main/resources/application.yml)、[application-local.yml](../../../cm-agent-server/src/main/resources/application-local.yml)、[application-production.yml](../../../cm-agent-server/src/main/resources/application-production.yml)：配置默认关闭、`local` Profile 以 `${CM_AGENT_SKILL_CODEX_IMPORT_ENABLED:true}` 默认开启、生产 Profile 显式关闭。
  - [ProfileSafetyValidator.java](../../../cm-agent-server/src/main/java/com/cmagent/server/security/ProfileSafetyValidator.java)：严格生产 Profile（`production`/`prod`/`supabase`）启用 `cm-agent.skills.codex-import.enabled=true` 时启动直接抛出异常。
- **解析复用与本机 Codex 技能源服务**：
  - [SkillPackageParser.java](../../../cm-agent-server/src/main/java/com/cmagent/server/service/SkillPackageParser.java)：新增 `parseEntries(Map<String, byte[]>, SkillPackageLimits)` 入口，复用与 ZIP 导入同源的路径安全、大小写冲突、扩展名白名单、限额、frontmatter 与摘要逻辑。
  - 新增 [CodexSkillSourceService.java](../../../cm-agent-server/src/main/java/com/cmagent/server/service/CodexSkillSourceService.java)：按 `roots` → `$CODEX_HOME/skills` → `${user.home}/.codex/skills` 解析受控根，以 `LinkOption.NOFOLLOW_LINKS` 及 `isSymbolicLink() || isOther()` 阻断符号链接与 Windows NTFS 联接点/重解析点；实现深度 ≤2 受限扫描、三态预检（`IMPORTABLE`/`NEEDS_CONFIRMATION`/`BLOCKED`）、`HIGH/LOW` 忽略文件影响分级、规范 `previewDigest` 防 TOCTOU 校验、逐条候选导入与脱敏 `SKILL_CODEX_IMPORT` 审计和结构化 `ErrorDiagnosticLogger` 失败记录。
- **REST 接口与契约**：
  - [SkillRequests.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillRequests.java)、[SkillResponses.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillResponses.java)：新增 Codex 批量导入请求/响应 `record` 与枚举（含完整中文 JavaDoc），并在 `Capabilities` 扩展 `codexImport` 字段。
  - [SkillController.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillController.java)：能力接口返回 `codexSource.capabilities()`。
  - 新增 [SkillCodexSourceController.java](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillCodexSourceController.java)：提供 `GET /api/skills/codex-source/skills` 与 `POST /api/skills/codex-source/imports`，统一要求 JWT 会话与 `skill:write` 权限，权限拒绝记录 `SKILL_CODEX_SOURCE` 审计。

### 前端（与优化工作包 T2 合并实施）

- [skills.html](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/skills.html)：页头新增首屏主按钮 `#openSkillImportBtn`，移除原左栏底部窄 `<details id="skillImport">`，新增原生 `<dialog id="skillImportDialog">`（“上传 ZIP 包”与“从 Codex 读取”双页签）。
- [skills.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js)：接入 `/api/skills/capabilities` 与 Codex 列表/分组（用户技能 + 默认折叠 `.system`）/忽略文件清单与强提示/显式勾选确认门禁/批量导入/逐条结果与 `errorId` 展示；全部文本通过 `textContent` 渲染；V2 页面保持原 `#skillImport` 兼容。
- [compatibility.css](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css) 及全站 22 个 V2/V3 HTML 页面：补齐弹窗与 Codex 卡片样式，统一将 `skills.js` 递增至 `?v=2.2.0`、`compatibility.css` 递增至 `?v=3.3.0`。

### 测试与文档

- 后端测试：新增 [CodexSkillSourceServiceTest.java](../../../cm-agent-server/src/test/java/com/cmagent/server/service/CodexSkillSourceServiceTest.java)、[SkillCodexSourceControllerTest.java](../../../cm-agent-server/src/test/java/com/cmagent/server/web/SkillCodexSourceControllerTest.java)；更新 [ConfigurationMetadataCompletenessTest.java](../../../cm-agent-server/src/test/java/com/cmagent/server/config/ConfigurationMetadataCompletenessTest.java)、[ApplicationProfileConfigurationTest.java](../../../cm-agent-server/src/test/java/com/cmagent/server/config/ApplicationProfileConfigurationTest.java)、[SkillPackageParserTest.java](../../../cm-agent-server/src/test/java/com/cmagent/server/service/SkillPackageParserTest.java)。
- 前端测试：扩展 [skills.test.cjs](../../../cm-agent-console/src/test/js/skills.test.cjs)、更新 [ConsoleResourceTest.java](../../../cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java) 与 [v3-frontend-optimization.test.cjs](../../../cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs)。
- 权威文档：同步更新 [docs/configuration.md](../../configuration.md)、[docs/application-custom-reference.yml](../../application-custom-reference.yml)、[docs/release-notes.md](../../release-notes.md) 与 [docs/superpowers/README.md](../README.md)。

## 与设计的差异

与 R1 设计一致，无偏离。说明一项实现边界：Windows 上 Java NIO 对目录联接点 `isSymbolicLink()` 可能为 `false` 而 `isOther()` 为 `true`，服务实现显式合并校验 `attrs.isSymbolicLink() || attrs.isOther()`，并在单测中对无符号链接权限环境自动回退测试 `mklink /J` 联接点，严格守住设计安全边界。

关联：[待办清单](../checklists/2026-12-15-skill-codex-import-checklist.md) · [设计](../specs/2026-12-15-skill-codex-import-design.md) · [计划](../plans/2026-12-15-skill-codex-import.md) · [执行提示词](../prompts/2026-12-15-skill-codex-import-prompt.md) · [进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)
