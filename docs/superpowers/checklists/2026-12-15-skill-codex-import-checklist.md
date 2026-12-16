# 技能管理支持从 Codex 读取待办清单

2026-12-15 · `skill-codex-import` · R1 · `mode=default` · T0–T7 · `scale=full`

## 需求来源与范围

- 需求：`/console/v3/skills.html` 技能管理支持从 Codex 读取技能。背景、方案、R1 合并修订与决定 `D1–D9` 见[设计](../specs/2026-12-15-skill-codex-import-design.md)。
- Git 基线与实时状态只记录在[进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)。
- R1 范围更新：用户已确认与[V3 技能管理页优化](2026-12-15-v3-skills-page-optimization-checklist.md) T2 合并前端入口（宽敞导入弹窗 + `/api/skills/capabilities`）并按顺序启动编码实施。不含：同名新版本导入、浏览器目录选择、本机客户端通道、插件与项目级技能目录、桌面安装包实机验收。
- 零数据库迁移（R1 已核实 `audit_events.message` 为 `TEXT NOT NULL`）。

## 任务表

| 编号 | 依赖 | 目标与涉及文件（路径以实施核对为准） | 验收条件与验证方法 |
|---|---|---|---|
| T0 | 无 | 需求分析与六份工作包文档（R0 生成，R1 合并修订与环境查证）；登记索引 | 六份文档齐全且互链；`validate_workpack.py --strict` 无错误无警告；索引已登记 |
| T1 | T0 | 配置、Profile 门禁与错误码：`SkillCodexImportProperties`、`SkillProperties`、`application.yml`、`application-local.yml`、`ProfileSafetyValidator`、`ApiErrorCode`、`ApiExceptionHandler` | 默认关闭、`local` 默认开启；不入热设置；生产类 Profile 启用即拒绝启动；配置元数据完整性测试覆盖新键；注释满足 AGENTS 触发清单 |
| T2 | T1 | Codex 技能源服务与解析复用：`SkillPackageParser#parseEntries`、`CodexSkillSourceService`（支持配置 `roots` → `$CODEX_HOME/skills` → `${user.home}/.codex/skills`）、受限扫描、预检分类、`previewDigest`、逐条导入与来源审计 | 夹具覆盖三态分类、忽略文件 `HIGH/LOW` 影响等级、同名标记；符号链接/联接点、`..`、根外文件、超限、读取中途变化均被拒绝；解析规则与 ZIP 同源 |
| T3 | T2 | REST 接口与审计：`SkillController#capabilities` 增加 `codexImport`；`SkillCodexSourceController`（`GET /api/skills/codex-source/skills`、`POST /api/skills/codex-source/imports`）；批量上限 20 与逐条结果 | `skill:write` 授权、租户取自主体、拒绝审计；错误响应含 `errorCode` 与 `errorId` 且与结构化日志一致；响应与日志无绝对路径；成功写来源审计 |
| T4 | T3（与优化包 T2 合并实施） | V3 宽敞导入弹窗与 Codex 面板：`console/v3/skills.html` 顶部/列表导入按钮与 `<dialog id="skillImportDialog">`（ZIP 上传 + 从 Codex 读取双分区）、`skills.js` 能力加载与 Codex 列表/确认/导入逻辑、`compatibility.css` 样式、全站缓存版本号与 `ConsoleResourceTest` 同步；V2 页面保持原 `#skillImport` | 覆盖加载/不可用/空/分组列表/需确认未勾不可导入/导入中/逐条结果与 `errorId`；名称与描述按文本渲染；`1440×900`、`960×640`、`390×844` 无溢出；V2 行为不变 |
| T5 | T2、T3、T4 | 自动化测试：后端单测（解析、源服务、安全边界、TOCTOU、Profile 门禁、配置元数据）、MockMvc（401/403 审计/功能关闭/租户/部分失败/无绝对路径）、前端单测（`skills.test.cjs`） | 新增与受影响测试在 JDK 21 下通过；JWT、绝对路径、堆栈不出现在响应与受控失败日志；符号链接用例标注平台条件 |
| T6 | T3、T4 | 文档与发布说明：`docs/configuration.md`、`docs/application-custom-reference.yml`、`docs/release-notes.md`、`docs/superpowers/README.md` | 新配置键、默认值、`CODEX_HOME` 优先级、生产禁用项与“服务端需与 Codex 同机”限制已写明；索引与账本互链 |
| T7 | T5、T6 | 源码运行端到端验收：独立端口、`test` Profile、夹具根目录完成浏览器导入；`local` Profile 仅只读列出真实 Codex 目录；不点击导入真实技能 | 夹具导入得到停用候选并可在详情查看；真实目录列表分类与 F6 一致；验收后清理临时进程与目录；打包桌面版实机验收列为未覆盖 |

## 命中的 CM Agent 门禁

- **通用**：JDK 21（显式切换 `JAVA_HOME`）与 Maven 3.9+ 核对；保护工作区无关改动；Java 改动逐条核对中文注释触发清单；敏感信息红线；收口前运行 `validate_workpack.py --strict` 并更新索引。
- **`cm-agent-server`**：Controller 只路由与授权；租户取自主体；拒绝写审计；错误诊断三件套（`errorId`、`errorCode`、脱敏原因）与日志一致；Profile 生产禁用项；`annotationProcessorPaths` 保持 `lombok` 与 `spring-boot-configuration-processor`；验证 `mvn -pl cm-agent-server -am test`。
- **`cm-agent-api`**：新增错误码为枚举常量，须补中文 JavaDoc。
- **`cm-agent-console`**：V3 视觉规范与 V1/V2 兼容；更新缓存版本时同步所有引用页与 `ConsoleResourceTest`；验证 `node --check`、`node --test cm-agent-console/src/test/js/*.test.cjs`、`mvn -pl cm-agent-console test`。
- **未命中**：数据库迁移与 Rocky 容器门禁（零迁移）、桌面打包门禁（列为未覆盖）。

关联：[设计](../specs/2026-12-15-skill-codex-import-design.md) · [计划](../plans/2026-12-15-skill-codex-import.md) · [执行提示词](../prompts/2026-12-15-skill-codex-import-prompt.md) · [实现说明](../implementation/2026-12-15-skill-codex-import-implementation-design.md) · [进度账本](../progress/2026-12-15-skill-codex-import-ledger.md)
