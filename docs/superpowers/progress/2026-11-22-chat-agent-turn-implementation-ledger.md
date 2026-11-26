# 会话按轮选择 Agent 的实施账本

> 2026-11-22 · R4（2026-11-23） · mode=default

基线 `947c986`，工作区已有独立的 V3 运行、权限、配置和控制台变更，未覆盖。依据 [R3 需求](../specs/2026-11-22-agent-chat-project-workspace-design.md)。

| 编号 | 状态及实际证据 |
| --- | --- |
| T1 | 实现及定向验收通过。MockMvc 在旧独立会话中确认 A 待审批时不得用 B 抢跑。停止 A 后通过同一会话编号用 B 发起 SSE，校验会话与原审批、Run 归属、错误编号关联和跨 Agent 历史过滤。 |
| T2 | 实现及定向验收通过。运行时测试验证项目目录与配对授权两侧互斥、设备授权撤回后不转用项目目录。Rocky 双库测试验证旧项目绑定、切换后的 Agent、项目级持久见证、V34 已有数据兼容和冷启动关联。现场 Windows 目录与真实配对设备尚未联合验收。 |
| T3 | 实现及定向验收通过。Node 回归验证 V2 控制、V3 预加载与跨 Agent 审批路径。Chromium 合成场景核对同级侧栏、刷新保留 B 的预选、原 A 待审批及预览门槛。原审批只提交一次，随后 B 在原会话发送一次。 |
| T4 | 2026-11-23 定向 Java 83 项、Node 272 项、Rocky JDBC/Flyway 5 项通过。未执行全仓测试和真实设备联机命令。 |
| T5 | 用户确认默认进入会话聊天，原「本地项目」入口归入「平台管理」。10 个 V3 登录后页面结构检查通过，项目管理页会展开分组并高亮入口，聊天直接打开项目文件的链接仍存在。控制台 Node 回归 272 项通过。 |
| T6 | 已按参考工作区调整 V3 左栏。Chromium 合成验收核对项目树、普通会话、账户菜单、搜索和管理页返回会话。桌面关键尺寸与参考布局一致，390px 下实测抽屉与搜索独立关闭，项目登记入口可打开且页面无横向溢出。Node 全量回归 273 项通过。 |

## 验证证据

- R4 执行控制台全部 `node --test --test-reporter=tap` 测试，273 项通过。覆盖各入口分组顺序、平台管理中的项目管理、相对日期及既有回归。
- 在浏览器对照参考站与本机合成夹具。桌面实测侧栏宽 256px，新会话、搜索及首个项目的顶部坐标为 74、112、211px。管理页可直接打开原普通会话，项目行使用原本机项目请求头。手机实测 Esc 关闭搜索时保留抽屉，可继续打开项目登记。布局扫描的原内容面板边距提示不涉本次侧栏，外壳滚动裁切限于视口且已检查账户菜单可到达。R4 未改变后端接口，未重跑 Java、双库或现场目录操作。
- R3 对 10 个页面检查项目入口只出现在平台管理分组、项目页的选中态与展开状态、聊天上下文的项目文件链接。执行 `node --test --test-reporter=dot`（控制台全部 `*.test.cjs`），272 项通过，包含 V3 默认进入聊天及同版本跳转白名单的既有用例。R3 仅调整 V3 静态导航和文档，未重跑 Java、双库或实体设备测试。
- Windows 使用 JDK 21.0.11、Maven 3.9.4 运行 `mvn -o -q -pl cm-agent-server -am -Dtest=ChatStopFlowTest,ToolApprovalControllerTest,NativeProjectRunExecutionTest,ProjectChatHistoryHttpBoundaryTest,ConversationServiceInputTest,ConversationControllerProjectModeTest,LocalProjectResourceAccessTest,ClientProjectRunServiceTest,ConversationPromptComposerTest,HarnessApprovalFlowTest,LocalProjectControllerTest,LocalProjectToolsTest -Dsurefire.failIfNoSpecifiedTests=false test`。测试进程显式隔离原生项目、工作区导入和临时密钥配置，使用工作区下的 JVM 临时目录。复测用 `spring.test.mockmvc.print=NONE` 避开旧 MockMvc 在异步线程仍写响应时读取响应头的打印竞争。83 项通过。
- 在 Node 24.11.1 执行 `node --test`，目标为 `cm-agent-console/src/test/js/*.test.cjs`，272 项通过。覆盖跨 Agent 审批、统一侧栏排序和同一轮设备/项目操作参数互斥。
- 在本机使用隔离合成数据的 HTTP 验收页上，用 `ego-browser nodejs` 打开真实 V3 资源。通过实际页面操作预选 B 后刷新，看到 A 的运行仍待审批，确认精确预览后拒绝 A，再以 B 在原会话发送 SSE。合成后端记录精确预览、审批写入和下一轮发送各一次。
- Rocky 验证快照 `527f3e2eff06a24776160b564437c7373a9cc705` 与本地隔离 Git 快照一致，使用 `maven:3.9.9-eclipse-temurin-21` 和 JDK 21.0.7 运行 `mvn -o -q -pl cm-agent-persistence -am -Dtest=JdbcLocalProjectRepositoryTest,MigrationTest -Dsurefire.failIfNoSpecifiedTests=false test`。MySQL 8.4 与 PostgreSQL 16 的项目仓储、新列及迁移共 5 项通过。验证快照不包含工作区本地配置改动。
- 11 月 22 日的上一轮基线是 Windows 62 项和 Rocky 双库项目绑定 2 项。MySQL 初次复测指出旧会话时间列只有秒精度，最终断言按项目、会话和 Agent 身份比较，两个方言结果一致。

提交与发布：未提交，未发布。

[清单](../checklists/2026-11-22-chat-agent-turn-implementation-checklist.md) · [设计](../specs/2026-11-22-chat-agent-turn-implementation-design.md) · [计划](../plans/2026-11-22-chat-agent-turn-implementation.md) · [提示词](../prompts/2026-11-22-chat-agent-turn-implementation-prompt.md) · [实现说明](../implementation/2026-11-22-chat-agent-turn-implementation-implementation-design.md)
