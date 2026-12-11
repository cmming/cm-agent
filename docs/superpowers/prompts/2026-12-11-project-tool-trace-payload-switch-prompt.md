# 项目工具调用轨迹载荷显式开关执行提示词

- 日期：2026-12-11
- 主题：`project-tool-trace-payload-switch`
- 当前修订：`R1`（2026-12-11）
- 工作模式：`mode=default`
- 实时状态与证据唯一入口：[进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)

> 以下代码块保存本需求修订 `R1` 的可执行输入；生成或读取本提示词本身不构成新的执行、提交、推送或发布授权。

```text
仓库路径：f:\java\cm-agent
任务主题：2026-12-11-project-tool-trace-payload-switch（修订 R1）
工作模式：mode=default（默认自主取舍并记录假设；无法执行的验证在账本说明原因）。

需求与范围：
1. 新增默认开启（`true`，不隐藏）的配置开关 `cm-agent.local-projects.expose-tool-trace-payload` 与 `cm-agent.client-projects.expose-tool-trace-payload`（`application-local.yml` 支持环境变量 `CM_AGENT_LOCAL_PROJECTS_EXPOSE_TOOL_TRACE_PAYLOAD:true`）。
2. 开启时在 `AgentScopeToolBridge`、`LocalProjectTools` 与 `ClientProjectTools` 中透出真实调用入参和返回 JSON 至 SSE 进度与运行记录（仍经基础密钥/URL 脱敏与 12,000 字符截断），关闭时折叠为固定占位提示；保持 HIGH 审批摘要定位字段与 `protectedPayload=false` 兜底规则不变。
3. 接入 `PlatformSettingsService` 支持 V3「系统配置」在任意 Profile 下随时热切换开启与关闭（去掉 `ProfileSafetyValidator` 与 `prodForbiddenWhenTrue` 生产限制）。
4. 补齐核心、适配器、服务端单测及 `ConfigurationMetadataCompletenessTest`，同步 `docs/application-custom-reference.yml`、`docs/configuration.md` 与 `docs/release-notes.md`。

规范约束：
- 严格遵守 `AGENTS.md` 中文注释/JavaDoc 规范（含 record `@param` 同步维护）与工作包单一状态源规则。
- 本地构建与测试必须使用 JDK 21（`JAVA_HOME=F:\java21`）；未获授权不得执行 `git commit` 或 `git push`。
```

## 关联文档

- [待办清单](../checklists/2026-12-11-project-tool-trace-payload-switch-checklist.md)
- [设计](../specs/2026-12-11-project-tool-trace-payload-switch-design.md)
- [实施计划](../plans/2026-12-11-project-tool-trace-payload-switch.md)
- [实现说明](../implementation/2026-12-11-project-tool-trace-payload-switch-implementation-design.md)
- [进度账本](../progress/2026-12-11-project-tool-trace-payload-switch-ledger.md)
