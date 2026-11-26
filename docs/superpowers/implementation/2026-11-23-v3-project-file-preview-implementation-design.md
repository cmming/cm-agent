# V3 右侧项目文件预览实现说明

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

- T0 `project-file-preview.css` 为文件标签提供右列文件索引与左列脱敏文本预览，窄面板将文件索引置顶。目录、筛选、文件搜索、分页与项目管理入口位于同一标签。
- T1 `project-file-preview.js` 使用现有同源请求客户端，按项目来源选择本机 API 或设备任务。版本核对和响应形状校验在显示正文前完成。请求错误使用静态文案，展示已有错误码及相关编号。
- T2 `chat-workspace.js` 与共享应用把文件视图绑定到活动项目。换项目或离页会中止旧读取、清空 DOM。各 V3 入口共同预载模块及样式。控制台回归覆盖来源标头、设备请求原编号、片段版本与错误文本脱敏。

## 关联文档

- [清单](../checklists/2026-11-23-v3-project-file-preview-checklist.md)
- [提示词](../prompts/2026-11-23-v3-project-file-preview-prompt.md)
- [设计](../specs/2026-11-23-v3-project-file-preview-design.md)
- [计划](../plans/2026-11-23-v3-project-file-preview.md)
- [账本](../progress/2026-11-23-v3-project-file-preview-ledger.md)
