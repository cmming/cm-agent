# V3 技能管理页优化实施计划

2026-12-15 · `v3-skills-page-optimization` · R1 · `mode=default` · T0–T7 · `scale=full`

按 R1 用户确认的顺序分批实施：**T3 →（Codex 后端 T1–T3 + 本包 T2 与 Codex T4 合并）→ T1 → T6 → T4 → T5 → T7**。本文件只描述实施方法与预期验证命令，执行结果与实时状态写入[进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)。

## 阶段 0（T0）：分析与 R1 合并修订

- 完成现状静态分析、三视口只读实机审查及 R1 合并修订，运行 `validate_workpack.py --strict` 确认两份工作包一致性。

## 阶段 1（T3）：预检明细与枚举文案中文化（O5）

1. 在 `cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js` 新增预检汇总与预检项状态的中文标签函数，替换 L260、L358、L452 等处的英文枚举直出，复用 `trialStatusLabel` 并保留 `GLOSSARY.md` 中的 `Run` 术语。
2. 在结构预检结果区渲染 `checked.items` 明细列表（依赖键、必需/可选、状态中文、脱敏原因/建议动作），失败项高亮展示。
- 预期验证：`node --check cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js`、`node --test cm-agent-console/src/test/js/skills.test.cjs`。

## 阶段 2（T2 + Codex T4 合并）：能力接入与宽敞导入弹窗（O2、O6）

> 前置：按 [从 Codex 读取计划](2026-12-15-skill-codex-import.md) 完成 Codex 后端 T1–T3（配置、源服务、REST 接口与 `capabilities.codexImport`）。

1. 在 `skills.js` 实现共享能力加载模块，挂载时调用 `GET /api/skills/capabilities`，失败时静默降级不阻断页面；将限制数值格式化展示于导入弹窗及详情内“上传新版本”，在客户端先校验 ZIP 扩展名与大小；`enabled=false` 时禁用写入入口并提示原因。
2. 在 `console/v3/skills.html` 列表顶部/页头新增显眼「导入技能」主按钮，并新增原生 `<dialog id="skillImportDialog">` 宽敞导入弹窗（内设“ZIP 包导入”与“从 Codex 读取”双页签，保留 `#skillUploadForm` 与 `#skillFile`）；V2 `skills.html` 保持原左栏 `#skillImport` 不变。
3. 在弹窗“从 Codex 读取”页签内接入 `GET /api/skills/codex-source/skills` 与 `POST /api/skills/codex-source/imports`，按用户技能与默认折叠的 `.system` 系统技能分组展示，支持逐条确认忽略（`HIGH` 强提示）、批量导入、逐条结果与 `errorId` 展示及导入后刷新并选中。
4. 在 `console/v3/assets/compatibility.css` 补齐导入弹窗与 Codex 列表样式，保证 `1440×900`、`960×640`、`390×844` 均无溢出。
- 预期验证：`node --check`、扩展 `skills.test.cjs` 覆盖能力限制、超限拦截、功能关闭、Codex 列表/确认/导入与 V2 回退。

## 阶段 3（T1）：列表搜索、筛选与分页（O1）

1. 在 `console/v3/skills.html` 技能列表头部下方新增搜索输入、启用状态筛选（全部 / 已启用 / 未启用）与分页控制区。
2. 在 `skills.js` 改造 `reload()`：默认无筛选第 0 页仍请求 `/api/skills?page=0&size=50` 保持兼容；有筛选或翻页时透传 `q`/`enabled`/`page`/`size`，以请求票据防迟到响应覆盖，区分“尚未导入技能”与“无匹配技能”空态。
3. 在 `compatibility.css` 补齐筛选条与分页栏样式。
- 预期验证：`node --check`、扩展 `skills.test.cjs` 覆盖搜索、筛选、翻页、空匹配与竞态保护。

## 阶段 4（T6）：受控资源区重构、窄屏引导与可访问性（O3、O8、O10、O11）

