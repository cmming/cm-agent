# V3 会话中间区调整清单

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

用户指定「CM Agent · 工作区」作为中间区的设计参照。Git 基线 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`，基于当前工作树中的 V3 左栏和右栏继续实施。

| 任务 | 范围 | 验收条件 |
| --- | --- | --- |
| T0 | 调整 V3 顶栏、消息和输入布局 | 单行显示真实会话标题与运行状态。用户消息右对齐，Agent 正文左对齐。消息独立滚动。桌面和手机均可使用底部输入。 |
| T1 | 将参考站交互接入既有会话能力 | 起步提示填入输入框。资料加号打开右侧文件标签。统一会话可回车发送、换行、复制正文与代码、恢复独立草稿。接入原发送、停止、审批和核对路径。 |
| T2 | 核对布局、状态隔离和缓存版本 | 通过控制台 Node 和 Maven 回归。浏览器核对桌面、390px、320px 和隔离服务的会话发送与回读，边界记录在账本。 |

范围为 V3 会话中间的前端与对应测试、说明。站点参照版本为第二版。

## 关联文档

- [提示词](../prompts/2026-11-23-v3-chat-main-workspace-prompt.md)
- [设计](../specs/2026-11-23-v3-chat-main-workspace-design.md)
- [计划](../plans/2026-11-23-v3-chat-main-workspace.md)
- [实现说明](../implementation/2026-11-23-v3-chat-main-workspace-implementation-design.md)
- [账本](../progress/2026-11-23-v3-chat-main-workspace-ledger.md)
