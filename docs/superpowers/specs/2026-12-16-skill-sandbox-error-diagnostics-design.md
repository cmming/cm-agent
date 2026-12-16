# 技能沙箱失败诊断修复设计

2026-12-16 · `skill-sandbox-error-diagnostics` · R0 · `mode=default` · T0–T2 · `scale=compact`

文件产物引导原先在 Python 脚本非零退出时先退出容器，收集端因此看不到协议头。业务层只能根据退出码返回通用失败，协议读取还会打印缺少关联编号的解析异常。DOCX 脚本已有结构化错误码，当前故障日志缺少用于确认现场输入问题的字段。

采用 `CMA1` 单独的终止错误帧，由固定引导生成。脚本的有界 JSON 输出只提供错误码提示，采用服务端白名单和固定中文文案。失败帧在文件扫描之前写出，接收端要求它是唯一一帧。未知输出使用通用提示，截断、混帧和不合规产物沿用其各自的失败分类。

沿用原错误码、HTTP 422、SSE 错误结构、运行中止和严格审计语义。记录原调用 `errorId` 及安全原因，日志归属由执行治理层与外层接口协调。此次修复覆盖服务端已经丢弃的诊断信号，无需更改技能包、运行配置或数据库结构。逐项验收见清单 T0–T2。

关联：[待办清单](../checklists/2026-12-16-skill-sandbox-error-diagnostics-checklist.md) · [计划](../plans/2026-12-16-skill-sandbox-error-diagnostics.md) · [执行提示词](../prompts/2026-12-16-skill-sandbox-error-diagnostics-prompt.md) · [实现说明](../implementation/2026-12-16-skill-sandbox-error-diagnostics-implementation-design.md) · [进度账本](../progress/2026-12-16-skill-sandbox-error-diagnostics-ledger.md)
