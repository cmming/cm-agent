# V3 聊天右侧工作台设计

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

目标是把 [CM Agent · 工作区](https://cm-agent-codex-workspace.poetic-lark-9729.chatgpt.site) 已发布右栏迁移到 V3 聊天，参照源码版本 `fe58aa16435c8959b872b38a8c28655a675a1ea0`。页面使用现有浅灰、石墨与白色配色，选中和焦点采用低饱和蓝。

- T0 新标签页按搜索、快速打开、常用资源排列。页签保留新建、关闭、方向键切换和 Delete 关闭。1280px 起默认并排并提供加宽，1050px 及以下为抽屉。关闭抽屉恢复焦点。
- T1 快捷入口采用真实资料与权限、文件、变更与审批、运行记录。文件标签承接独立会话的只读参考目录及已选项目的受控文件入口。搜索入口后可打开标签，也可前往项目文件页执行真实文件搜索。外链在明确点击后另开，使用 HTTP(S) 和无引用来源规则。
- T2 复用原有业务节点，保证切换标签时保留授权值和审批输入。在项目切换、离开页面和退出时维持原清理职责。任一新待审批由原业务状态触发并打开相应标签。

本次自主假设为迁移视觉结构与已有业务入口。站点原型的独立侧边聊天和模拟终端属于演示，V3 快捷位用于真实资源和治理控件。验收按清单的 T0–T2 逐项对照。

## 关联文档

- [清单](../checklists/2026-11-23-v3-right-workbench-checklist.md)
- [提示词](../prompts/2026-11-23-v3-right-workbench-prompt.md)
- [计划](../plans/2026-11-23-v3-right-workbench.md)
- [实现说明](../implementation/2026-11-23-v3-right-workbench-implementation-design.md)
- [账本](../progress/2026-11-23-v3-right-workbench-ledger.md)
