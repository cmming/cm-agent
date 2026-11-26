# Codex 式 Sites 工作区执行提示词

日期：2026-11-20；主题：`codex-layout-sites`；修订：R0；工作模式：`mode=default`。

以下提示词用于继续本需求；生成或读取它不会自动执行其中的实施命令，也不增加提交、推送或部署授权。

```text
仓库为 F:/java/cm-agent。请先读取 AGENTS.md、本工作包清单、设计、计划、实现说明和账本，并核对当前实际文件与状态。
本工作包为 2026-11-20 / codex-layout-sites / R0 / mode=default。默认模式自主处理合理工程细节并记录假设，不主动征询普通方案；用户后续明确切换模式时遵循新选择。

需求：基于当前 V2 前端页面，用 Sites 生成类似 Codex 布局的独立交互预览。用户已选择“聊天工作区为主，其余管理页可切换”。
范围：T0 源码核对、T1 聊天布局交互、T2 管理页切换、T3 响应式与验证、T4 私有发布工作包。按清单依赖推进，账本是实时状态与证据的唯一入口，不用旧结果替代当前验收。

业务基线：cm-agent-console/src/main/resources/META-INF/resources/console/v2/。
独立 Site 源码：F:/java/cm-agent-sites/cm-agent-codex-20261120。
实现采用无构建 HTML/CSS/JavaScript，主要文件为 dist/index.html、style.css、app.js、manage.js。
Site project_id：appgprj_6b005dbc571081919d580c2a42d6fc07；必须复用实际清单中的该 ID，不重复注册。

保留 V2 的模型、Agent、工具、技能、运行和审计职责。左侧组织项目、会话与可切换的管理入口，中间聚焦聊天和输入，右侧按需显示文件、运行或审批上下文。所有数据和回复均明确为示例，不连接真实 CM Agent API，不运行模型、工具、终端命令，不将设备配对状态称为在线状态。
保护主仓库已有修改；不修改业务代码、数据库、运行配置或主仓库的设计基线，不读取或写入真实凭据。查代码时存在 .codegraph 则先使用 CodeGraph，无法覆盖 HTML 时再核对准确文件。新增项目文档使用中文。

验证以 JavaScript 语法检查、真实浏览器桌面与窄屏布局、菜单切换、聊天/停止/审批等局部模拟交互为主。核对 composition 防误发代码保护；真实中文输入法未单独验收须明确为证据边界，不因此声称真实输入法覆盖。此独立静态预览不需要启动 Java、JDBC、Docker 或生产服务。若预览、上传或发布失败，记录实际错误、未完成验收与继续条件，不编造通过结论。
发布遵循 Sites 技能：保护私有受众，先同步独立 Site 的精确源码，再打包、保存和部署匹配版本；原生发布结果为非终态时继续查询同一部署。主仓库提交、推送和生产业务部署不在本次授权范围。

清单：F:/java/cm-agent/docs/superpowers/checklists/2026-11-20-codex-layout-sites-checklist.md。
设计：F:/java/cm-agent/docs/superpowers/specs/2026-11-20-codex-layout-sites-design.md。
计划：F:/java/cm-agent/docs/superpowers/plans/2026-11-20-codex-layout-sites.md。
实现说明：F:/java/cm-agent/docs/superpowers/implementation/2026-11-20-codex-layout-sites-implementation-design.md。
账本：F:/java/cm-agent/docs/superpowers/progress/2026-11-20-codex-layout-sites-ledger.md。

交付前核对六份文档的修订、范围、编号和链接一致。实现说明只记录实际改动，所有状态、命令、结果、限制、提交和发布事实只写入账本。最终按仓库要求说明变更摘要、验证命令与结果、影响范围、风险和直接后续，并提供本提示词及需求问答入口。
```

关联：[清单](../checklists/2026-11-20-codex-layout-sites-checklist.md) · [设计](../specs/2026-11-20-codex-layout-sites-design.md) · [计划](../plans/2026-11-20-codex-layout-sites.md) · [实现说明](../implementation/2026-11-20-codex-layout-sites-implementation-design.md) · [账本](../progress/2026-11-20-codex-layout-sites-ledger.md)
