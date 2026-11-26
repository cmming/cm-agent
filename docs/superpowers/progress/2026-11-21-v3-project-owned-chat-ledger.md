# V3 项目归属聊天实施账本

日期：2026-11-21；主题：`v3-project-owned-chat`；修订：R0；工作模式：`mode=default`；任务：T0～T6。

基线为 `947c986`。源码改动留在工作区，未提交、未发布。任务开始前已有技能、设计、三份服务端配置及独立 Sites 工作包改动，均已保留。

| 编号 | 状态 | 证据及剩余项 |
|---|---|---|
| T0 | 已核对 | 对照独立 Sites 发布版本 1 及本地对应源码提交 `32dff888f4cd952aa86eaeae67471fd9f9b4b1`。确认桌面侧栏采用 256px 浅灰侧栏、新会话与搜索、项目分组及平台管理。 |
| T1 | 验证通过 | V32、V33 在 PostgreSQL 16 和 MySQL 8.4 完成升级。迁移及仓储测试覆盖历史 Agent Run、项目归属、中文数据库注释和主体隔离。 |
| T2 | 验证通过 | 真实模型在没有 Agent 定义的测试租户完成两类项目 Run。本机待审批跨进程重启恢复。设备同实例批准后继续原 Run，失联后依据签名代次收口并释放原会话。 |
| T3 | 验证通过 | 历史项目会话按原绑定查询和审批。普通聊天、V2 及持久化历史兼容通过覆盖相关路径的回归。 |
| T4 | 验证通过 | 浏览器从 V3 侧栏打开真实本机与设备项目，读到实际会话回复，刷新恢复相同设备会话。桌面侧栏及窄屏抽屉对照指标见验证记录。 |
| T5 | 验证通过 | 前端、Java 定向回归、Rocky 双库、实际模型和 Windows 签名客户端验收已执行。并发压力与其他客户端平台未覆盖。 |
| T6 | 已同步 | README、配置、发布说明及本组六份工作包已同步。源码留在工作区，未提交、未发布。 |

D1～D5 依据需求与仓库证据在默认模式下确定。历史记录保留原运行关联，固定目录首次安装沿用现有管理和授权权限。实际部署仍需要两类项目各自的受控来源与 JDBC 配置。

## 验证记录

- `node --test --test-reporter=spec cm-agent-console/src/test/js/*.test.cjs` 在工作区运行，268 项通过，0 项失败。
- 确认 Java 与 Maven 使用 JDK 21。在 `target/v3-project-check/repo` 以基线配置叠加本次代码和测试，使用仅限测试进程的配置避免初始化未使用的参考资料卷。下列命令成功打包并运行 69 项 Core 定向测试与 337 项 Server 定向测试，0 失败、0 错误。

  ```powershell
  mvn -q -pl cm-agent-server -am "-Dtest=ProjectChat*Test,NativeProjectRunExecutionTest,ProjectRuntimeModelServiceTest,ProjectRun*Test,WorkspaceImportNativeProjectTest,ModelConfigProjectReferenceTest,DatabaseModelCredentialProviderTest,ClientProject*Test,LocalProject*Test,Conversation*Test,ToolApproval*Test,GovernedToolInvocationServiceTest,ServerRepositoryConfigurationTest" "-Dsurefire.failIfNoSpecifiedTests=false" package
  ```

- `mvn -q -pl cm-agent-agentscope-adapter,cm-agent-local-client -am test` 在相同隔离副本运行。452 项中 447 项通过、5 项按外部环境变量条件跳过，其中 4 项涉及真实模型，1 项涉及外部停止。
- 本机回环 `test` 服务用临时账号完成 V3 浏览器登录。桌面实际测得侧栏宽 256px，背景为 `#f7f7f8`。390px 与 320px 显示导航蒙层，`Esc` 可关闭且无横向溢出。测试服务使用内存存储及可控 Runtime，仅验证登录和界面交互。 通过回环地址渲染指定 Sites 发布提交的页面，浏览器实测两个侧栏的主操作、宽度、底色和项目会话缩进一致。项目会话搜索用界面夹具验证聚焦和筛选，没有调用实际项目后端。
- `git -c core.safecrlf=false diff --check` 返回成功。
- 在实际工作区直接运行前一轮 Maven 时，用户配置未解析 `CM_AGENT_WORKSPACE_IMPORT_ROOT`，审批控制器 9 项在测试上下文启动阶段报错。隔离副本重跑已通过，工作区配置保留。
- 初次连接 Rocky 的两次 SSH 探测超时。2026-11-22 已重新连接，核实 Docker、JDK 21 和隔离源码快照 `850f22cd07b0cd1fc1634986c8528e19d96575f6` 在本地与远端一致，快照以 `947c986` 叠加任务改动，保留基线配置。

