# V3 技能管理页优化点分析设计

2026-12-15 · `v3-skills-page-optimization` · R1 · `mode=default` · T0–T7 · `scale=full`

## 背景与目标

- 需求原文：分析 `/console/v3/skills.html`（技能管理）是否存在其它优化点；R1 已获用户授权先与[技能管理支持从 Codex 读取](2026-12-15-skill-codex-import-design.md)合并导入入口并按推荐顺序启动实施。
- “其它”指除 Codex 技能读取之外的页面优化；两者共改 `skills.html`、`skills.js` 与样式，R1 统一由本包 **T2** 与 Codex 工作包 **T4** 合并落地宽敞导入弹窗 `<dialog id="skillImportDialog">` 及共享 `/api/skills/capabilities` 能力模块。
- 非目标：不重做技能发布治理（候选→预检→试运行→发布）的业务规则；不改后端权限、多租户与数据模型；不处理 V3 全局外壳的跨页性能（仅记录为后续建议）。

## 修订差异（R0 → R1，2026-12-15）

| 差异 | 类别 | 调整前后 | 来源或依据 | 影响 | 采用状态 |
|---|---|---|---|---|---|
| C1 | 调整 | 确认将本包 **T2**（能力接入 + 宽敞导入弹窗）与[从 Codex 读取](2026-12-15-skill-codex-import-design.md) T4 合并实施，并正式启动编码 | 用户指令“1 先合并再启动编码” | T2、决定 D1/D5 | 已采用 |
| C2 | 调整 | 确认推荐执行顺序：`T3（预检明细与中文枚举） → Codex 后端（T1–T3）+ 合并前端 T2/Codex T4 → T1（列表搜索/筛选/分页） → T6（多资源预览与窄屏可访问性） → T4（并行加载/局部刷新/就近反馈） → T5（版本差异与统一确认） → T7（联合全量验证与三视口实机复核）` | 用户指令“2、按照顺序执行” | 计划与任务推进顺序 | 已采用 |
| C3 | 澄清 | 明确更新共享脚本与样式缓存版本参数时，须同步所有引用该资源的 V2/V3 页面与 `ConsoleResourceTest` | 2026-12-15 源码核对 `ConsoleResourceTest.java` | T2–T7 | 已采用 |

## 分析范围与证据等级

- **静态证据**：核对 [skills.html](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/skills.html)、[v2/skills.html](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/skills.html)、共享脚本 [skills.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js) 与 [sandbox-endpoints.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/sandbox-endpoints.js)、`compatibility.css`、`skills.test.cjs`、`ConsoleResourceTest.java`，以及后端 [SkillController](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillController.java)、[SkillResponses](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillResponses.java)、[SkillQueryService](../../../cm-agent-server/src/main/java/com/cmagent/server/service/SkillQueryService.java)、[SkillDefinition](../../../cm-agent-core/src/main/java/com/cmagent/core/domain/SkillDefinition.java) 与 [GLOSSARY.md](../../../GLOSSARY.md)。
- **实机证据**：在本地运行实例（`http://localhost:8080/console/v3/skills.html`）以用户授权的本地管理员会话完成只读浏览器审查，覆盖 `1440×900`、`960×640`、`390×844` 三种视口，全程未执行任何写入操作。
  - 当前实例数据：6 个技能（仅发布：`docx-stdlib`、`docx`、`sandbox-smoke-test`；含候选：`pptx`、`pdf`、`brainstorming`，其中 `pptx` 含 56 个受控资源）与 1 个默认沙箱端点。
  - 基线未覆盖分支：0 条技能列表空态、含工具依赖声明的映射交互、实时预检失败态、非本地高延迟网络体感（实施阶段以单测与夹具补齐）。

## 页面现状

- V3 技能管理页由 `sandbox-endpoints.js` 动态插入双页签（`role="tablist"`：「技能与发布」与「沙箱端点」），默认展示「技能与发布」。
- 「技能与发布」采用左右双栏：左侧为技能列表（`1440×900` 宽 `300px`、`960×640` 宽 `240px`），底部折叠嵌套 `<details id="skillImport">`；右侧为详情区（`1440×900` 宽 `794px`、`960×640` 宽 `386px`）。
- 业务脚本 [skills.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js) 共 579 行，由 V2 与 V3 页面共用。实机三视口均无控制台报错、无横向滚动条。

