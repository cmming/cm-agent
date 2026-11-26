# V3 底部项目操作方式实现说明

日期 2026-11-24 · 修订 R0 · 模式 `mode=default`

- T0 `chat.html` 中项目操作方式下拉已移入 `chatForm`，样式复用 Agent 控件的布局并以琥珀色提示。
- T1 `chat-workspace.js` 的右侧设置布局仅管理原设备控件及提示。项目文件仍由原文件标签承载。发送读取原 `v3UnifiedProjectMode`。
- T2 V3 入口统一预载更新后的布局脚本与样式。控制台资源回归约束选择器的唯一性、输入栏位置与原选项。

## 关联文档

- [清单](../checklists/2026-11-24-v3-composer-project-mode-checklist.md)
- [提示词](../prompts/2026-11-24-v3-composer-project-mode-prompt.md)
- [设计](../specs/2026-11-24-v3-composer-project-mode-design.md)
- [计划](../plans/2026-11-24-v3-composer-project-mode.md)
- [账本](../progress/2026-11-24-v3-composer-project-mode-ledger.md)
