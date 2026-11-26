# V3 右侧项目文件预览设计

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

参考站为第三版，源码提交 `2bc7afa38ad2e609d604c35ed00d6e29235182f2`。借用文件索引与内容并排、窄屏逐层读取的布局，沿用 V3 自身配色和项目归属。

- T0 在文件标签内显示活动项目、项目管理入口、目录与文本区。已加载条目随输入筛选，提交搜索才调用当前项目的文件名搜索。服务端目录分页和文本字节分页对应独立操作。
- T1 本机项目调用现有目录、文本和搜索接口。配对设备项目提交既有 LIST、READ 或 SEARCH 查询，轮询原编号。继续读取同一文件前核对路径、偏移和完整文件摘要。行号属于当前片段。
- T2 文件内容仅在当次视图内以文本元素呈现。切换来源、离页或退出后清除旧数据并中止等待。权限或设备失败显示受控文案与关联编号。

采用的交付范围是受控只读预览和项目管理入口。变更的真实审批与写入由现有「变更与审批」和项目治理能力处理。

## 关联文档

- [清单](../checklists/2026-11-23-v3-project-file-preview-checklist.md)
- [提示词](../prompts/2026-11-23-v3-project-file-preview-prompt.md)
- [计划](../plans/2026-11-23-v3-project-file-preview.md)
- [实现说明](../implementation/2026-11-23-v3-project-file-preview-implementation-design.md)
- [账本](../progress/2026-11-23-v3-project-file-preview-ledger.md)
