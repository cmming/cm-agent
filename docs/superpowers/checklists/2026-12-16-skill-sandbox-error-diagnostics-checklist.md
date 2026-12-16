# 技能沙箱失败诊断修复清单

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

用户要求修复一次 `docx-stdlib` 会话执行失败。基线为 `f48594a`。本工作包覆盖文件产物模式的脚本失败提示、日志关联及回归。现场调用的原始标准输入未提供，无法按原输入重放。

| 编号 | 依赖 | 目标与涉及文件 | 验收条件与验证方法 |
| --- | --- | --- | --- |
| T0 | 无 | 在 `SkillArtifactDockerIntegrationTest` 复现脚本失败 | 用真实 DOCX 脚本及非法 JSON 重现 `SKILL_SANDBOX_FAILED` 和通用提示 |
| T1 | T0 | 在文件引导、协议读取和执行边界传递固定失败提示 | 已知脚本错误返回具体安全提示，未知脚本错误仍为通用提示，失败时附件不可交付 |
| T2 | T1 | 验证 Docker、HTTP、SSE 和日志，更新运维与发布文档 | 合法 DOCX 可回传；超时、输出限额和非法产物保持原错误；HTTP 422 与 SSE 失败事件保留约定，响应和审计日志共享错误编号，原始输出不泄露 |

Java 代码补充命中的协议、权限和错误诊断注释。Docker 与 Testcontainers 在 Rocky 的 Maven/JDK 21 容器验证，远端基线和待测差异需可核对。

关联：[设计](../specs/2026-12-16-skill-sandbox-error-diagnostics-design.md) · [计划](../plans/2026-12-16-skill-sandbox-error-diagnostics.md) · [执行提示词](../prompts/2026-12-16-skill-sandbox-error-diagnostics-prompt.md) · [实现说明](../implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md) · [进度账本](../progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)
