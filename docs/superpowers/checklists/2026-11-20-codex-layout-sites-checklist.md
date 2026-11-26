# Codex 式 Sites 工作区清单

- 日期：2026-11-20；主题：`codex-layout-sites`；修订：R0；工作模式：`mode=default`。
- 需求来源：用户要求基于当前 V2 页面，用 Sites 生成类似 Codex 的布局；随后明确选择“聊天工作区为主，其余管理页可切换”。
- 代码基线：`e70d9f869470e073420fccbdc5041eca9046702c`。
- 范围：独立静态交互预览、私有 Sites 发布与本工作包；不改 CM Agent 业务实现、数据库或运行配置。

| 编号 | 目标与文件线索 | 依赖 | 可观察验收条件 | 验证方式 |
|---|---|---|---|---|
| T0 | 核对当前 V2 业务与语义；源码位于 `cm-agent-console/src/main/resources/META-INF/resources/console/v2/` | 无 | 页面入口、项目会话、审批及文件引用有源码依据；配对状态不描述为在线状态 | CodeGraph 优先定位、HTML 源码与 README 复核 |
| T1 | 聊天布局与交互；独立 Site 的 `dist/index.html`、`style.css`、`app.js` | T0 | 左侧项目/会话导航，中间聊天与输入，右侧可折叠上下文；新建、切换、发送、停止、审批等示例交互可操作；示例性质可见 | 浏览器桌面操作及源码检查 |
| T2 | 管理页切换；`dist/manage.js` | T0、T1 | 能力总览、Agent、模型、工具、技能、运行、审计、设备均可切换并查看示例；交互不伪装真实 API 操作 | 菜单逐页切换及筛选/详情操作 |
| T3 | 响应式与验证；独立 Site 静态文件 | T1、T2 | 桌面与窄屏主任务可完成，无页面横向溢出；键盘焦点可见；具有 composition 防误发代码保护，真实中文输入法未单独验收的限制明确；JavaScript 语法有效 | 语法检查、代码保护核对、桌面/窄屏截图及交互检查 |
| T4 | 私有发布和工作包；Site `.openai/hosting.json` 及本组六份文档 | T3 | 精确源码打包并发布为私有 Site，得到成功结果与 URL；六份文档链接有效、职责一致 | Sites 发布结果、源码提交对应检查、文档链接检查 |

必要门禁：不得包含真实凭据、生产地址或真实设备资料；静态示例不得执行真实工具、命令或模型请求；不覆盖已有无关修改；主仓库提交与推送需要另行授权。

已知事实、设计决定和假设见设计；当前状态、验证证据和发布信息只见账本。

关联：[提示词](../prompts/2026-11-20-codex-layout-sites-prompt.md) · [设计](../specs/2026-11-20-codex-layout-sites-design.md) · [计划](../plans/2026-11-20-codex-layout-sites.md) · [实现说明](../implementation/2026-11-20-codex-layout-sites-implementation-design.md) · [账本](../progress/2026-11-20-codex-layout-sites-ledger.md)
