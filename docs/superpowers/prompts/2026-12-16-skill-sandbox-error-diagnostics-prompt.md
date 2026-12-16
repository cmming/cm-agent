# 技能沙箱失败诊断修复提示词

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

此提示词用于复核和复测已定义范围，外部操作以用户本轮授权为准。

```text
修复 docx-stdlib 会话中脚本非零退出只显示通用错误的问题。工作模式 mode=default，修订 R0，按现有证据自主处理并记录假设。
先读 AGENTS.md 以及：
docs/superpowers/checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md
docs/superpowers/specs/2026-12-16-skill-sandbox-error-diagnostics-design.md
docs/superpowers/plans/2026-12-16-skill-sandbox-error-diagnostics.md
docs/superpowers/implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md
docs/superpowers/progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md
按 T0 至 T2 检查复现、失败帧、安全提示、SSE 和审计，保护已有无关修改。
保留 SKILL_SANDBOX_FAILED 及原错误编号，禁止把原始脚本输入、输出或解析异常写入日志或接口。
本机核实 JDK 21，Docker 和 Testcontainers 走 ssh rocky 的 maven:3.9.9-eclipse-temurin-21 并核对基线和差异。
账本记录实测、限制和提交状态。提交、推送、部署须有用户授权。
```

关联：[待办清单](../checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md) · [设计](../specs/2026-12-16-skill-sandbox-error-diagnostics-design.md) · [计划](../plans/2026-12-16-skill-sandbox-error-diagnostics.md) · [实现说明](../implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md) · [进度账本](../progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)
