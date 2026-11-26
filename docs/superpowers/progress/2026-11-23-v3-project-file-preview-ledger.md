# V3 右侧项目文件预览验收账本

日期 2026-11-23 · 修订 R0 · 模式 `mode=default`

Git 基线 `947c98640ec8e00e0b1f2510ad2fc070bf099ed2`，起始工作树已有 V3 左、中、右侧相关改动。此次范围为当前项目文件预览管理。未提交，未部署。

| 任务 | 状态 | 说明 |
| --- | --- | --- |
| T0 | 完成 | 文件索引与预览已接入文件标签。 |
| T1 | 完成 | 本机和设备文件访问沿用原有接口及来源校验。 |
| T2 | 完成 | 控制台回归与桌面、390px、320px 浏览器检查均已核对。 |

## 验证证据

- 对 `project-file-preview.js`、`chat-workspace.js` 和共享 `app.js` 执行 `node --check`。控制台 `node --test` 283 项通过，含文件来源标头、设备任务原编号、续读的一致性及错误文本脱敏回归。
- JDK 21.0.11、Maven 3.9.4 执行 `mvn -q -pl cm-agent-console -am test`，18 项通过。相关文件通过 `git diff --check`。
- 桌面 1440px 的 Chromium 浏览器通过隔离接口夹具验证右侧文件列表、目录进入与返回、列表分页、脱敏行号预览、文本续读和有界项目搜索。403 保持受控说明和前后端关联编号。
- 隔离接口夹具以延迟响应验证从旧项目切到新项目后的读取隔离，覆盖配对设备查询提交与轮询、独立会话不显示上一个项目内容。
- 390×844 与 320×720 的浏览器验证列表在上、文本在下，右栏内容宽度分别为 389px 与 319px，均不产生页面横向溢出。Escape 关闭抽屉后焦点返回资料按钮。
- 本轮浏览器接口由夹具提供。真实配对设备及数据库集成未在本轮执行，隔离夹具已关闭，原 8080 服务仍在运行。

## 关联文档

- [清单](../checklists/2026-11-23-v3-project-file-preview-checklist.md)
- [提示词](../prompts/2026-11-23-v3-project-file-preview-prompt.md)
- [设计](../specs/2026-11-23-v3-project-file-preview-design.md)
- [计划](../plans/2026-11-23-v3-project-file-preview.md)
- [实现说明](../implementation/2026-11-23-v3-project-file-preview-implementation-design.md)