### 2026-11-22 双库及真机验收

- 在 Rocky 使用 `maven:3.9.9-eclipse-temurin-21` 和 Testcontainers，执行以下命令。`BUILD SUCCESS`，33 项均通过。两库均覆盖从 V31 升级到 V33，验证项目表及各字段中文注释、项目来源列和外键、历史 Agent Run、项目模型配置和主体隔离。命令中的 `JdbcProtocol5MaintenanceGuardTest` 未匹配，计数来自其余七个实际执行的测试类。

  ```text
  mvn -B -o -pl cm-agent-persistence -am -Dtest=MigrationTest,JdbcProjectChatConfigurationRepositoryTest,JdbcLocalProjectRepositoryTest,JdbcLocalClientDeviceRepositoryTest,JdbcLocalProjectOperationRecoveryTest,JdbcRunRepositoryTest,JdbcToolApprovalRepositoryTest,JdbcProtocol5MaintenanceGuardTest -Dsurefire.failIfNoSpecifiedTests=false test
  ```

- 前端全套复跑 `node --test --test-reporter=tap`，268 项通过。最终修复后的 Java 定向回归 57 项通过，涵盖设备提案回执、精确预览、旧恢复代次拒绝写入、SSE 错误编号与日志关联，以及审批过期、停止和新旧项目入口。

  ```powershell
  mvn -q -o -pl cm-agent-server -am "-Dtest=ClientProjectServiceTest,ClientProjectRunRecoveryServiceTest,ClientProjectApprovalGuardTest,ProjectChatHistoryHttpBoundaryTest,NativeProjectRunExecutionTest,ApprovalExpiryFlowTest,ChatStopFlowTest,ClientProjectRunServiceTest,ToolApprovalServiceTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
  ```

- 配置 `CM_AGENT_TEST_LIVE_PROVIDER=true` 后执行 `mvn -q -o -pl cm-agent-agentscope-adapter -am "-Dtest=AgentScopeLiveProviderAcceptanceTest#真实中文流式响应通过两策略与两协议" "-Dsurefire.failIfNoSpecifiedTests=false" test`，真实 DashScope 4 项通过。
- 本机真机使用隔离 Windows Server、从 Rocky 临时 PostgreSQL 升级的 JDBC 数据库和 DashScope `qwen-plus`。原生窗口选中临时项目根，重复创建使用同一会话。Run `7b7fe563-6ea4-421e-a8ab-205b50831c09` 在重启前后保持待审批，完成两轮模型内容发送审批后为 `SUCCEEDED`。审批历史和包含测试文件标记的回复可见。
- 设备真机通过 Windows 客户端签名配对及原生目录确认，核对登记根为隔离目录。Run `d06087d8-110c-4c66-8ebb-d1e8b052b87c` 核实审批前无文件写入，精确预览匹配，批准后产生且核对唯一指定测试文件，操作和原 Run 均为 `SUCCEEDED`。
- 设备重启演练中，Run `707f3fec-bd7b-4e47-9cd2-23b430a174da` 保留原会话和审批。新实例拒绝继续旧代次，SSE 返回 `RUN_CONTROL_UNAVAILABLE`，编号 `f3f5497a-d0b0-43d8-ab0a-16a9adcecaf8` 与日志一致。设备签名确认代次 2 后，旧 Run 按协议为 `FAILED`，原审批为 `CANCELLED`，未写入或重放。随后同一会话的新 Run `97383230-c311-41c8-b0d2-a9823e895ca3` 为 `SUCCEEDED`。
- 浏览器通过隔离账号登录 V3，依次展开本机、配对设备项目并读取真实回复，刷新后恢复同一设备会话。实际桌面侧栏为 256px，主要入口为“新会话”和“搜索会话”。同一验收租户两次检查 Agent 定义数量为零。
- 验收识别并修正客户端创建回执空摘要遭拒、单侧预览空值处理和旧代次待审批阻塞会话的问题。期间一次设备握手收到 PostgreSQL `40P01`，客户端重试后继续。未做并发压力或其他平台的真实设备演练。本轮采用覆盖改动及相关兼容路径的定向 Maven 用例，未运行全仓 `mvn -q test`。
- 临时 Server、Windows 客户端、SSH 隧道和验收 PostgreSQL 已关闭，移除了对应临时明文凭据。`git -c core.safecrlf=false diff --check` 通过。

关联：[清单](../checklists/2026-11-21-v3-project-owned-chat-checklist.md) · [提示词](../prompts/2026-11-21-v3-project-owned-chat-prompt.md) · [设计](../specs/2026-11-21-v3-project-owned-chat-design.md) · [计划](../plans/2026-11-21-v3-project-owned-chat.md) · [实现说明](../implementation/2026-11-21-v3-project-owned-chat-implementation-design.md)