1. 受控资源区重构：改为“可过滤、限高独立滚动的资源目录 + 预览面板”（宽屏左右分栏、窄屏上下紧凑布局），默认展示 `SKILL.md`（复用 `Detail.content`），列表显示 `byteLength`，预览区提供路径头部与“复制内容”按钮；点击资源时加独立 `resourceTicket` 竞态保护与加载态；候选与正式并存时提供版本只读切换。
2. 窄屏与可访问性：资源按钮补 `aria-pressed`；窄屏单栏点击技能后平滑滚入详情并聚焦标题，详情顶部新增“返回技能列表”快捷按钮；在 `console/v2/assets/sandbox-endpoints.js` 为双页签补 `ArrowLeft`/`ArrowRight`/`Home`/`End` 键盘切换。
3. 依赖映射工具下拉（O10）：超 100 条显式提示，选项附类型或短标识，无可用工具时提示前往工具治理页。
- 预期验证：`node --check` 覆盖 `skills.js` 与 `sandbox-endpoints.js`；扩展 `skills.test.cjs` 与 `sandbox-endpoints.test.cjs`。

## 阶段 5（T4）：详情并行加载、局部刷新与就近反馈（O9）

1. 拆分 `skills.js` 中 `select()` 的渲染职责，先挂载详情头部、元数据、升级区与默认资源区，再通过 `Promise.allSettled` 并行拉取 `/dependencies` 与 `/versions`（按需拉取 `/api/tools`），分别填充区块并受同一票据保护。
2. 写操作（启停、保存映射、上传候选、发布、回滚）完成后优先局部刷新并尽量保留试运行输入、未受影响的 `<details>` 展开态与当前资源选择；关键操作邻近展示就近反馈并保留顶部汇总。
- 预期验证：运行 `skills.test.cjs` 全量既有竞态测试并补充并行隔离、状态保留测试。

## 阶段 6（T5）：发布治理增强：版本差异与统一确认（O4、O7）

1. 在发布工作区及版本历史中接入 `GET /api/skills/{id}/versions/diff`，以纯文本安全方式渲染指令与资源变更（禁止 `innerHTML` 拼装）。
2. 在详情元数据展示 `Detail.boundAgentCount`；使用 V3 原生 `<dialog>` 统一确认弹窗替代 `window.confirm` 回滚确认，并为“发布当前候选”与“停用技能”补齐确认弹窗（停用弹窗提示当前 `boundAgentCount` 与永久撤销旧快照影响）。
- 预期验证：扩展 `skills.test.cjs` 覆盖版本差异转义渲染、确认取消/提交分支与 `boundAgentCount` 展示。

## 阶段 7（T7）：全量测试、缓存版本同步、三视口实机复核与收口

1. 递增改动的 `skills.js`、`sandbox-endpoints.js`、`compatibility.css` 版本参数，同步所有引用它们的 V2/V3 HTML 页面及 `cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java`。
2. 切换 JDK 21 后执行全量测试：
   - `node --check` 覆盖全部改动 JS
   - `node --test cm-agent-console/src/test/js/*.test.cjs`
   - `mvn -pl cm-agent-console test`
   - `mvn -pl cm-agent-server -am test`
   - `git diff --check`
3. 在登录态本地实例上执行三视口（`1440×900`、`960×640`、`390×844`）与 V2 页面实机验收（含宽敞导入弹窗、夹具 Codex 导入、56 资源 `pptx` 预览、窄屏导航与差异视图）。
4. 更新 `docs/release-notes.md`、`docs/configuration.md`、`docs/application-custom-reference.yml` 与 `docs/superpowers/README.md`，运行 `validate_workpack.py --strict` 校验两份工作包。

关联：[待办清单](../checklists/2026-12-15-v3-skills-page-optimization-checklist.md) · [设计](../specs/2026-12-15-v3-skills-page-optimization-design.md) · [执行提示词](../prompts/2026-12-15-v3-skills-page-optimization-prompt.md) · [实现说明](../implementation/2026-12-15-v3-skills-page-optimization-implementation-design.md) · [进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)
