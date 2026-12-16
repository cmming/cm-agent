# V3 技能管理页优化执行提示词

2026-12-15 · `v3-skills-page-optimization` · R1 · `mode=default` · T0–T7 · `scale=full`

本文件为 R1 修订的可复制执行输入；单独生成或更新它不授予超出用户指令的提交、推送或部署授权。实时状态与验证证据见[进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)。

```text
需求：按 R1 合并方案与既定顺序实施 V3 控制台「技能管理」页优化（O1–O11），并在阶段 2 与“技能管理支持从 Codex 读取”工作包合并落地宽敞导入弹窗与 /api/skills/capabilities 能力接入。
工作模式：mode=default（不主动咨询，依据仓库证据自主取舍并记录假设）。修订号：R1。当前范围：T1–T7（已获用户明确指令先合并再按推荐顺序启动编码）。

先阅读：
- AGENTS.md（全文，含语言规范、代码注释触发清单、错误诊断与输出格式）
- docs/design/console-v3/DESIGN.md（V3 视觉与布局规范）
- docs/superpowers/specs/2026-12-15-v3-skills-page-optimization-design.md（R1 修订差异、O1–O13、D1–D6）
- docs/superpowers/checklists/2026-12-15-v3-skills-page-optimization-checklist.md（任务、验收与门禁）
- docs/superpowers/plans/2026-12-15-v3-skills-page-optimization.md（R1 阶段顺序与预期验证）
- docs/superpowers/specs/2026-12-15-skill-codex-import-design.md（合并的 Codex 读取设计与安全边界）
- docs/superpowers/progress/2026-12-15-v3-skills-page-optimization-ledger.md（唯一状态与证据入口）

严格按 R1 顺序推进：
1. T3（预检明细与枚举文案中文化）
2. Codex 后端 T1–T3 + 合并前端（本包 T2 + Codex T4：能力接入、宽敞导入弹窗与 Codex 面板）
3. T1（列表搜索、启用筛选与分页）
4. T6（多资源分栏预览与竞态保护、窄屏滚动与返回列表、ARIA 与双页签键盘支持、工具下拉辨识）
5. T4（详情并行加载、局部刷新与就近反馈）
6. T5（版本差异对比、统一 V3 确认弹窗与 boundAgentCount 展示）
7. T7（全量自动化测试、缓存参数同步、三视口与 V2 实机复核、文档与发布说明收口）

命中的约束：
1. 环境与基线：执行 Maven 前显式切换至 JDK 21 并确认 Maven 3.9+；保护工作区无关改动。
2. 零后端改动原则（本包范围）：复用既有接口字段（GET /api/skills 的 q/enabled/page/size、/capabilities、Detail.boundAgentCount/content/resources.byteLength、/versions/diff、PreflightView.items）；Codex 读取后端严格遵循 skill-codex-import 的安全、权限、审计与诊断约束。
3. V3 视觉与 V2 兼容：遵循 docs/design/console-v3/DESIGN.md；skills.js 与 sandbox-endpoints.js 为 V2/V3 共用，新增 V3 交互以目标 DOM 存在为前提，V2 保持原 #skillImport 与既有行为；递增缓存参数时必须同步所有 V2/V3 引用页及 ConsoleResourceTest.java。
4. 安全与渲染红线：所有动态文本（技能名、描述、资源正文、版本差异、忽略路径、错误消息）严禁 innerHTML 拼装，统一走 textContent / 文本节点；保持既有双指针乐观锁与试运行恢复不重放规则；严禁写入本地开发密码等任何凭据。
5. 视口与可访问性：1440×900、960×640、390×844 无横向溢出；50+ 多资源技能不淹没页面且预览切换带竞态保护；保留 GLOSSARY.md 的 Run 术语一致。

验证命令（实际结果只写进度账本）：
- node --check cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js
- node --check cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/sandbox-endpoints.js
- node --test cm-agent-console/src/test/js/*.test.cjs
- mvn -pl cm-agent-console test
- mvn -pl cm-agent-server -am test
- git diff --check
- python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic 2026-12-15-v3-skills-page-optimization --topic 2026-12-15-skill-codex-import --strict

交付要求：
- 状态、命令与结果、实机复核结论与提交状态只写两份进度账本；实际改动与设计差异分别更新两份实现说明。
- 同步更新 docs/release-notes.md、docs/configuration.md、docs/application-custom-reference.yml 与 docs/superpowers/README.md。
- 未获用户明确授权不执行 Git 提交、推送、合并或部署；最终输出按 AGENTS.md 格式。
```

关联：[待办清单](../checklists/2026-12-15-v3-skills-page-optimization-checklist.md) · [设计](../specs/2026-12-15-v3-skills-page-optimization-design.md) · [计划](../plans/2026-12-15-v3-skills-page-optimization.md) · [实现说明](../implementation/2026-12-15-v3-skills-page-optimization-implementation-design.md) · [进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)
