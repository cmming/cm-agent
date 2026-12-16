# 技能管理支持从 Codex 读取执行提示词

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

本文件为 R1 修订的可复制执行输入；单独生成或更新它不授予超出用户指令的提交、推送或部署授权。实时状态与验证证据见[进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)。

```text
需求：V3 控制台「技能管理」（console/v3/skills.html）支持从本机 Codex 技能目录读取技能，预检兼容性，用户显式确认后导入为默认停用的候选技能；前端入口已按 R1 与 V3 技能管理页优化包 T2 合并为宽敞导入弹窗（ZIP 包导入 + 从 Codex 读取双分区，共享 /api/skills/capabilities）。
工作模式：mode=default（不主动咨询，依据仓库证据自主取舍并记录假设）。修订号：R1。当前范围：T1–T7（已获用户明确指令合并并按序启动编码）。

先阅读：
- AGENTS.md（全文，含代码注释触发清单、错误诊断规范、文档规则）
- docs/superpowers/specs/2026-12-15-skill-codex-import-design.md（R1 修订差异、决定 D1–D9、安全边界）
- docs/superpowers/checklists/2026-12-15-skill-codex-import-checklist.md（任务、依赖、验收）
- docs/superpowers/plans/2026-12-15-skill-codex-import.md（实施顺序与验证方法）
- docs/superpowers/specs/2026-12-15-v3-skills-page-optimization-design.md（协同的 T2 宽敞导入弹窗与能力模块）
- docs/superpowers/progress/2026-12-15-skill-codex-import-ledger.md（唯一状态与证据入口）

按合并顺序推进：先完成优化包 T3，再推进本包 T1 → T2 → T3 → T4（与优化包 T2 合并），T5 随阶段补测，最终统一完成 T6、T7。

命中的约束：
1. 环境：显式切换至 JDK 21 后执行 Maven（java -version 与 mvn -v 确认为 JDK 21、Maven 3.9+）。保护工作区已有无关改动。
2. 安全：根目录只来自服务端启动期配置（配置 roots → $CODEX_HOME/skills → ${user.home}/.codex/skills），请求不得携带路径；不跟随符号链接与 Windows 重解析点；根目录之外不可达且必须有回归测试；读取有大小、数量、深度上限；绝不执行被读取文件；列表与导入均要求 skill:write，租户取自 JWT 主体，权限拒绝写审计；响应、日志、审计不含宿主机绝对路径与正文；开关与根目录不进入热生效设置；production/prod/supabase 启用即拒绝启动。
3. 解析复用：在 SkillPackageParser 增加 parseEntries 入口复用全部校验；不放宽扩展名白名单、限额或项目文件选择的 .codex 私有目录策略。
4. 错误诊断：可预期失败返回脱敏中文原因、稳定 errorCode 与 errorId；未知异常只返回通用说明与 errorId；errorId 经 ErrorDiagnosticLogger 记录结构化失败日志且不重复打印。
5. 前端与兼容：遵循 docs/design/console-v3/DESIGN.md；在宽敞 <dialog id="skillImportDialog"> 内并列承载 ZIP 上传与 Codex 读取，ZIP 入口任何状态下保留；文本走 textContent 渲染；同步递增改动脚本/样式在全部 V2/V3 页面的缓存版本参数与 ConsoleResourceTest；保持 V2 既有行为不变。
6. 代码注释：新增 Java 代码命中 AGENTS.md 触发清单的位置在同次修改落地中文注释或 JavaDoc。
7. 零数据库迁移（audit_events.message 已核实为 TEXT NOT NULL）。

验证（只写账本）：mvn -pl cm-agent-server -am test；node --check <改动的 JS>；node --test cm-agent-console/src/test/js/*.test.cjs；mvn -pl cm-agent-console test；git diff --check；python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-15-skill-codex-import --strict。源码运行与打包产物、夹具目录与真实 Codex 目录分别记录。

交付要求：
- 状态、命令与结果、阻塞和提交状态只写进度账本，其余五份保持各自职责。
- 实际改动与设计差异写入实现说明。
- 更新 docs/configuration.md、docs/application-custom-reference.yml、docs/release-notes.md 与 docs/superpowers/README.md。
- 不提交、不推送、不部署，除非用户另行明确授权；最终输出遵循 AGENTS.md 格式。
```

关联：[待办清单](../checklists/2026-12-15-skill-codex-import-checklist.md) · [设计](../specs/2026-12-15-skill-codex-import-design.md) · [计划](../plans/2026-12-15-skill-codex-import.md) · [实现说明](../implementation/2026-12-15-skill-codex-import-implementation-design.md) · [进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)
