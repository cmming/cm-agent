# V3 技能管理页优化实现说明

2026-12-15 · `v3-skills-page-optimization` · R1 · `mode=default` · T0–T7 · `scale=full`

## 实际改动

本包按 R1 确认顺序完成 `T3 → T2（与 Codex T4 合并）→ T1 → T6 → T4 → T5 → T7` 全部优化项（O1–O11），本包自身**零后端改动、零数据库迁移**，且保持 V2 兼容。

- **[skills.html](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/skills.html)**：
  - 页头增加首屏主按钮 `#openSkillImportBtn`，移除左栏底部窄 `<details id="skillImport">`，新增宽敞原生 `<dialog id="skillImportDialog">`（“上传 ZIP 包”与“从 Codex 读取”双页签，保留 `#skillUploadForm` 与 `#skillFile`）及统一确认弹窗 `<dialog id="skillConfirmDialog">`。
  - 技能列表头部下方新增搜索框 `#skillSearchInput`、状态筛选 `#skillEnabledFilter` 及底部分页条 `#skillListPagination`。
- **[skills.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/skills.js)**：
  - **T3（O5）**：新增 `preflightStatusLabel` / `preflightItemStatusLabel`，在预检区渲染完整 `PreflightView.items` 明细（含错误编号），统一试运行与预检文案中文化（保留 `GLOSSARY.md` 中 `Run` 术语）。
  - **T2（O2、O6 + Codex T4）**：挂载时请求 `/api/skills/capabilities`，格式化展示 ZIP/文件数/`SKILL.md`/扩展名限制；在新建与升级上传前执行客户端扩展名与大小预检；`enabled=false` 时降级禁用写入入口；实现宽敞导入弹窗与 Codex 分组扫描/确认忽略/批量导入流程。
  - **T1（O1）**：改造 `reload()` 支持搜索、启用筛选与分页（默认无筛选首屏仍请求 `/api/skills?page=0&size=50` 兼容既有单测），区分空数据与无匹配空态并提供一键清空筛选。
  - **T6（O3、O8、O10、O11）**：将受控资源区重构为可筛选、限高独立滚动目录 + 右侧预览分栏（窄屏与 `960×640` 自动切为紧凑单栏），默认直接渲染 `Detail.content`（`SKILL.md` 正文）、展示资源 `byteLength` 与复制按钮、加入独立 `resourceRequestSeq` 竞态保护与 `aria-pressed` 语义状态，并在候选/正式并存时提供版本只读切换；新增窄屏选中自动滚入详情与顶部「← 返回技能列表」按钮；依赖映射工具下拉补充类型与短 ID 辨识及超 100 条上限提示。
  - **T4（O9）**：`select()` 先挂载骨架与默认资源，再并行执行依赖映射与版本历史拉取；通过 `viewStateBySkill` 在写操作局部刷新后保留试运行输入、Agent 选择、`<details>` 展开态与当前资源预览；补充依赖、回滚、发布与启停就近结果反馈。
  - **T5（O4、O7）**：接入 `GET /api/skills/{id}/versions/diff` 纯文本安全渲染候选/历史版本与正式版本的指令和资源差异；详情元数据展示 `Detail.boundAgentCount`；使用 `<dialog id="skillConfirmDialog">` 统一发布、回滚与停用确认（停用弹窗展示绑定 Agent 影响数，V2 回退 `window.confirm`）。
- **[sandbox-endpoints.js](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v2/assets/sandbox-endpoints.js)**：为「技能与发布 / 沙箱端点」双页签补齐 `ArrowLeft`/`ArrowRight`/`Home`/`End` 键盘导航与 roving `tabIndex`。
- **[compatibility.css](../../../cm-agent-console/src/main/resources/META-INF/resources/console/v3/assets/compatibility.css)** 与全站 22 个 V2/V3 HTML 页面：补齐弹窗、筛选条、分页栏、资源分栏预览、版本差异、确认弹窗与预检明细 V3 令牌样式（无 V2 蓝色残留），并统一同步 `skills.js?v=2.2.0`、`sandbox-endpoints.js?v=1.2.0`、`compatibility.css?v=3.3.0`。
- **测试与文档**：扩展 [skills.test.cjs](../../../cm-agent-console/src/test/js/skills.test.cjs) 与 [sandbox-endpoints.test.cjs](../../../cm-agent-console/src/test/js/sandbox-endpoints.test.cjs)；同步 [ConsoleResourceTest.java](../../../cm-agent-console/src/test/java/com/cmagent/console/ConsoleResourceTest.java)（声明 `replacedSkillsBindings = Set.of("skillImport")` 与新 V3 绑定断言）及 [v3-frontend-optimization.test.cjs](../../../cm-agent-console/src/test/js/v3-frontend-optimization.test.cjs)；更新 [docs/release-notes.md](../../release-notes.md) 与 [docs/superpowers/README.md](../README.md)。

## 与设计的差异

与 R1 设计一致，新增两项细节优化：
1. `.skill-resource-split` 响应式收单栏断点由 `900px` 提前至 `1120px`，确保 `960×640` 最小窗口下预览区获得完整宽度（经实机验证无横向溢出且操作舒展）；
2. 窄屏（`390×844`）在页面顶部已有报错横幅且 `scrollTop=0` 场景下，浏览器 `scrollIntoView` 会受上方横幅占位影响使详情顶部落在视口靠下区域（点击进入时焦点仍正确移至详情标题，返回列表按钮正常可用），后续如继续精细化移动端滚动可考虑显式 `scrollTo` 计算顶栏偏移。

关联：[待办清单](../checklists/2026-12-15-v3-skills-page-optimization-checklist.md) · [设计](../specs/2026-12-15-v3-skills-page-optimization-design.md) · [计划](../plans/2026-12-15-v3-skills-page-optimization.md) · [执行提示词](../prompts/2026-12-15-v3-skills-page-optimization-prompt.md) · [进度账本](../progress/2026-12-15-v3-skills-page-optimization-ledger.md)