## 优化点清单

| 编号 | 现象与证据 | 影响与建议 | 优先级 | 证据等级 | 归属任务 |
|---|---|---|---|---|---|
| O1 | 列表固定请求 `page=0&size=50`（[skills.js#L88](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L88)），无搜索、启用筛选与分页；后端 `GET /api/skills` 已支持 `q`、`enabled`、`page`、`size` | 超过 50 个技能后不可达，也无法按名称快速定位。增加搜索、启用状态筛选与分页/加载更多，默认无筛选仍兼容 `/api/skills?page=0&size=50` | 高 | 静态 | T1 |
| O2 | 页面从未调用 `GET /api/skills/capabilities`；实机确认导入与升级区未展示大小/文件数/扩展名限制，写入关闭无降级提示 | 接入能力接口，展示真实限制、客户端预检大小与扩展名、功能关闭禁用并说明（与 Codex 读取共享） | 高 | 静态 + 实机确认 | T2 |
| O3 | 受控资源区平铺过长且预览缺竞态保护：实机 `pptx` 56 个资源按钮占约 `1500px`（窄屏详情 `4250px`），`290px` 预览框被挤在底部且点击不滚入；[skills.js#L516-L522](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L516-L522) 无请求票据与加载态；`Detail` 已返回 `content` 与 `byteLength` 未利用 | 改为可筛选、限高独立滚动目录 + 预览分栏，默认渲染 `SKILL.md`（复用 `Detail.content`）、展示 `byteLength` 与复制按钮、加竞态票据与加载态 | 高 | 静态 + 实机确认 | T6 |
| O4 | 后端已提供 `GET /api/skills/{id}/versions/diff`（[SkillResponses.VersionDiff](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillResponses.java#L117-L122)），前端未使用 | 发布与回滚前提供“与正式版本对比”安全文本差异视图 | 高 | 静态确认 | T5 |
| O5 | 预检仅展示状态枚举丢弃 `PreflightView.items`（[skills.js#L259-L260](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L259-L260)、[L575](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L575)）；试运行与预检多处直接拼接英文枚举原文（[L260](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L260)、[L358](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L358)、[L452](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L452)）；保留 `GLOSSARY.md` 中 `Run` 术语 | 渲染完整预检明细，统一走中文状态映射函数（速赢首步） | 高 | 静态确认 | T3 |
| O6 | 导入入口藏在窄左栏底部：实机 `#skillImport` 在 `1440×900` 位于 `y≈1001`、`960×640` 位于 `y≈757`（首屏折线以下），展开表单仅 `206px` 宽 | 提升为 V3 首屏主按钮触发宽敞 `<dialog id="skillImportDialog">`，并列承载“ZIP 包导入”与“从 Codex 读取”；V2 保持原 `#skillImport` | 高 | 实机确认 | T2 |
| O7 | 关键操作确认与影响提示不一致：发布无确认（[L462](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L462)）、回滚用原生 `window.confirm`（[L235](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L235)）、停用无确认；后端 [Detail](../../../cm-agent-server/src/main/java/com/cmagent/server/web/SkillResponses.java#L139-L140) 已直接返回 `boundAgentCount` | 统一 V3 风格确认弹窗，详情与停用/回滚确认展示 `boundAgentCount` | 中 | 静态确认 | T5 |
| O8 | 窄屏导航与可访问性缺口：`390×844` 选中技能不自动滚入详情（需下滑约 `743px`）且无返回列表入口；资源按钮缺 `aria-pressed`；双页签（[sandbox-endpoints.js#L234-L247](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/sandbox-endpoints.js#L234-L247)）缺键盘左右方向键切换 | 窄屏选中自动滚入详情并聚焦标题、提供返回列表按钮；补齐资源按钮 ARIA 与双页签方向键 | 中 | 静态 + 实机确认 | T6 |
| O9 | 详情串行请求瀑布、整块重绘丢状态与反馈远离操作点：[skills.js#L179-L250,L494](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L179-L250) 串行等待后挂载；写操作整块重绘清空试运行输入/折叠/预览；`#skillPageStatus` 位于页签上方通栏 | 详情子请求并行加载与分区渐进渲染，操作后尽量保留输入与展开状态，增加就近结果反馈 | 中 | 静态 + 实机确认位置 | T4 |
| O10 | 依赖映射工具下拉固定取前 100 条（[L188](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js#L188)），仅显示 `tool.name` | 超上限显式提示，选项附类型或短标识区分重名，无工具时给出跳转工具治理提示 | 低 | 静态 | T6 |
| O11 | 多版本资源只读切换：已核实 `currentVersionId` 语义无误；双版本并存时资源区可提供候选/正式版本切换 | 候选与正式并存时允许在资源区切换查看对应版本全文 | 低 | 静态确认 | T6 |
| O12 | `skills.js` 与样式长期结构拆分 | 在 T4/T5 中渐进拆分子渲染函数，大规模模块化留作后续 | 后续 | 静态确认 | 后续建议 |
| O13 | V3 外壳首屏静态资源约 `1.27 MiB`（31 个请求） | 跨页外壳问题，另立性能优化工作包 | 后续 | 静态 + 实机实测 | 后续建议 |

## 决定记录

D1、D5 已由 R1 用户指令明确确认替代原自主假设；其余保持默认模式自主采用。

| 编号 | 问题 | 候选选项 | 状态 | 用户选择 | 影响 |
|---|---|---|---|---|---|
| D1 | 产出与实施范围（R1 更新） | 只分析；先合并工作包再按序启动实施 | **用户已确认（R1 替代 R0）** | 1 先合并再启动编码；2 按推荐顺序执行 | T1–T7 进入业务实施阶段 |
| D2 | 优先级判据 | 按改动量；按用户影响、实机痛点与治理风险 | 自主采用：按用户影响、实机痛点与治理风险 | 无 | 高优聚焦多资源、导入空间、列表与发布治理 |
| D3 | 本包是否新增后端接口 | 优先复用现有接口；扩展后端 | 自主采用：本包零后端改动、零迁移（Codex 读取后端由 `skill-codex-import` 承接） | 无 | 充分复用已有接口字段 |
| D4 | V2 兼容策略 | 允许 V2 同步改版；保持 V2 既有行为不变 | 自主采用：保持 V2 既有行为不变，新增交互以 V3 元素存在为前提 | 无 | 共享脚本改动须补 V2 回归并同步缓存参数 |
| D5 | 与 Codex 导入工作包协调（R1 更新） | 各自塞入窄左栏；合并为 T2 宽敞导入弹窗 + 共享能力模块 | **用户已确认（R1 替代 R0）** | 先合并再启动编码 | T2 与 Codex 工作包 T4 合并为一个 `<dialog id="skillImportDialog">` |
| D6 | 文案中 `Run` 术语处理 | 全部改译；遵循 `GLOSSARY.md` 保持一致 | 自主采用：保留 `Run` 一致，消除英文枚举原文泄漏 | 无 | 不与既有术语与单测冲突 |

## 验收标准

- 优化项 O1–O11 全部落盘并通过前端单测与控制台模块测试，不破坏 V2 既有行为与现有 392 行单测契约。
- 实施后在登录态三视口（`1440×900`、`960×640`、`390×844`）完成实机复核，覆盖宽敞导入弹窗、多资源 `pptx`、窄屏导航与 V2 页面。
- 所有实时状态与验证证据只记[进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)。

关联：[待办清单](../checklists/2026-12-15-v3-skills-page-optimization-checklist.md) · [计划](../plans/2026-12-15-v3-skills-page-optimization.md) · [执行提示词](../prompts/2026-12-15-v3-skills-page-optimization-prompt.md) · [实现说明](../implementation/2026-12-15-v3-skills-page-optimization-implementation-design.md) · [进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)
