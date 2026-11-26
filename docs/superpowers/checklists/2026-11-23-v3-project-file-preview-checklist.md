# V3 右侧项目文件预览清单

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

依据用户指定的 [CM Agent · 工作区](https://cm-agent-codex-workspace.poetic-lark-9729.chatgpt.site) 第三版。Git 基线为 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`，在当前 V3 工作区继续实施。

| 任务 | 目标与范围 | 验收与方法 |
| --- | --- | --- |
| T0 | 把文件列表和带行号的预览放进右侧文件标签 | 桌面侧列并排，窄屏文件列表在上。浏览目录、上级、刷新、列表分页和筛选可操作。 |
| T1 | 接入本机及配对设备项目的受控文件访问 | 文件名搜索、脱敏文本和片段续读使用原 API。项目切换后清空旧预览，错误可显示既有错误编号。通过接口契约回归。 |
| T2 | 核对共享预载、移动端交互及文档 | Node 和控制台资源测试通过。在桌面、390px 和 320px 下核对点击与键盘。实际验证记录见账本。 |

范围为 V3 会话右侧文件预览管理。项目写入与审批从各自的受控入口进行。

## 关联文档

- [提示词](../prompts/2026-11-23-v3-project-file-preview-prompt.md)
- [设计](../specs/2026-11-23-v3-project-file-preview-design.md)
- [计划](../plans/2026-11-23-v3-project-file-preview.md)
- [实现说明](../implementation/2026-11-23-v3-project-file-preview-implementation-design.md)
- [账本](../progress/2026-11-23-v3-project-file-preview-ledger.md)
