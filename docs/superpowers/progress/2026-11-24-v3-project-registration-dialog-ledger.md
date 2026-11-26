# V3 新建项目弹窗验收账本

日期 2026-11-24 · 修订 R0 · 模式 `mode=default`

Git 基线 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`。本次范围为左侧入口打开的“新建项目”弹窗。未提交，未部署。

| 任务 | 状态 | 依据 |
| --- | --- | --- |
| T0 | 完成 | 表单布局已实现，桌面宽 450px。 |
| T1 | 完成 | 关闭、取消、目录票据与创建在隔离浏览器中验证。 |
| T2 | 完成 | 控制台回归、桌面、手机和共用入口均通过。 |

## 验证证据

- `node --check` 校验导航脚本，控制台 `node --test` 283 项通过。JDK 21.0.11 下 `mvn -q -pl cm-agent-console -am test` 19 项通过。
- 桌面浏览器确认标题关闭回焦、取消、文件夹状态到达后允许填写与创建。隔离服务确认创建提交携带可用目录票据，侧栏出现验收项目。
- 390×844 与 320×720 的浏览器测得弹窗宽度 362px、292px，页脚按钮可见。初始焦点在选择目录，Esc 关闭后回到项目加号。V3 Agent 管理页使用同一个模板。
- 本轮使用隔离接口夹具验证前端交互，实际 Windows 系统窗口未在本轮打开。生产服务未替换。

## 关联文档

- [清单](../checklists/2026-11-24-v3-project-registration-dialog-checklist.md)
- [提示词](../prompts/2026-11-24-v3-project-registration-dialog-prompt.md)
- [设计](../specs/2026-11-24-v3-project-registration-dialog-design.md)
- [计划](../plans/2026-11-24-v3-project-registration-dialog.md)
- [实现说明](../implementation/2026-11-24-v3-project-registration-dialog-implementation-design.md)
