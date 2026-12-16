# V3 技能管理页优化待办清单

2026-12-15 · `v3-skills-page-optimization` · R1 · `mode=default` · T0–T7 · `scale=full`

## 需求来源与范围

- 需求：分析并实施 `/console/v3/skills.html` 技能管理页除 Codex 读取外的优化点（O1–O11），并在 R1 与[从 Codex 读取工作包](2026-12-15-skill-codex-import-checklist.md)合并能力模块与宽敞导入弹窗后按推荐顺序启动编码。详见[设计](../specs/2026-12-15-v3-skills-page-optimization-design.md)。
- Git 基线、实时任务状态与验证证据只记录在[进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)。
- R1 确定执行顺序：`T3 →（Codex 后端 T1–T3 + 本包 T2 与 Codex T4 合并）→ T1 → T6 → T4 → T5 → T7`。不含：V3 外壳跨页加载优化（O13）、整文件模块拆分（O12）。
- 本包自身零后端接口改动、零数据库迁移（Codex 后端改动归属 `2026-12-15-skill-codex-import`）。

## 任务表

| 编号 | 依赖 | 目标与涉及文件（路径以实施核对为准） | 验收条件与验证方法 |
|---|---|---|---|
| T0 | 无 | 静态代码分析 + 登录态三视口只读实机审查 + R1 合并修订，生成六份工作包文档并登记索引 | 六份文档齐全互链；`validate_workpack.py --strict` 无错误无警告 |
| T1 | T0（按 R1 顺序在 T2 之后实施） | 列表可达性（O1）：`skills.js` 增加搜索、启用状态筛选与分页/加载更多；`skills.html` 与 `compatibility.css` 增加控件与样式 | 超过 50 条的技能可到达；无筛选时保持 `/api/skills?page=0&size=50` 兼容；筛选透传 `q`/`enabled`/`page`/`size`；迟到响应不覆盖；含空态与单测 |
| T2 | T0、Codex 后端 T3（与 Codex T4 合并实施） | 能力接入与宽敞导入弹窗重构（O2、O6 + Codex T4）：调用 `/api/skills/capabilities` 展示限制、客户端预检大小/扩展名、写入关闭降级；V3 页头/列表顶部显眼「导入技能」按钮打开 `<dialog id="skillImportDialog">`（ZIP 上传 + 从 Codex 读取双分区）；详情“上传新版本”同步展示限制；V2 保持原 `#skillImport` | 限制数值来自接口；超限 ZIP 未发请求即提示；功能关闭时禁用并说明；能力异常不阻断页面；`1440×900` 与 `960×640` 首屏可见导入按钮且弹窗宽敞可用；单测覆盖 |
| T3 | T0（按 R1 顺序首批实施） | 预检明细与枚举中文化（O5）：`skills.js` 渲染 `PreflightView.items` 明细并统一走中文标签函数（保留 `Run` 术语） | 预检失败时展示具体失败依赖键、状态与原因；试运行与预检提示不再泄露 `PASSED`/`NOT_TRIGGERED`/`FAILED` 等英文枚举原文；单测覆盖 |
| T4 | T1、T3、T6（按 R1 顺序在 T6 之后实施） | 详情并行加载、局部刷新与就近反馈（O9）：`skills.js` 并行拉取依赖/版本历史并分区渐进渲染；写操作后尽量保留试运行输入与折叠/预览态；关键操作结果就近展示并保留顶部汇总 | 首屏不再串行阻塞发布工作区与资源区；启停、保存映射、上传后不丢失未受影响的输入与展开状态；既有竞态单测不退化并补充新增用例 |
| T5 | T4（按 R1 顺序紧随 T4 实施） | 发布治理增强（O4、O7）：接入 `GET /api/skills/{id}/versions/diff` 展示候选/回滚差异；统一 V3 `<dialog>` 确认弹窗替代原生 `window.confirm` 与无确认发布/停用；复用 `Detail.boundAgentCount` 展示绑定影响数 | 候选存在时可查看纯文本安全差异；发布、回滚、停用均有统一确认且键盘可用；详情与停用确认展示绑定 Agent 数；单测覆盖 |
| T6 | T1（按 R1 顺序在 T1 之后实施） | 受控资源区重构、窄屏引导与可访问性（O3、O8、O10、O11）：资源目录可过滤+限高独立滚动+宽屏分栏预览，默认渲染 `SKILL.md`（复用 `Detail.content`），显示 `byteLength` 与复制按钮，加预览请求竞态票据与加载态，双版本并存可切换版本；`390px` 窄屏选中自动滚入详情并聚焦标题+提供“返回列表”按钮；资源按钮补 `aria-pressed`；`sandbox-endpoints.js` 双页签补方向键；工具下拉补上限提示与辨识信息 | 56 项级多资源技能不淹没页面；快切资源无旧响应覆盖；窄屏选中自动滚入详情且无横向溢出；键盘可完成页签、列表、资源预览；单测覆盖 |
| T7 | T1–T6 与 Codex T1–T6 | 实施后联合验收、三视口实机复核、V2 回归与文档收口：递增全部引用页缓存参数并同步 `ConsoleResourceTest`；JDK 21 全量测试；三视口实机核对（含 56 资源 `pptx`、宽敞导入弹窗、窄屏滚动与 V2 页面）；更新 `docs/release-notes.md` 与索引 | 三视口无控制台报错、无横向溢出；V2 既有行为不变；`node --check`、`node --test`、`mvn -pl cm-agent-console test` 及 `validate_workpack.py --strict` 全部记录于账本 |

## 命中的 CM Agent 门禁

- **通用**：JDK 21（显式切换 `JAVA_HOME`）与 Maven 3.9+；保护工作区无关改动；敏感信息红线；收口前运行 `validate_workpack.py --strict` 并更新索引；同步更新 `docs/release-notes.md`。
- **`cm-agent-console`**：遵循 [V3 视觉规范](../../design/console-v3/DESIGN.md) 且不破坏 V1/V2 入口；`1440×900`、`960×640`、`390×844`、键盘焦点、高风险确认与中文长路径无溢出；更新缓存版本时同步所有 V2/V3 页面与 `ConsoleResourceTest`；验证 `node --check`、`node --test cm-agent-console/src/test/js/*.test.cjs`、`mvn -pl cm-agent-console test`。
- **未命中**：本包零后端改动、零数据库迁移（Codex 后端的 `cm-agent-server`/`cm-agent-api` 门禁在 `2026-12-15-skill-codex-import` 清单中独立装配）。

关联：[设计](../specs/2026-12-15-v3-skills-page-optimization-design.md) · [计划](../plans/2026-12-15-v3-skills-page-optimization.md) · [执行提示词](../prompts/2026-12-15-v3-skills-page-optimization-prompt.md) · [实现说明](../implementation/2026-12-15-v3-skills-page-optimization-implementation-design.md) · [进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)
