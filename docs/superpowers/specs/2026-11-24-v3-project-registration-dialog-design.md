# V3 新建项目弹窗设计

日期 2026-11-24 · 修订 R0 · 模式 `mode=default`

参考站第三版对应源码 `2bc7afa38ad2e609d604c35ed00d6e29235182f2`。

- T0 采用 450px 上限的表单布局。名称在上，真实目录选择在下。右上角为关闭，右下角为取消与确认。窄屏按可用宽度收敛。
- T1 系统先在服务端获取目录票据，再开放名称编辑及确认。状态紧邻目录操作。目录按钮管理选择与核对。标题关闭和取消使用同一关闭机制。
- T2 共享脚本使 V3 聊天与管理页使用同一弹窗。实际测试范围见账本。

## 关联文档

- [清单](../checklists/2026-11-24-v3-project-registration-dialog-checklist.md)
- [提示词](../prompts/2026-11-24-v3-project-registration-dialog-prompt.md)
- [计划](../plans/2026-11-24-v3-project-registration-dialog.md)
- [实现说明](../implementation/2026-11-24-v3-project-registration-dialog-implementation-design.md)
- [账本](../progress/2026-11-24-v3-project-registration-dialog-ledger.md)
