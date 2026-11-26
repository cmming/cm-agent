# V3 底部项目操作方式实施计划

日期 2026-11-24 · 修订 R0 · 模式 `mode=default`

1. T0 将 `chat.html` 的原选择器移入输入控件行，复用下拉样式并在 `chat-workspace.css` 设置颜色及窄屏约束。
2. T1 清理 `chat-workspace.js` 中旧右栏布局耦合，确认已有请求体、Agent 与设备逻辑继续按真实会话来源工作。
3. T2 统一预载版本，运行控制台测试及隔离浏览器验收。更新使用说明、视觉规范及发布说明，证据写入账本。

## 关联文档

- [清单](../checklists/2026-11-24-v3-composer-project-mode-checklist.md)
- [提示词](../prompts/2026-11-24-v3-composer-project-mode-prompt.md)
- [设计](../specs/2026-11-24-v3-composer-project-mode-design.md)
- [实现说明](../implementation/2026-11-24-v3-composer-project-mode-implementation-design.md)
- [账本](../progress/2026-11-24-v3-composer-project-mode-ledger.md)
