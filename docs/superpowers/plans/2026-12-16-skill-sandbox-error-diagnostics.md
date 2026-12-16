# 技能沙箱失败诊断修复计划

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

1. T0 在 `SkillArtifactDockerIntegrationTest` 用 `docx-stdlib/scripts/main.py` 及非法 JSON 建立回归，先核对 Rocky 上的失败提示。
2. T1 调整 `SkillArtifactProtocol` 和 `DockerSkillSandbox` 的失败帧与退出码处理，在 `GovernedSkillAccessService` 和 `ConversationController` 传递安全原因及关联编号。
3. T2 本机用 JDK 21 执行 `SkillArtifactProtocolTest`、`DockerSkillSandboxTest` 和相关 Web 测试。在 `ssh rocky` 通过 `maven:3.9.9-eclipse-temurin-21` 运行 `SkillArtifactDockerIntegrationTest`、`DockerSkillSandboxIntegrationTest` 及 `HarnessSkillSandboxIntegrationTest`。核对成功附件、错误帧限制、状态与错误编号、审计和脱敏。
4. T2 更新运维、技能包使用和发布说明，执行 `python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-16-skill-sandbox-error-diagnostics`。

关联：[待办清单](../checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md) · [设计](../specs/2026-12-16-skill-sandbox-error-diagnostics-design.md) · [执行提示词](../prompts/2026-12-16-skill-sandbox-error-diagnostics-prompt.md) · [实现说明](../implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md) · [进度账本](../progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)
