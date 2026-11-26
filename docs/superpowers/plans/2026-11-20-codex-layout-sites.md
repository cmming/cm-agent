# Codex 式 Sites 工作区实施计划

日期：2026-11-20；主题：`codex-layout-sites`；修订：R0；工作模式：`mode=default`；任务：T0～T4。

1. **T0：核对基线。** 按仓库规则优先使用 CodeGraph，再复核其未覆盖的 V2 HTML、模块 POM 和 README。核对项目会话、文件引用、审批、设备配对语义，记录事实与预览边界；不读取敏感配置值。
2. **T1：完成聊天主区。** 在 `F:/java/cm-agent-sites/cm-agent-codex-20261120/dist/` 编写 `index.html`、`style.css`、`app.js`，采用设计 D1～D4 的布局。实现示例会话切换、新建、输入、发送、停止和可折叠上下文，并使文本渲染安全、键盘焦点可辨认。
3. **T2：接入管理页。** 由 `manage.js` 提供能力总览、Agent、模型、工具、技能、运行、审计和设备的示例页面；导航切换后保持当前入口清楚，筛选和详情可操作。每页标示示例，不模拟真实成功响应。
4. **T3：集中验证。** 对 JavaScript 执行语法检查；核对 composition 防误发保护，并明确真实中文输入法未单独验收的证据边界；在真实浏览器中集中检查桌面和窄屏，验证无全页横向溢出、消息阅读和输入、会话切换、停止、审批及管理入口。对观察到的缺陷集中修正，并核对最终截图与行为。此范围不涉及 Java 或数据库验证。
5. **T4：精确发布与交付。** 复用独立 Site 的 `.openai/hosting.json` 身份，通过 Sites 源码助手同步并打包匹配源码；以私有受众保存和部署，非终态时查询同一部署。核验六份文档链接，把实际命令、结果、限制和源码/版本对应关系写入账本。

依赖：T1、T2 依赖 T0；T3 依赖 T1、T2；T4 依赖 T3。实现与验证可以由边界明确的协作任务并行进行，发布仍由拥有 Site 身份的主任务统一执行。

必要约束：保护原有无关修改；不提交主仓库；不改业务接口、数据库、运行 profile 或凭据；失败时保留实际证据并说明影响，不降低门禁。业务行为和发布说明均不变化，因此不安排生产发布说明变更。

关联：[清单](../checklists/2026-11-20-codex-layout-sites-checklist.md) · [提示词](../prompts/2026-11-20-codex-layout-sites-prompt.md) · [设计](../specs/2026-11-20-codex-layout-sites-design.md) · [实现说明](../implementation/2026-11-20-codex-layout-sites-implementation-design.md) · [账本](../progress/2026-11-20-codex-layout-sites-ledger.md)
