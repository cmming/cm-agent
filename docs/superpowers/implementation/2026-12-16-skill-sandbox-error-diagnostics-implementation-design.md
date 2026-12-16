# 技能沙箱失败诊断修复实现说明

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

- `SkillArtifactProtocol` 生成并读取单一失败帧，使用服务端许可的 DOCX 错误码与固定中文提示。在帧解析失败时交由执行边界记录，去掉无关联编号的原始异常日志。
- `DockerSkillSandbox` 将许可错误码交给固定引导程序，并在脚本退出码为 2 时保留已有安全提示。原超时、预算、连接和清理分类继续生效。
- `GovernedSkillAccessService` 将安全原因与可信 Run 上下文写入执行日志。`ConversationController` 转发已被诊断边界认领的错误，沿用原编号。
- 协议、Docker、Harness SSE 和 REST 错误响应测试覆盖正确结果、拒绝行为及原始输出隔离。运维与技能包说明记录展示和排查方式。

与设计一致，无偏离。

关联：[待办清单](../checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md) · [设计](../specs/2026-12-16-skill-sandbox-error-diagnostics-design.md) · [计划](../plans/2026-12-16-skill-sandbox-error-diagnostics.md) · [执行提示词](../prompts/2026-12-16-skill-sandbox-error-diagnostics-prompt.md) · [进度账本](../progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)
