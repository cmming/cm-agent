# V3 聊天页「文件与资料」第三期任务清单

- 工作包标识：`2026-12-01-v3-chat-files-panel-phase3`
- 关联设计：[`2026-12-01-v3-chat-files-panel-phase3-design.md`](../specs/2026-12-01-v3-chat-files-panel-phase3-design.md)
- 执行计划：[`2026-12-01-v3-chat-files-panel-phase3.md`](../plans/2026-12-01-v3-chat-files-panel-phase3.md)
- 实时状态与验证结果唯一真源：[`2026-12-01-v3-chat-files-panel-phase3-ledger.md`](../progress/2026-12-01-v3-chat-files-panel-phase3-ledger.md)

## 任务拆解与验收标准

| 编号 | 模块 | 任务内容 | 依赖 | 验收标准 |
|---|---|---|---|---|
| `T1` | Core & 后端支柱 A | 实现 `ProjectFileReferenceValidator`、扩展 `SendMessageRequest`（`referencedPaths`）与 `ConversationPromptComposer`，接入同步/流式/项目发送入口 | 无 | 合法相对路径去重保序并生成受控只读路径提示（不预读正文）；遍历/绝对路径/排除文件（`.git`/`.env` 等）、超 8 个或非项目/配对设备场景均返回 `400` + `errorId`，响应与日志不泄露非法原始路径 |
| `T2` | Core & 后端支柱 B (`D1`) | 解耦 `AgentRunRequest` 固定 Agent 项目与参考快照互斥；打通项目会话创建/改绑/运行冻结/准备/审批续期/清理/预览全链路，保持零 DB 迁移与协议 `4`/`5` 不变 | `T1` | 项目会话默认 `NONE`（不继承 `DEFAULT`）；支持 `SELECTED` 与 `IMPORTED` 创建、空会话改绑、首发后锁定、运行期与 `projectContext` 并存、审批恢复/清理及只读预览；原 3 参 `WorkspaceContextService#prepare` 降级保护与既有安全单测 100% 通过 |
| `T3` | 前端支柱 A | `project-file-preview.js` 增加项目文件预览「引用到对话」按钮；`chat.html` / `chat-workspace.css` / `chat-workspace.js` / `chat-navigation.js` / `app.js` 实现输入区引用芯片栏与 `referencedPaths` 发送 | `T1` | 预览可读项目文件时可一键添加 `@path` 芯片（去重、可删、可清空、上限 8 个，绝不粘贴正文）；切会话/选配对设备/提交确认后自动清空；请求载荷正确附带 `referencedPaths` |
| `T4` | 前端支柱 B (`D1`) | `console-core.js` / `app.js` / `chat-workspace.js` / `chat-workspace.css` / `project-file-preview.css` 启用项目会话双槽位「项目文件 + 项目外额外参考资料」配置与只读预览，更新弹出菜单与页内搜索 | `T2`, `T3` | 项目会话工作台同时呈现项目文件浏览器与项目外额外参考资料区；移除“将在后续版本开放”提示；本地项目草稿及带 Agent 项目会话可选择登记目录或导入快照并在右侧预览，历史原生无 Agent 项目会话显示清晰只读说明；普通会话 `D2` 锁定语义保持不变 |
| `T5` | 缓存、测试与文档 | 同步全部 11 个 V3 HTML 缓存版本与 `docs/design/console-v3/DESIGN.md`；补充后端单测/MockMvc 测试与前端 Node/Resource 测试；启动本地预览执行视觉巡检并归档实现说明、账本与索引 | `T1`–`T4` | Node JS 测试、`ConsoleResourceTest`、`cm-agent-core`、 targeted `cm-agent-server` 单测与 MockMvc 测试全绿；本地 1440×900 视觉巡检无 console/HTTP 报错且无布局重叠；六件套与 `docs/superpowers/README.md` 齐备 |
