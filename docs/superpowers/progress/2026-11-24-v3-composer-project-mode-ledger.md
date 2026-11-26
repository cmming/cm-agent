# V3 底部项目操作方式验收账本

日期 2026-11-24 · 修订 R0 · 模式 `mode=default`

Git 基线 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`。以当前 V3 源码及前次文件预览为本轮工作树起点。未提交，未部署。

| 任务 | 状态 | 依据 |
| --- | --- | --- |
| T0 | 完成 | 选择器已位于底部 Agent 旁。 |
| T1 | 完成 | 原字段读取与设备显示条件经过验证。 |
| T2 | 完成 | 控制台回归和桌面、390px、320px 浏览器均通过。 |

## 验证证据

- `node --check` 校验布局脚本，控制台 `node --test` 283 项通过。JDK 21.0.11 下 `mvn -q -pl cm-agent-console -am test` 19 项通过。相关源码与说明通过 `git diff --check`。
- 1440px 浏览器检查选择器位于 `chatForm` 中且在正文输入框下方。切换到“操作前询问”后实际提交到隔离 SSE 夹具，原始会话回读确认 `ASK_ON_EFFECT`。独立会话、当前选中配对设备和设备项目正确隐藏此选择器。
- 390×844、320×720 分别测得页面宽度 390px、320px，选择器可见且无横向溢出。
- 本轮浏览器用隔离接口夹具，验收服务已关闭。未涉及实际设备操作、数据库集成或服务部署。

## 关联文档

- [清单](../checklists/2026-11-24-v3-composer-project-mode-checklist.md)
- [提示词](../prompts/2026-11-24-v3-composer-project-mode-prompt.md)
- [设计](../specs/2026-11-24-v3-composer-project-mode-design.md)
- [计划](../plans/2026-11-24-v3-composer-project-mode.md)
- [实现说明](../implementation/2026-11-24-v3-composer-project-mode-implementation-design.md)
