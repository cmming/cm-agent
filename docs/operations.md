# 运维说明

本文档说明 CM Agent 服务端的健康检查、真实 AgentScope Runtime（ReAct / 受控 Harness）、V3 系统配置与排障、审计严格语义、Run 查询、Flyway、工作区/项目运维与 Windows 桌面版运行方式（最后核验于 2026-12-11）。通用备份恢复、容量治理和自动归档属于阶段 4，当前不由应用自动完成。

## 快速导航

- 服务运行：[健康检查](#健康检查) · [生产认证](#生产认证与-bootstrap-login) · [审计](#审计严格失败语义) · [日志与告警](#日志与告警) · [V3 系统配置与排障](#v3-系统配置热生效与双栏运行记录排障) · [Flyway](#flyway-运维)
- 运行与排障：[Run 与 ToolCall 查询](#run-与-toolcall-查询) · [运行数据生命周期](#运行数据与生命周期) · [运行故障与工具副作用](#真实运行故障与工具副作用) · [会话停止](#会话停止本轮)
- 模式与工具：[ReAct 与 Harness 切换](#react-与受控-harness-的部署切换) · [Skill 排障](#skill-运行与排障) · [HTTP 工具与 MCP](#动态-http-工具与-mcp-运维) · [文件产物](#文件产物持久卷与补偿)
- 工作区与客户端：[只读参考资料](#只读工作区参考资料) · [本地项目启用](#启用与首次核验) · [重启恢复与清理](#重启恢复与私有材料清理) · [Windows 桌面版与试装](#windows-x64-桌面版与试装) · [本机运行管理脚本](#本机运行管理脚本) · [设备项目结果核对](#设备项目命令重启后的-unknown-核对)

## 只读工作区参考资料

登记型只读资料由部署管理员按 tenant/Agent 配置；相关开关的属性初始值为关闭，实际以部署合并配置为准，配置及私有目录要求见[配置说明](configuration.md)。实际输入、审批冻结、错误和严格清理本地合同及Rocky两库/Linux安全目录合同已通过，见[T5账本](superpowers/progress/2026-10-12-harness-t5-ledger.md)；真实Provider、浏览器和临时双库排空回退已完成T6，范围与限制见[T6账本](superpowers/progress/2026-10-12-harness-t6-ledger.md)。

首次Run读取并固定资料，模型只见JSON文本与相对引用；更新源文件不替换旧Run。正常ASK保留原加密快照与守卫键并刷新审批TTL；恢复只用原版本，映射撤销、缺失/过期/损坏拒绝。`WORKSPACE_CONTEXT_PREPARE`成功仅表示冻结成功，不表示模型已消费数据；拒绝/失败记录`WORKSPACE_CONTEXT_FAILURE`，详情仅含错误码与原Run编号。

Run终态/失败/停止的资料状态必须在成功结果或文件发布前清理，清理/审计/状态读取故障按严格失败收口，不降级成无资料的新运行。只有正常等待审批保留资料；停止在ASK返回后赢得锁也会在取消终态之前清理。不要选择性手工删`workspace_context_v1`或`workspace_context_guard_v1`后恢复原Run；全状态槽由原治理生命周期处理。

排障从接口的`code`/`errorId`或SSE对应字段检索后台同一Run：非法路径/ACL/文本、预算、资料不可用、映射撤销、原快照不可用分别有独立类别。资料正文、请求体和主机路径不进入日志；快照诊断文本也隐藏正文。保持宿主状态密钥和TTL，内存仓储重建不能代替进程重启证明。资料已经送入模型或形成正常回答后不能撤回。

Linux使用安全目录句柄；Windows依赖所有者私有ACL、最终路径和时间/大小复核，不具备同等原子目录保护。服务账号及部署管理员为可信文件系统写入者；父目录、挂载来源和本地卷也须受控。协作读取预算不等于操作系统阻塞I/O的硬终止；Run未退出时不能强写成功/取消或自动重放。

启用/移除映射或回退二进制前执行受控排空，避免混合版本接管原资料状态。登记型映射不提供热更新，也不向模型开放原生文件工具、Shell、记忆或压缩；独立的受控资料导入 API 和运行接线另见[本机只读导入](#本机只读导入存储维护t9)。T6验收不代替实际部署数据集、生产备份恢复及所有实例的排空核查。

## ReAct 与受控 Harness 的部署切换

`cm-agent.agentscope.execution-mode` 的属性初始值为 `react`，实际以合并后的部署配置及数据集模式记录为准（配置层次见 [内置配置层次与单位约定](configuration.md#内置配置层次与单位约定)）。受控 Harness 使用同版 2.0.2 和同一 CM Agent 状态历史；T2–T6 已完成各自范围内验收，仍不自动赋予具体部署的生产准入。正式目标、入口、全部实例、可恢复备份和排空状态必须单独核实。

1. 在变更窗口备份数据库并应用 V21，先部署本轮二进制且保持 `react`；停用所有未实现模式门禁的旧二进制，不能混用旧进程承诺跨实例隔离。
2. 停止接收新的 Run/TEST 和自动任务，使用正常运行/审批/停止流程收口非终态 Run、TEST 与全部检查点。过期或孤立检查点同样阻塞，不通过删除业务记录或跳过检查强行切换。
3. 停止各服务实例，统一将外部配置设为目标模式并启动。启动以系统模式行锁重新检查排空；被拒绝时保留原模式，先解决阻塞状态再重试。相同模式重启不要求排空，可恢复原审批状态。
4. 在验证环境核对实际工具全集、审批和停止，再恢复流量。若数据集模式已改变而旧实例仍接收请求，它在凭据解析前返回受控 `DENIED`；凭 `runId` 检索 `RUNTIME_MODE_CONFLICT`，停止该实例并核对部署配置。
5. 本轮二进制从 Harness 回切 ReAct 使用同样的排空流程，不自动重放已执行工具。回滚到 V21 之前的旧二进制须另行验证 Flyway 兼容性与数据库恢复预案；不能把改回 `react` 当作旧二进制回滚已经完成。

私有工作区每次运行/恢复创建并在生命周期结束清理，目录权限限所有者；模型只能通过受治理桥接访问工具和 Skill，不读取宿主 `AGENTS.md`、`MEMORY.md`、`tools.json` 或共享 skills。崩溃后遗留目录需在停机核实归属后按运维流程处理，应用不全局扫描清理。数据库模式记录不保存凭据、正文、路径或历史，不开放租户写入接口。

仓库的普通 `package` 产物没有可执行主清单；准备 `java -jar` 部署时，先安装同一版本的模块依赖，再在 Server 同一次生命周期执行 `package spring-boot:repackage`：

~~~sh
mvn -B -DskipTests install
mvn -B -pl cm-agent-server -DskipTests -Dmaven.jar.forceCreation=true package spring-boot:repackage
~~~

安装和打包不代表测试通过；新旧包必须分别记录 Git 基线、覆盖源码哈希、可执行 JAR 摘要及嵌入依赖。旧包无 V21 模式门禁时先停止全部新旧实例，再按经过验收的数据库/空检查点条件启动；不删除 V20/V21 或强行恢复旧格式 ASK。备份完成后核对恢复预案，未知工具副作用由运维核查。具体可重现回退版本与已验证数据库见 [T6账本](superpowers/progress/2026-10-12-harness-t6-ledger.md)。

T6 已在临时 PostgreSQL16/MySQL8.4 上实际启动新包 ReAct → Harness → ReAct，再启动 Git 基线 `6752bf8` 的旧包，新 Run 成功且 V21 历史保留。仅支持已经排空、无检查点、停掉所有其他实例的已验证旧版本；备份生成及摘要已核对，没有模拟生产备份恢复、强杀或多实例接管。真实协议覆盖 DashScope 原生及其兼容接口，中文控制台在 Harness 下验证。T6期间Rocky时钟落后约一周，测试页曾临时对齐服务端，随后恢复本机时间复验仍正常；2026-10-12已实际校准主机与RTC，不把测试页时钟对齐方式用于生产。

### 时钟与排空的上线复核

审批、检查点、JWT 和文件期限均依赖服务端时钟。切换执行模式或上线前须核对主机时钟与数据库排空状态（历史 2026-10-12/13 Rocky 现场演练明细保留在 [评估账本](superpowers/progress/2026-10-12-harness-controlled-enablement-ledger.md) 与 [接续账本](superpowers/progress/2026-10-12-harness-drain-readiness-ledger.md)，本节仅保留通用运维规程）：

1. **时钟同步检查**：在目标主机核查 `chronyc activity`、`chronyc sources -v`、`chronyc tracking` 与 `timedatectl`（NTP 服务 active 不等于已同步），并使用 `chronyc waitsync 6 0.1 0 5` 确认误差在 100ms 以内。若时间源 offline，恢复时钟后使用 `hwclock --systohc --utc` 同步 RTC；大跨度跳时可能使在途审批、检查点和令牌立即过期，应在变更窗口评估全部共享应用。
2. **V21 排空只读核对**：在权威数据集的只读事务中核验非终态记录与全部检查点均为 0（缺表不等于 0；V3 控制台 `/console/v3/settings.html` 亦提供 `execution-mode` 只读排空计数诊断）：

```sql
SELECT COUNT(*) AS nonterminal_runs FROM runs
WHERE status NOT IN ('SUCCEEDED','FAILED','DENIED','CANCELLED');
SELECT COUNT(*) AS nonterminal_tests FROM skill_trials
WHERE status NOT IN ('PASSED','NOT_TRIGGERED','FAILED');
SELECT COUNT(*) AS all_checkpoints FROM runtime_checkpoints;
SELECT COUNT(*) AS pending_approvals FROM tool_approval_requests WHERE status='PENDING';
SELECT execution_mode FROM runtime_execution_modes WHERE id=1;
```

一次只读快照不等于排空完成：须先关闭新增 Run/TEST/自动任务入口、等待在途运行安全退出并停止全部实例，再由启动期 V21 行锁复核，禁止手工 `UPDATE runtime_execution_modes`。

### 本机 Windows 的 Harness 开发运行

Windows 本机开发运行 Harness 时，服务端默认使用 `local` Profile（`application-local.yml` 已默认开启 `jdbc`、`harness` 与工具审批并自动加载仓库根目录 `.env`；原历史 `mysql` profile 已移除，见 [Profile 选择](configuration.md#profile-选择)）。

- 常规开发启停优先使用统一管理脚本 [manage-local-runtime.ps1](../scripts/manage-local-runtime.ps1)（见 [本机运行管理脚本](#本机运行管理脚本)）。
- 如需以前台单实例脚本排查 Harness 候选包启动，可使用 [start-local-harness.ps1](../scripts/start-local-harness.ps1)（源码变化后须先重新构建并核验可执行 JAR，且使用 `--spring.profiles.active=local` 与 `.env` 注入凭据）。
- 启动前先检查 `http://127.0.0.1:8080/actuator/health` 避免重复拉起；控制台默认访问 `http://127.0.0.1:8080/`（自动跳转至 V3 登录页 `/console/v3/login.html`）。如本地共享同一数据库并在 `harness` 与 `react` 间切换，仍须遵循上述排空流程，禁止直接改表或混跑旧实例。

## 健康检查

服务端暴露 Spring Boot Actuator 健康端点：

```http
GET /actuator/health
```

返回 `UP` 只表示应用进程和基础 Spring 容器就绪。生产环境还应独立检查数据库连接、Flyway 迁移状态、审计写入和下游依赖，再决定是否接收流量。

## 生产认证与 bootstrap login

生产和类生产 profile 使用外部身份系统或受控认证服务签发的 Bearer JWT。服务从受控外部配置读取 JWT 验证密钥并校验令牌；密钥和令牌不得进入 Git、镜像、命令历史、日志、审计消息或 API 响应。

`/api/auth/login` 用于 `bootstrap admin` 登录，供显式启用该功能的 `local`/`test` 开发测试环境使用；测试凭据由测试代码、CI 或受控配置提供。生产的 `production`、`prod`、`supabase` profile 必须保持 `bootstrap-admin-enabled=false`，因此生产调用该入口应被拒绝。生产排障应使用受控身份系统签发的临时权限和 Bearer JWT，不应临时打开 bootstrap admin。

生产 profile 还必须设置 `fake-runtime-enabled=false`。本地和测试 profile 可按需启用 fake runtime，但不得把该开关带入生产配置或通过外部覆盖重新打开。

生产还必须设置 `agentscope-enabled=true`，并提供 AgentScope Java 2.0.2 的 OpenAI Compatible 或 DashScope 模型配置。默认凭据按 `tenantId + modelConfigId` 从数据库密文解析，也可由自定义 `ModelCredentialProvider` 对接 secret manager；必须由受控环境提供 Base64 编码的 256 位 AES 加密主密钥。`model_configs` 不保存明文 API Key，接口也不回显。

## 审计严格失败语义

审计是关键动作的严格记录：登录、权限拒绝、Agent 变更、模型配置创建/更新/删除、工具创建/授权和 Run 生命周期都会尝试写入审计。审计 repository 写入失败时：

- 应用保留异常，不吞掉或伪装成成功。
- HTTP API 返回 `503 Service Unavailable`，调用方应按不可用处理并重试或告警。
- 日志只允许包含脱敏后的事件类型、资源标识和错误摘要，不输出 secret、密码、模型 API Key、完整 JDBC URL 或原始输入输出。
- 运行失败收口和失败审计也需要纳入告警，避免只监控普通接口 5xx。

## Run 与 ToolCall 查询

Run API 提供列表和详情：

```http
GET /api/agents/<agent-id>/runs?limit=20
GET /api/agents/<agent-id>/runs?limit=20&cursor=<opaque-cursor>
GET /api/agents/<agent-id>/runs/<run-id>
```

`limit` 范围为 1 到 100；cursor 由服务端生成，按 `started_at` 与 `id` 的稳定顺序继续查询，不应由客户端自行拼接。详情返回 Run 及其同 tenant 的 ToolCall。审计列表也使用同样受限的 cursor 语义。

所有 Run、ToolCall、Audit 查询都使用认证主体的 tenant 条件。运维排查跨租户数据时必须通过受控授权和审计流程，不能直接移除 tenant 条件查询。

## Skill 运行与排障

Skill 管理、绑定、读取允许与拒绝都会写入严格审计。排查一次运行时，先查询 Run 详情，再使用 `GET /api/agents/<agent-id>/runs/<run-id>/skill-loads?page=0&size=100` 查看固定版本、路径、状态、字节数、耗时和 `errorId`；该接口不返回技能正文。使用 `errorId` 检索同一租户的服务日志与审计事件，不能通过增加调试日志、导出 ZIP 或记录模型输入来获取正文。

`SKILL_ACCESS_REVOKED` 与 `SKILL_SNAPSHOT_UNAVAILABLE` 表示运行快照不能安全恢复，应新建 Run，不得重新启用后继续旧审批。`SKILL_LOAD_LIMIT_EXCEEDED` 表示本次 Run 的读取次数或字节预算耗尽，应缩小技能资源或调整经过评审的服务端上限；不要在客户端重复请求。关闭 `cm-agent.skills.enabled` 用于受控停止新增和绑定，历史记录仍保留以支持审计和故障定位。

## 运行数据与生命周期

JDBC 模式下，运行启动阶段写入 `RUNNING` Run 和启动审计；运行完成阶段在同一完成事务边界内更新 Run、写入 ToolCall 和完成审计。运行异常会尝试写入 `FAILED` 收口；审计失败仍按严格错误语义返回 `503`。

当前没有应用自动删除、归档或 TTL 清理 Run、ToolCall、Audit。系统定时扫描会话和独立 TEST 的过期 PENDING，使用服务端固定身份 `system:approval-expiry` 写审计，不冒充发起人。获胜条件更新在同一 JDBC 短事务中将审批标为 EXPIRED、仍等待的 Run 收口为 DENIED、删除该 Run 状态槽并写严格审计；独立 TEST 试运行同步为 FAILED。审批历史和 Run 记录保留，不调用 Runtime 或外部工具。PENDING 查询仍排除已过期行，因此不能单凭待办列表为空确认收口，应结合审批历史和 Run 详情核验。备份恢复、保留期和容量治理仍由生产团队另行建立。

扫描默认开启，结束后间隔 30 秒、每批最多 50 项，配置见 `cm-agent.approval-expiry`。关闭扫描不阻止人工过期处理；JDBC 重启后从数据库继续发现过期请求，多实例以条件更新竞争，失败方不得收口 Run、清理状态槽或写成功审计。JDBC 单项审计/持久化失败全部回滚，记录 `APPROVAL_EXPIRY_FAILED` 及随机 `errorId`、可信 tenant、runId 和 approvalId；游标先处理后续候选，一次完整遍历固定截止时间，空页后重置再尝试失败项，避免持续新增到期请求造成重试饥饿。排障应使用这些标识定位，不获取正文、检查点密文或凭据；数据库或审计恢复后核对终态和审计是否完整。memory 技能状态写入仍遵循工作单元，但审批、Run、审计之间不具备数据库级回滚，禁止用于生产故障恢复。

审批决定最多被原子接受一次，但模型恢复和外部副作用不在该事务内；进程在决定后崩溃不会自动接管，重复点击也不能补偿恢复。检查点写入、Run 等待转换和审批创建同样不是跨阶段原子操作，失败时应关联 Run、审批 ID、审计和 `errorId` 排查。当前没有面向运维的强制恢复/取消接口，不应直接重置审批为 PENDING 后盲目重放工具。主密钥轮换前先停止新审批并收口待审批 Run，因为检查点尚无独立密钥版本。

当前同实例会话发送锁覆盖 `RUNNING`、`WAITING_APPROVAL` 和 `CANCELLING`，批准后原 Run 恢复为 `RUNNING`，仍禁止同会话重叠发送。此锁不是跨实例执行租约；主动过期、停止、审批决定和运行收口通过同一短锁与条件更新竞争。崩溃后未知副作用仍需要人工核查，不得自动重放。历史 A 批次验证结果见[验收账本](superpowers/progress/2026-09-30-approval-expiry-a-ledger.md)，不能以过期测试替代本次停止或真实模型验收。

会话聊天现支持独立只读审批历史：按决定时间和审批标识分页，按 Run 关联消息，找不到对应消息时在历史区兜底展示。历史接口要求 `agent:read`，由认证 tenant 与会话归属限制数据。审批通过并不代表工具或 Run 成功，排障时同时查看运行记录。历史加载失败的 `errorId` 可用于检索 `APPROVAL_HISTORY` 日志，不能通过重复审批补偿查询失败。

2026-09-03 已在 Rocky 的 PostgreSQL 16/MySQL 8.4 完成审批历史专项测试，覆盖仓储重建后的数据库回读、同一时刻分页、同 Run 多轮及多项决定、隔离和新决定插入。该项不是服务进程重启、审批事务故障恢复或浏览器端到端验收。查询不会主动把已过期 PENDING 改成 EXPIRED，因而终态历史区也不能替代过期状态治理。memory 不提供跨进程历史；JDBC 历史与既有审批表采用同一备份和保留策略。

## 真实运行故障与工具副作用

- 每次工具调用都会重新读取租户工具定义并执行授权；运行中撤销授权或禁用工具后，后续调用必须被拒绝并审计。endpoint 字段只作为治理元数据，Adapter 不会据此自动访问网络。
- 模型 timeout、Provider HTTP/传输故障会使运行失败；工具拒绝按拒绝状态收口；审计持久化失败保持严格语义，不能被普通 Provider 错误覆盖。
- AgentScope 2.0.2 的工具 API 只提供通用取消信号，无法可靠区分所有取消来源。系统只把明确生成且与当前配置匹配的结果识别为 timeout；会话用户停止由独立信号判定，不把超时或任意中断误标为 `CANCELLED`。
- timeout 或线程中断不等于外部副作用已停止。工具与下游系统必须以 `runId`、`toolCallId` 或业务键实现幂等；重试前先查询下游结果，避免重复扣款、通知或写入。
- 当前支持持久化多轮会话、流式 REST 及在线 HIGH 工具审批。在线审批依赖加密检查点；检查点损坏、密钥不一致或审批过期时必须按拒绝处理并通过 Run/审批详情排障。当前不支持无人值守暂停、独立审批工作台或长期授权规则。

## 会话停止本轮

接口前缀为 `/api/agents/{agentId}/conversations/{conversationId}`，tenant 与主体仅来自认证上下文，服务端还校验会话所属 Agent、Run 所属会话及对应 USER 消息。查询使用 `agent:read`；停止使用 `agent:run` 且必须是原发起主体，不提供管理员代停或客户端覆盖身份。

| 方法与后缀 | 行为 |
|---|---|
| `POST /runs/{runId}/cancel` | 活跃执行停止登记成功返回 202、`CANCELLING`；等待审批可直接收口，已终态重复请求返回 200、真实状态 |
| `GET /runs/{runId}` | 200 返回原 Run 的权威状态，不执行恢复或工具 |
| `GET /active-run` | 200 返回本会话活跃 Run；无活跃运行返回 204；不依赖最近消息页覆盖范围 |

停止登记、完成和审批处理使用短事务，不在模型或工具调用期间持有数据库事务。等待审批停止将仍 PENDING 的请求标为 `CANCELLED`、递增版本、删除原 Run 检查点并写严格审计；旧批准不能再启动工具。已经接受的决定保留只读历史，不能改写为取消决定。审计失败不发布停止信号，JDBC 相关状态全部回滚。

`CANCELLING` 没有 `finishedAt`，页面仍锁定发送。只有模型订阅结束、已经进入的网关调用实际退出且最终事务成功后，才写 `CANCELLED` 与结束时间。停止不会撤销已经发生的扣款、通知、HTTP 写入或沙箱副作用；调用忽略中断时停止可能持续等待，应查询下游业务结果，不能强行写终态或开始新轮。严格审计、持久化或清理异常仍按失败处理，不能伪装成正常停止。

无活跃句柄、旧 Runtime 不支持停止或服务重启后无法证明执行已退出时返回 409、`RUN_CONTROL_UNAVAILABLE` 和可检索 `errorId`，保留活跃状态与发送锁。并发状态冲突返回 409、`RUN_CONTROL_CONFLICT`；原主体/权限拒绝为 403，跨租户或错资源关联为 404。停止请求网络失败时只手动查询状态，不自动重试 POST，不重新发送原消息。此版本不提供跨实例执行接管、自动补偿或运维强制停止接口。

验收记录见[本次交付账本](superpowers/progress/2026-10-10-chat-stop-delivery-ledger.md)。浏览器 fixture 证明控制台与真实服务端链路，不证明外部副作用撤销；真实 Provider 停止结果另行记录。

## 动态 HTTP 工具与 MCP 运维

动态 HTTP 工具是受治理的出站能力，不是通用代理。生产启用前应将 `cm-agent.http-tools.enabled` 设为 `true`，配置精确的 `cm-agent.http-tools.allowed-hosts`，并保持 `allow-http=false`。空白名单、私有地址、回环地址、不安全协议、跨源重定向和超过总超时的请求会被拒绝。响应大小受 `max-response-bytes` 限制；运维人员不应通过提高上限来传输文件或大对象。

请求头只保存 `secret/...` 引用。`SecretProvider` 必须由部署平台接入 secret manager，且需具有可取消的短 I/O 超时；不得把解析出的值写入日志、审计、异常、控制台或抓包导出。HTTP 客户端的域名解析与连接之间仍可能出现 DNS TOCTOU，因此生产网络必须额外限制应用出站目的地址，例如通过 egress 防火墙、受控 DNS 或受控代理。

为需要外部副作用的 HTTP 工具配置业务幂等键。网络超时、线程中断或调用端重试不表示下游操作已经停止或回滚；应在下游查询业务结果后再重试，避免重复扣款、通知或写入。调试同样可能触发真实下游调用，只授予受信人员 `tool:debug`，并对 HIGH 风险工具执行工具名称完全匹配的二次确认。

## 模型目录发现运维

模型目录发现是携带模型 API Key 的受控出站读取能力，不是通用代理。控制台仅在使用者点击“获取模型列表”时调用同源 CM Agent API；服务端分别处理草稿临时凭据和已保存配置凭据。已保存凭据绝不能因浏览器修改 Provider 或基础地址而发送到新主机。

生产环境保持 `cm-agent.model-catalog-discovery.allow-http=false`，并将 `allowed-hosts` 配为精确的模型供应商主机名。默认白名单只覆盖 OpenAI 和 DashScope 官方主机；接入私有网关前必须由部署人员审核并显式加入目标主机。请求禁止重定向，受 `timeout`、`max-response-bytes` 与 `max-models` 限制；第一版不自动分页和缓存。

服务端会拒绝回环、链路本地、私网和其他受限解析地址，但域名解析与实际连接之间仍可能有 DNS TOCTOU 风险。生产网络必须通过 egress 防火墙、受控 DNS 或受控代理限制实际出站目的地。监控 `MODEL_CATALOG_DISCOVERY` 审计失败和 `MODEL_DISCOVERY_*` 错误码；排障仅使用响应中的 `errorId`，不得记录或索取 API Key、Authorization、完整供应商响应或完整 URL。

MCP 在提交基线中默认关闭，实际开关以部署配置为准。启用 `cm-agent.mcp.enabled=true` 时，同时设置允许的 Origin/Host 白名单，并在反向代理层只公开配置的端点。`POST /mcp` 需要有效 Bearer JWT 和 `tool:mcp:invoke`；`GET /mcp` 固定为 `405`，关闭时为 `404`。每次 MCP 请求都会重新加载当前租户发布目录，取消发布、禁用或 HTTP/LOCAL 配置漂移无需等待缓存失效即可生效。MCP 调用、HTTP 工具和调试的错误与审计文字只应保留受控摘要，排障时不得要求输出 Authorization、Cookie、API Key、完整 URL 或堆栈。

## Flyway 运维

- 迁移脚本位于 `cm-agent-persistence/src/main/resources/db/migration`，由 `CmAgentFlyway` 按当前 JDBC 方言组合加载：**8 个公共迁移**（根目录 `V1`–`V7`、`V14`）+ **29 个方言迁移**（`postgresql/` 或 `mysql/` 下 `V8`–`V13`、`V15`–`V37`），单方言合计 **37 个迁移脚本（当前至 V37）**，绝不混载另一方言目录。完整版本分组见 [部署指南 · Flyway 与数据库迁移](deployment.md#flyway-与数据库迁移)。
- 严禁修改已发布的既有迁移文件（如 `V1__init_schema.sql`）；所有结构变更必须通过新增更高版本双库迁移并附带中文原生表/字段注释完成。
- **MySQL 8.4 排序规则注意事项**：新建空库应保持 MySQL 8.4 默认排序规则 `utf8mb4_0900_ai_ci`。若手工指定 `utf8mb4_unicode_ci`，`V19` 的 `skill_artifacts` 外键会因排序规则与既有租户表不一致而失败；须在建库阶段修正，不得改写已发布迁移规避。
- 重点关注含运行门禁或容量变化的节点：`V20`（MySQL 检查点扩容 `LONGTEXT`）、`V21`（执行模式排空门禁）、`V35`（会话软删除与 Run Token 用量）、`V36`（V3 系统配置热覆盖表与 `settings:*` 权限）与 `V37`（本机导入上限放宽至 16 文件 / 256KB / 512KB / 90d）。
- 发布前备份数据库，记录 `flyway_schema_history` 当前版本，并在变更窗口观察迁移日志；迁移失败时停止应用切流，不执行全局清理，按数据库备份和发布回滚预案处理。生产可由发布账号执行 DDL，再使用最小权限运行账号提供服务。

## 日志与告警

数据库失败先按页面的 `errorId` 检索服务日志，再查看 `sqlState`、`vendorCode`、
`databaseExceptionType`、`databaseReason` 和脱敏后的 `Caused by`。例如 `22001` 对应字段长度超限；
MySQL 的 `23000` 结合厂商编号区分约束错误。数据库原因使用固定分类，不输出 SQL、参数、
重复键值或失败行；未知编号仍保留编号并显示固定脱敏说明，不应通过关闭脱敏获取原文。
异常副本逐层保留原类型名称和堆栈位置，JDBC 后续异常以 `JDBC nextException` 标记；
循环、超过 16 层或 32 节点的异常链会明确截断，每节点最多保留 128 帧。
这些字段仅用于后台定位，HTTP 状态、错误码与前端消息沿用既有规则，没有新增配置或数据库迁移。

至少监控以下信号：

- `/actuator/health` 失败、应用启动失败和数据库连接池耗尽。
- Flyway 迁移失败、JDBC 写入失败和 Run 完成失败。
- 审计写入失败及其返回的 `503` 数量。
- JWT 缺失、认证失败激增、权限拒绝激增和运行失败激增。
- 模型 Provider 不可用、模型/工具 timeout、模型凭据解析失败和工具授权拒绝激增。

日志、审计响应和运维导出不得包含 JWT secret、数据库密码、模型 API Key、完整 JDBC URL、原始 prompt、工具输入输出或堆栈中的敏感配置。敏感字段只保留脱敏摘要和可关联的资源 ID。

`memory` 仅限开发和测试；其运行、工具调用和审计数据会在进程重启后丢失，不得作为生产故障恢复方案。metrics、集中式追踪和自动化容量告警尚未在当前阶段交付。

### V3 系统配置热生效与双栏运行记录排障

- **系统配置页（`/console/v3/settings.html`）**：具备 `settings:read` 即可只读核查 8 大分组的当前生效值、部署基线值、脱敏基础设施/密钥就绪状态与 `execution-mode` 只读排空计数（便于切换前快速判断是否存在在途 Run/TEST/检查点）。具备 `settings:write` 在线调整白名单热生效项或恢复部署默认值时，必须填写中文变更原因并同步落库严格审计（`SETTINGS_UPDATE`）；并发修改返回 `409 SYSTEM_SETTINGS_CONFLICT`，刷新后复核版本重试。生产 Profile 下强行开启明文 HTTP 会被 `403 SYSTEM_SETTINGS_FORBIDDEN_BY_PROFILE` 拦截。
- **双栏运行记录工作台（`/console/v3/runs.html`）**：日常排障可通过左侧 Agent/状态筛选快速定位失败或拒绝的 Run，右侧查看结构化错误信息（`errorCode`/`errorId`）、Token 用量、受治理工具调用明细及关联的项目上下文/受控操作对账状态，再用同一 `errorId` 检索后台脱敏日志。

## Harness 审批状态与停止合同

Harness 每次执行及恢复使用新的私有空目录；只有 `WAITING_APPROVAL` 的加密检查点由宿主 JDBC 持有，目录关闭不删除审批状态。恢复仍使用原 `runId` 和可信 `tenantId:principalId`，重新校验工具 ID、入参哈希、当前授权与固定技能快照，长期消息历史仍由会话服务编排。对象重建时必须使用同一数据集、相同执行模式和受控状态密钥；内存仓储不能证明进程重启恢复。

审批检查点不存在、已过期、密文损坏或数据库读取失败均拒绝恢复，不以空状态启动新执行。首次审批创建失败、决定通知失败及恢复前置失败会关闭活动 Run 并删除同一发起人的状态槽；状态清理或严格审计故障继续传播，原失败作为附加原因保留。JDBC 补偿采用短事务；数据库不可用时不能承诺已清理，按错误编号排查后核对权威状态，禁止自动重发可能产生副作用的调用。

已接受审批保留只读历史，重复决定不能重放工具。停止恢复中的 Run 时，`CANCELLING` 等待实际在途工具退出；订阅取消不能证明外部操作已停止，已发生副作用不回滚。严格工具审计失败优先收口为失败，不能误报 `CANCELLED`。等待审批、过期与批准的竞争沿用条件更新和共享短锁；不同实例不可达句柄仍返回 `RUN_CONTROL_UNAVAILABLE`，T3 不提供自动接管或提交决定后崩溃重放。

部署者需保持主机时钟同步，审批 TTL 与检查点 TTL 均依赖服务端时间。T3 的回环协议桩验证不能替代真实模型、浏览器和生产多实例验收；独立 Run/TEST 的非交互 HIGH 调用继续直接拒绝。

## 文件产物持久卷与补偿

Harness 沿用 CM Agent 固定 Skill 快照、受治理读取/脚本桥接与 ManagedSkillSandbox；不使用原生 `run_skill_code`、Shell 或 Harness 文件系统交付产物。新发布版本不会替换等待审批 Run 的版本，停用、解绑、访问纪元和必需工具授权撤销仍立即阻止继续。`SANDBOX_PREPARED` 是资源预算预留，不是脚本成功或 TEST 发布依据。

脚本文件在执行、关闭、二次授权与严格审计完成后仍为 `PENDING`，只有 Run 成功与发布审计完成才转为 `READY`。等待审批、停止、撤销或失败的文件不可下载，并由现有补偿删除。下载仍复核当前租户、原发起主体、TEST 归属、期限、独占租约和密文完整性；文件服务重建须使用同一持久卷与独立密钥。

用户停止实际脚本时，生产治理服务仅在同一可信 Run 已为 `CANCELLING`、执行线程确实中断且关闭没有附加失败的情况下，记录严格 `SKILL_EXECUTE/CANCELLED` 并返回停止信号；执行器等待在途调用退出后才交付 `CANCELLED`。普通超时、审计/状态读取失败和任何附加清理失败仍保持失败，不能按停止请求掩盖。当前实验结果与限制见 [T4 账本](superpowers/progress/2026-10-11-harness-t4-ledger.md)。

启用前创建私有持久卷并通过独立 Secret 注入文件密钥；多实例必须共享同一卷与密钥，配额和租约由 JDBC 条件更新协调。内存模式重启丢失元数据，仅用于 local/test，不能证明生产恢复。新迁移 V19 同时覆盖 PostgreSQL 16/MySQL 8.4；每表每字段有中文原生注释，旧迁移不修改。

同时备份 JDBC 元数据、密文卷与独立密钥，保持备份时点一致；丢失密钥不能恢复文件，首版没有在线密钥轮换。磁盘容量需在租户明文配额外预留每文件 32 字节包头/tag、暂存副本、元数据及备份空间。租户删除确认前继续占用预算；Run 累计预算不退还。不要通过删除数据库记录释放配额，也不要把卷暴露为静态目录。

状态为 STAGING → PENDING → READY。预留后才写暂存密文，完成认证和刷盘后原子移动；因此正常链路不会产生无元数据的新文件。Run 成功持久化和严格审计后才发布，失败标记 DELETING。周期扫描补偿 DELETING、过期 READY 和超过 24 小时的暂存；有效审批的 PENDING 保留且不可下载。删除和下载独占租约默认五分钟，旧令牌不能释放新租约；删除失败保持容量并在下次扫描重试。发生备份恢复、手工移卷等外部不一致时需停机对账，禁止全局删除或擅自发布 PENDING。

下载前完整解密、认证、摘要和大小校验并写严格开始审计，再发送附件。进程只持有每文件最多 4 MiB、每实例最多四个下载的明文；前端最多两个并发下载。响应头提交后的网络中断无法改写 HTTP 状态，按 `X-Error-Id` 定位相同编号的中断日志与审计，浏览器核对实际字节。完成审计故障也记录同编号，不能将开始审计当作下载完成证据。

`SKILL_ARTIFACT_INVALID` 对应 400，文件预算不足为 `SKILL_ARTIFACT_LIMIT_EXCEEDED`/413，资源不可见为 404，已授权过期为 410，存储、认证损坏或租约不可用为 503。日志应只含可信归属、错误编号与安全堆栈位置，不应输出文件、密钥、脚本或内部路径。

已知实现差异：当前代码在启用文件产物并解析容器回传协议时，`SkillArtifactProtocol.read` 捕获部分解析或流异常后会直接记录原始异常和堆栈，该条日志没有关联编号；异常内容是否包含敏感信息取决于来源。本轮静态核查未证明实际泄露，也未验证目标环境的日志过滤。修复前应限制该日志的访问和传播，并按敏感信息管理现有日志；不要把这项限制解释成已经满足脱敏规范。代码位置和待核实范围见[文档复核账本](superpowers/progress/2026-11-17-docs-usability-review-ledger.md#r1-全面复核2026-11-17)。

## 工作区目录选择运维

部署者先创建专用私有资料根及显式参考文件；只允许服务账号/部署管理员写入。Linux 使用私有权限及安全目录句柄，Windows 使用私有 ACL 并复核目录身份；根内不能植入链接或路径别名。容器可将独立资料目录以只读卷映射到配置路径，例如 `-v /srv/cm-agent-reference:/srv/cm-agent-reference:ro`；不得挂载应用仓库、用户主目录、Docker socket 或任意磁盘根来扩大读取范围。本能力不改变 Harness 原生临时目录，不启用其文件/Shell 工具，也不向 Skill 沙箱挂载资料根。

同一部署的多个实例应看到一致目录登记和权限；生产使用 JDBC，memory 绑定重启即丢失。应用 V22 后保留原检查点加密密钥及元数据备份。每个 Run 固定目录声明身份和正文快照：只更新文件正文影响新 Run，原审批恢复使用旧密文；改变根、目录、声明文件集合、租户/Agent 授权或停用登记，会让旧 SELECTED 会话/运行失效，不能静默换目录。关闭功能同样拒绝 SELECTED，DEFAULT 保留原规则，NONE 不注入旧映射。

撤销时通过部署配置停用对应项并按现有配置发布流程重启/滚动更新；首版无 Web catalog 管理入口。用户看到失效状态后应联系管理员并新建会话。不要删除活动/待审批 Run 的固定元数据或加密快照来尝试修复，缺失、过期、损坏均应失败关闭；使用前端 errorId 定位安全诊断日志，不记录资料正文或完整宿主路径。

回退前排空所有 SELECTED 活动与待审批 Run，停止新建选择会话，备份数据库、固定元数据及加密密钥；确认旧版本不会恢复选定目录运行后再按部署流程回退。保留新增表，不自动反向执行或修改历史 Flyway 迁移。普通旧调用兼容不代表可以无条件混跑不识别 SELECTED 的旧实例。

本次实现工作包见 [实施账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。真实 Provider、浏览器和 JDBC 进程重启门禁需分别核对实际证据，回环协议桩与仓储重建不能替代这些门禁。

## Windows登记资料ACL部署与回退

升级Server时包含`net.java.dev.jna:jna:5.17.0`运行时依赖并按现有流程重启；不要只替换类文件而遗漏JAR。没有新增配置键、表或Flyway迁移，现有catalog/bindings和JWT/RBAC规则不变。实际SID判定和适用范围见[配置说明](configuration.md#windows登记参考资料权限)。

部署者应先核实Server的Windows运行账户、登记根所有者和选中文件路径，再在专用资料目录配置权限。可以保留可信所有者、LocalSystem和本机内置Administrators的显式/继承允许项；无需为了本功能删除正常系统管理权限。Everyone、Users、Authenticated Users等其他主体的ALLOW仍会拒绝，不能通过给这些组增加读取权限来排障。若父目录继承了过宽权限，在专用根按管理员流程隔离继承并保留服务账户访问；不修改盘符根，不批量覆盖无关目录，不先删除自己的访问项造成锁定。

不仅检查根：逐项核对catalog/bindings声明的中间目录和文件是否拥有额外ACL。仅正常登记项可见不代表正文读取成功。使用页面errorId查同号WORKSPACE_CONTEXT日志；不要向日志复制ACL原文、资料正文、路径或凭据。ACL不可信为WORKSPACE_CONTEXT_INVALID；原生依赖/描述符读取基础设施失败为WORKSPACE_CONTEXT_UNAVAILABLE，按安全中文原因区分处理。

应用不自动修复用户目录权限、不创建业务Shell命令、不提权。测试只在自建随机目录设置合成ACL，不得套用测试清理到真实reference/imports。当前Windows10/Java21/JNA5.17.0的真实NTFS和两策略回环合同证据见[当前账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)，其他Windows版本/语言环境未实测不能宣称通过；回环模型不等于真实Provider验收。

审批期间更改原文件ACL为不可信会阻止恢复，不要靠删检查点或改成DEFAULT绕过。源正文修改/删除仍以原快照为准，只检查仍存在的原路径及存活祖先；根缺失或不可信则拒绝。若要回退到owner-only旧版本，先停止新增相关运行并排空活动/待审批Run，备份原ACL和数据；仅回退R2变更，不能丢弃R1在途代码、Run协议或历史迁移。旧实例会再次拒绝SYSTEM/Administrators额外允许项，按回退版本重新安排专用目录权限或暂停相应来源，不反向删表或静默换资料。上传密文、Skill产物和Harness目录不随本次回退改变权限。

## 本机只读导入存储维护（T9）

T9 建立导入存储基线，T10 提供受控上传 API 和 owner 隔离；后续代码已接入条件化的 IMPORTED 绑定与运行链，控制台也有目录选择入口。代码接线不能替代原生窗口、真实 Provider 等 T11–T14 整体验收，详情见[实施账本](superpowers/progress/2026-10-27-workspace-directory-selection-implementation-ledger.md)。部署须执行对应数据库方言的完整迁移链，导入相关结构至少需要 V24；保留 V22/V23 历史迁移和原三态记录。生产使用JDBC；memory仅local/test，不能作为持久导入方案。

部署私有卷须配置独立密钥并备份卷与数据库；重建进程或实例时保留同一密钥，缺失/错配/损坏密文会拒绝读取，不重新找本机目录或回退DEFAULT。目录位置不接收浏览器绝对路径。当前仅支持已验证本地文件锁及原子移动的私有文件系统，多主机共享卷与其他存储适配尚未验收。

清理任务最多扫描100个候选；先获取GC租约，事务外删除密文与固定暂存文件，最后确认reclaimed归还容量。崩溃或清理失败保留配额，后续扫描可重试；仍有读取/上传租约时不删除。逻辑撤销立即阻止新的引用，已有读取租约释放或到期后才能物理回收；撤销/到期不能续期读取。停止仅应释放所属 Run 的引用；运行接线的整体边界仍需按原 T11–T14 验收。

密文删除后保留零正文的`.deleted`标记、锁文件及数据库tombstone，用于阻止过期上传者在GC后重新发布；它们与已知批次关联，不属于可任意删除的孤立文件。不得仅把数据库置为reclaimed却跳过真实删除，也不得手工删除这些围栏来恢复导入。发现清理失败时，以日志的errorId及WORKSPACE_IMPORT_CLEANUP_FAILED定位；日志不含资料、文件名、底层路径或凭据。关闭新上传不应移除已配置的卷/密钥，既有到期清理仍需访问它们。

回退不反向迁移或删除导入表。使用 IMPORTED 时，先禁止新增导入及绑定、排空活动/待审批 Run，再保留元数据、密文和密钥备份；不识别 IMPORTED 的旧实例不能接管此类运行。T9 形成时运行入口拒绝 IMPORTED；后续已接入条件化绑定和运行，原三态功能保持原边界。

### T10结果未知、拒绝审计和兼容边界

客户端每次明确确认生成新的requestId；创建响应未知先GET by-request，已知批次先GET状态，不能自动重试写请求。DRAFT保留配额；同一次确认不重复创建，已确认文件不覆盖。complete会复核全部真实密文，可恢复“密文已落盘但接收确认未提交”的崩溃窗口。丢失/损坏的已确认密文失败关闭；不能重新从用户电脑路径读取或换成DEFAULT。

HTTP正文总等待5秒、4个无队列读取槽；真实底层流若不响应中断仍占槽，后续正文请求429，GET核对不依赖读取池。memory仅测试：成功审计失败后撤销已变更批次，不留下可用但未审计的READY。JDBC成功状态和审计在同一短事务；文件写入/校验在事务外。拒绝发生在外层会话短事务时，使用DeferredWorkspaceFailure等业务回滚释放租户锁后再完成严格审计和同号诊断，不能在外层锁内另开事务自锁，也不能让拒绝审计随业务回滚消失。

私有派生资源的列表在游标/LIMIT之前过滤，详情/消息/审批/技能记录/停止入口复核固定Run和会话来源。对外复用原路由缺失时的404 code/message，避免错误差异成为存在性探针；后台治理分类WORKSPACE_RESOURCE_NOT_FOUND和前端共享同一errorId。原三态有效资源的权限保持原语义；自定义仓储需实现listVisible，旧实现默认拒绝而不泄露私有列表。

密文固定期限不等于清单元数据自动擦除：当前保留已知批次、manifest及请求关联tombstone供历史核对和围栏使用，仅原主体可查；尚无自动清单元数据擦除功能。当前 `runtimeAvailable` 取决于顶层和导入开关、私有存储及 Run/会话仓储的来源协议支持；`bindable` 还要求批次在当前时间可用。绑定与运行仍会检查归属、期限、预算和其他安全条件，`bindable=true` 不保证最终运行成功。T10 形成时这两个标志固定为 false，后续代码已接线；原生窗口与真实 Provider 等 T11–T14 整体验收尚未完成，不能把代码存在视为完整功能发布。上传实际开关以合并配置为准。

## 本地项目开发工作区运维

当前功能未公开发布，`cm-agent.local-projects.enabled` 的属性初始值及 `application-local.yml` 默认值均为关闭，外部或 `.env` 配置可显式覆盖（配置层次见 [内置配置层次与单位约定](configuration.md#内置配置层次与单位约定)）。仅支持 Windows x64 上 Server 与项目同机的交互式桌面 `local`/`test` 部署，不适用于远程网页选择用户电脑目录或 Windows 无桌面服务。配置前置条件、工具链字段和固定预算见[本地项目配置](configuration.md#本地项目开发工作区)。该功能在原目录操作，不复制项目，不要求 Git；所有变更和命令仍应使用已有版本管理与独立备份。

### 启用与首次核验

1. 按既有流程备份数据库，升级对应 PostgreSQL/MySQL 方言至当前迁移头（本地项目表自 V26 引入，保留既有迁移原文）；不得手工删除来源见证、绑定或操作记录来回退 DEFAULT。项目仓储、绑定、操作和严格审计的 `JdbcClient`/`TransactionTemplate` 须共用 DataSource。
2. 为运行账号预建一个新的空私有本机状态目录，检查所有者和 ACL，仅允许可信所有者、固定 SID 的 SYSTEM/Administrators；确认不是应用工作目录、其重叠目录、用户主目录及其祖先、网络卷或链接。不要为了启用功能批量修改用户项目 ACL。保留稳定节点 ID、原持久模型凭据主密钥和状态目录；不可生成临时替代品。
3. 默认显式监听 `127.0.0.1` 或 IPv6 回环并配置精确回环页面源，关闭转发头和 Studio，启用 JDBC 与真实 ReAct/受控 Harness 审批运行时。确有远程访问需要时，须先评估远端用户可操作 Server 本机项目的风险，再按[配置说明](configuration.md#本地项目开发工作区)显式开启非回环访问、配置精确来源并落实 HTTPS、防火墙和网络隔离；原生窗口仍在 Server 桌面打开。一次只允许一个实例持有私有状态锁；配置不完整、锁占用或恢复失败时应拒绝启动，不能改用无锁、memory 或模拟运行时绕过。
4. 在隔离的自建测试项目验证原生窗口的“使用此文件夹”与“取消”。取消不应生成可消费目录票据；原生对话框仍需在桌面关闭，服务不强制操作用户窗口。关闭后才重新发起选择，不循环弹窗。登记项目不接受手写宿主绝对路径。
5. 分别配置原主体的四项项目明细权限、Agent 运行/审批权限及工具管理权限。Java 默认及 `test` Profile 下 `cm-agent.local-projects.bootstrap-permissions` 为空，`application-local.yml` 已预置上述四项开发权限；其他非生产环境按需显式列出并重新登录。为项目 Agent 授权固定工具支持分级档位接口 `GET/PUT /api/projects/tools/agents/{agentId}`（`NONE`/`READ_ONLY`/`READ_WRITE`/`FULL`，V3 聊天页亦提供一键开启）及兼容的 `POST` 补齐接口；已有合法拒绝不静默覆盖，普通用户权限不会自动提升。先核验目录/文本/搜索和固定 Agent 会话，再在自建文件上验证精确文件提案、HIGH 拒绝/批准、外部修改冲突、条件撤销。
6. 命令工具链从空配置开始，按需加入经过核实的绝对 `.exe`、固定前缀和显式环境；不扫描 PATH，不继承 Server 全量环境。先用安全夹具验证程序/构建摘要变化会拒绝旧提案、超时、输出截断和本次 Job 进程树停止，再允许项目构建。不要把 `build=true` 当作信任任意项目脚本或免审批。

操作者应通过配置中完全一致的页面来源访问控制台（默认 V3 为 `/console/v3/chat.html`，原 `/console/v3/projects(.html)` 已下线并 302 归位至聊天工作区，项目管理、搜索、对账与工具登记分别位于侧栏菜单、右侧工作台、双栏运行记录页与工具治理页；V2 兼容入口仍保留 `/console/v2/projects.html`），不能混用 `localhost`、`127.0.0.1` 或不同端口。API 要求本机项目标记头，默认要求连接双方回环；仅显式启用非回环访问时放宽地址限制，Host、Origin、Fetch Metadata 和转发头检查仍生效。代理或隧道携带转发头会被拒绝；不要通过删除来源检查解决入口错误。每次失败核对页面的中文原因、`errorCode` 和 `errorId`，后台按同号检索，不复制凭据、正文或原始异常到排查记录。

固定项目工具登记沿用既有工具表；`endpoint` 是非空的 `local-project:KIND` 逻辑标识，不能按地址联网或执行。无需新增迁移，也不能为登记失败去放宽工具表约束；应核对当前版本、登录权限和同号诊断。

### 执行、停止与结果未知

文件应用与命令派发都依赖不可变 `operationId`、版本、digest 和同一 Run 的逐调用 HIGH 决定；批准后以持久 CAS 至多派发一次。原生文件/进程副作用与数据库不是原子事务，网络中断、超时或持久化失败不能按失败页面推定“没有执行”。请求结果未知时先读取原操作，不重发批准、文件应用或命令启动，不更换 ID 伪装重试。

命令在原项目工作目录运行，继承服务账号权限，可能操作目录外资源、网络和插件。Job 仅限制本次进程树的生命周期，不提供 OS 沙箱，也不会通过 PID/名称扫杀其他进程。停止按钮只发出本次 Job 的停止请求，须继续核对退出状态；已发生的文件、网络或其他外部副作用不会随停止自动撤销。

`RUNNING` 或 `UNKNOWN` 的副作用阻止新操作和项目归档。文件核对仅在具有完整前后状态与原生身份/权限证据时收口；证据不足继续保持 UNKNOWN。原主体在原节点人工核实后，可使用操作历史中的明确确认入口，将精确当前版本的 UNKNOWN 原意图终结为 `CANCELLED`，同时接受可能已发生的副作用；需要 `project:manage`、`agent:run` 及该类操作的写入/执行权限。此入口只改元数据，不打开项目根、不解密正文、不杀进程、不撤销、不重放，也不是后续操作的 HIGH 批准。版本冲突或响应丢失后先刷新原记录，不自动重试。

### 重启恢复与私有材料清理

冷启动在接受新请求前，仅按当前固定节点及长期来源发现失联的 `RUNNING`/`CANCELLING` 项目 Run：将已派发操作推进 UNKNOWN、失联 Run 收口 FAILED，并记录同事务审计；不重放模型、命令或文件操作。待审批状态保留检查点，恢复仍需原主体、原节点、原根身份、原密钥、原工具集合及当前有效权限。来源或根不可用时保持拒绝，不重新选目录替代旧绑定。

读取快照是每个 Run 最多 32 个文件、合计 2 MiB 的首次脱敏全文；审批等待保持固定快照，恢复不会重新读取外部新正文。终态或到期后清理快照。浏览器预览是实时内容，可能与已冻结 Run 不同，应核对引用中的 SHA256。

文件恢复材料和命令清单按创建时间固定保留 7 天，查看/审批不续期；后台每 5 分钟分批清理私有材料。未派发的到期意图先条件取消再擦除，已知终态/UNKNOWN 保留操作元数据墓碑，RUNNING 不由保留清理擅自结束或重放。文件恢复区最多 100 MiB/项目，并非节点总容量限制；运维仍应监控状态卷和数据库空间。七天后不能依赖应用自动撤销，私有恢复区也不是项目备份。

命令 stdout/stderr 仅为当前实例的有界脱敏缓存，最多 32 份，无持久输出恢复；重启或淘汰后不可取回。`outputAvailable=false` 表示输出不可用，不等于命令没有输出或没有执行。保留数据库、主密钥和私有状态卷的一致备份；恢复期间保持停止派发，不能把项目文件回滚与命令外部副作用回滚混为一谈。

### 归档、关闭与回退

归档仅更新登记元数据，不删除或移动原目录、不清空会话和操作历史。归档前拒绝仍有运行、待审批、停止中或 UNKNOWN 副作用的项目；历史仍按原 owner 和来源读取，归档后不允许活文件浏览、新会话、发送或新副作用。恢复材料到期不影响历史元数据的归属校验。

关闭前先停止新请求并排空/核对项目 Run、审批和本机 Job，保留数据库、节点、密钥和状态目录；关闭配置不能作为停止已运行程序的替代手段。关闭后不再装配项目能力，不能将项目历史经普通会话或参考目录入口读取执行。即使活动 Run 已排空，历史来源 4 仍要求可识别它的读取闸门；禁止与不认识协议 4 的旧二进制混跑同库。回退须使用保留拒绝闸门的兼容版本，或独立验证的数据恢复方案，不反向删表、不抹除来源见证。

### 历史验证适用范围

历史记录中，Rocky 容器上的 PostgreSQL 16/MySQL 8.4 持久化套件运行 92 项，覆盖 V26、归属、分页、并发派发和恢复仓储合同；Windows 原生夹具、服务/控制器合同、SDK 回环与前端模拟 API 也有各自证据。项目模式真实 Provider 与读取的证据和适用范围见[项目页账本](superpowers/progress/2026-11-03-projects-page-ledger.md)，不能代替其他平台、远程 TLS 或多实例验收。上述结果只适用于形成时的版本和环境；当前提交状态须核对 Git，部署状态须核对目标环境，不能由历史账本推断。

### 已配对设备项目文件变更与命令纵切

协议 5 用于已配对设备项目，V29 增加设备项目、加密变更操作、命令、任务、会话和 Run 来源表。当前实际交付为目录选择、有界目录/文本/搜索、Run 级固定读取快照、变更提案、HIGH 审批后的条件应用、条件撤销提案、状态查询、项目页精确预览，以及显式固定工具链的命令提议、精确审批、启动、状态、停止和 UNKNOWN 人工对账。功能默认关闭，关闭时普通项目页、本机项目和普通设备操作保持原语义。

排障时先看操作编号、计划摘要、稳定错误码、`errorId` 和 `displayExact`。`APPLYING` 或 `UNKNOWN` 仍可能发生本机副作用，不能重复派发；客户端 `~/.cm-agent/client-project-operations` 回执与 Server 状态必须交叉核对。命令还要同时核对命令状态、退出码、输出是否截断和 `~/.cm-agent/client-project-commands` 回执。工具链未配置时先核对 `~/.cm-agent/client-toolchains.json` 或启动参数 `cm.agent.client.toolchains.path`；可执行文件、固定参数、环境或主要构建配置在批准后变化时会拒绝旧许可，需重新形成计划和审批。

命令停止请求只表示设备应停止本次根进程树，不是退出证明。设备状态仍是 `RUNNING`、`STOP_REQUESTED` 或任务没有可信回报时，不得手工作为成功；Run 完成屏障超时会登记停止并把未决命令收口为 UNKNOWN，项目仍保持逻辑和物理根隔离。人工确认 UNKNOWN 只记录已经接受外部副作用，不释放隔离、不重放命令。只有客户端提供可验证退出证据或受控设备重登/恢复流程证明旧许可失效且进程静止后，才能解除同根新副作用限制。客户端进程退出会发起停止并等待有界收口，但断电、Windows 注销、主动脱离进程树的后代、脚本/插件/依赖和外部服务副作用仍需要本机人工检查。

启用前应按[设备项目交付账本](superpowers/progress/2026-11-09-client-project-workspace-delivery-ledger.md)复核 Rocky 双库迁移与注释、远程 HTTPS、真实 Windows 目录/文件竞争与进程树停止、设备撤销、真实 Provider、浏览器及客户端崩溃/重启等门禁。历史记录不能替代对当前版本与目标环境的验证；提交与部署状态分别以 Git 和目标环境为准。

## Windows x64 桌面版与试装

桌面包自带 Java 21，以当前 Windows 用户身份运行，默认监听 `127.0.0.1:18180`；关闭窗口会依次优雅停止本机服务与内嵌数据库。当前提供两种打包外壳与两种数据库运行模式：

| 形态 | 打包脚本 | 默认控制台入口 | 内嵌 PG 16 目录位置 | 适用场景 |
| --- | --- | --- | --- | --- |
| **Electron 独立窗口版** | `scripts/package-windows-desktop.ps1` | 原生窗口直达 **V3**（`/console/v3/chat.html`） | `resources\backend\postgres` | 推荐离线单机独立桌面体验（托盘/菜单/单实例） |
| **`jpackage` 浏览器版** | `scripts/package-windows-pilot.ps1` | 系统浏览器打开 **V2**（`/console/v2/chat.html`） | `app\postgres`（离线模式）或无（外部 JDBC） | 兼容既有 MSI / AppImage 试装与外部数据库环境 |

18180 被其他程序占用时，启动器会自动改用系统分配的回环临时端口（最多尝试 3 个），本机项目来源白名单随实际端口生成。浏览器 localStorage 按端口隔离，换端口后控制台的本地偏好需要重新设置，因此仍优先使用固定端口。通过 `CM_AGENT_PILOT_PORT` 显式指定的端口不会回退，端口被占用时启动失败，窗口显示错误码 `PILOT_PORT_UNAVAILABLE` 和诊断编号。

启动器按安装包是否内置 PostgreSQL 16 运行时自动选择模式（也可用 `CM_AGENT_PILOT_MODE=standalone|external` 显式覆盖）：

### 离线单机模式（免数据库配置，内嵌 PostgreSQL 16）

安装包内置了 PostgreSQL 16（`jpackage` 为 `app\postgres`，Electron 为 `resources\backend\postgres`，或经 `CM_AGENT_PILOT_POSTGRES_DIR` 指定）且未显式指定 `external` 时，启动器自动进入离线单机模式，默认数据目录为独立的 `%LOCALAPPDATA%\CM Agent Desktop Data`（可通过 `CM_AGENT_PILOT_HOME` 覆盖），避免被同机历史试装目录中的 `pilot.properties` 干扰：

1. **内嵌数据库：** 自动查找内置 PostgreSQL 16 运行时，首次运行自动执行 `initdb`（UTF-8、`--locale=C`、`scram-sha-256`）并在空闲回环端口启动数据库，自动建库 `cm_agent` 并运行全部 **37 个 Flyway 迁移脚本**（8 个公共迁移 + 29 个 PostgreSQL 方言迁移，当前至 `V37`）。
2. **自动密钥管理：** 首次启动自动使用加密安全随机数生成内嵌数据库密码、JWT 签名密钥、256 位 AES 模型凭据主密钥与初始管理员密码，写入当前登录用户的 Windows 凭据管理器（前缀 `CM-Agent/Desktop/`）；数据目录中的 `desktop-meta.properties` 仅保存节点标识和凭据引用，不存明文秘密。后续启动时凭据缺失会拒绝启动（错误码 `PILOT_CREDENTIAL_UNAVAILABLE`），不会覆盖既有主密钥。
3. **一键免密打开与手工登录：** 启动器签发仅限本机回环、60 秒有效的一次性登录票据，直接写入 HttpOnly 会话 Cookie 进入控制台（Electron 壳直达 V3，jpackage 启动器打开 V2）。需要在无痕窗口或其他标签页手工登录时，可通过「复制管理员密码」获取 `admin` 凭据。
4. **高级覆盖：** 如需在离线单机版登记受信任的本机命令工具链，可在数据目录新增可选的 `desktop-override.properties`；其中的配置优先级低于固定安全项与凭据库秘密，不能覆盖监听地址、数据库凭据或密钥。

### 独立窗口桌面版（Electron 外壳 + 内嵌 PostgreSQL 16）

除了原 `jpackage` + 外部浏览器试装方式外，仓库提供基于 Electron 的独立桌面外壳（[cm-agent-desktop](../cm-agent-desktop)），双击 `CM Agent.exe` 后直接在原生独立窗口中展示启动进度页并无缝进入 V3 控制台，提供中文菜单栏、系统托盘、单实例激活，关闭窗口时通过私有标准输入管道优雅停止 Spring 与内嵌 PostgreSQL 16（主进程异常退出时也会自动触发 EOF 停机，防止残留孤儿进程）。

构建步骤（Windows x64 + JDK 21 + Node.js）：

```powershell
Push-Location .\cm-agent-desktop
$env:ELECTRON_MIRROR = 'https://npmmirror.com/mirrors/electron/'
npm install
Pop-Location

$env:JAVA_HOME = 'C:\path\to\jdk-21'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"
mvn -q -pl cm-agent-server -am -DskipTests install
mvn -q -pl cm-agent-server -DskipTests package spring-boot:repackage

.\scripts\package-windows-desktop.ps1 `
  -JavaHome $env:JAVA_HOME `
  -ServerJar '.\cm-agent-server\target\cm-agent-server-0.1.0-SNAPSHOT.jar' `
  -OutputDirectory '.\output\cm-agent-desktop-0.1.0' `
  -PostgresZip '.\output\downloads\postgresql-16.16-3-windows-x64-binaries.zip'
```

### 外部 JDBC 试装模式

安装包未内置 PostgreSQL 16，或显式设置 `CM_AGENT_PILOT_MODE=external` 时，沿用既有外部数据库试装流程与 `%LOCALAPPDATA%\CM Agent Pilot Data` 目录：

1. 试装管理员在当前用户的 `%LOCALAPPDATA%\CM Agent Pilot Data` 下准备 `pilot.properties`，参考[试装配置模板](../scripts/windows-pilot.properties.example)。数据源使用已配置的 JDBC。凭据文件和运行状态目录应仅允许当前用户及 Windows 系统账户访问。
2. 安装 MSI，从开始菜单打开 **CM Agent Pilot**，并使用该试装服务的账号登录。有独立测试需要时，可通过 `CM_AGENT_PILOT_HOME` 和 `CM_AGENT_PILOT_PORT` 指定单独的本机目录和端口。
3. 管理员预先配置模型和项目 Agent，并通过 `POST /api/projects/tools/agents/{agentId}` 为该 Agent 准备固定项目工具授权。聊天页选择项目模式与 Agent，再点击「选择文件夹」。新会话的项目绑定从创建起固定。
4. 聊天页默认「高风险时询问」。三档均只使用已获准项目及工具链，命令参数采用部署配置的固定组合。文件修改、命令执行和发给在线模型的项目片段按当前 Run 的授权决定执行或显示审批。

启动失败时按窗口显示的诊断编号查询数据目录下的 `launcher.log`；离线单机模式内嵌数据库日志位于数据目录的 `postgres.log`。常见稳定错误码包括：`PILOT_POSTGRES_MISSING`（未找到内嵌 PostgreSQL 16）、`PILOT_POSTGRES_VERSION_UNSUPPORTED`（非 16 主版本）、`PILOT_POSTGRES_DATA_CORRUPT`（`pgdata` 损坏或非空无版本标记）、`PILOT_POSTGRES_INIT_FAILED` / `PILOT_POSTGRES_START_FAILED`、`PILOT_POSTGRES_ALREADY_RUNNING`、`PILOT_CREDENTIAL_UNAVAILABLE`、`PILOT_PORT_UNAVAILABLE`、`PILOT_ALREADY_RUNNING`（已有同数据目录实例在运行）、`PILOT_JDBC_UNAVAILABLE`（外部 JDBC 模式无法建连）、`PILOT_SERVER_START_FAILED`（后端启动失败）与 `DESKTOP_BACKEND_MISSING`（Electron 壳缺失后端运行时目录）。

构建需要 Windows x64、JDK 21（构建 MSI 另需 WiX v3；免安装绿色文件夹使用 `-Type AppImage`）。使用 Maven 生成 Spring Boot 可执行 Server JAR，再执行[打包脚本](../scripts/package-windows-pilot.ps1)。打包离线单机版时，通过 `-PostgresZip <官方 PostgreSQL 16 Windows x64 zip>` 或 `-PostgresDirectory <已解压的 PG 16 目录>` 将裁剪后的 `bin`/`lib`/`share` 随包打入 `app\postgres`。脚本在暂存副本中移除内嵌的 `application*` 配置，确保构建机开发配置不会进入安装包。

### GitHub Actions 客户端产物构建与发布

仓库通过 [`.github/workflows/client-release.yml`](../.github/workflows/client-release.yml) 统一构建并分发两类客户端产物：

- **本机客户端 Fat JAR**：在 `ubuntu-latest` 上执行 `mvn -B -pl cm-agent-local-client -am test package`，校验 `META-INF/MANIFEST.MF` 主类入口后产出 `cm-agent-local-client-<version>-all.jar`（跨平台运行，需 JDK 21）。
- **Windows 离线单机桌面版**：在 `windows-latest` 上先执行 `mvn -B -pl cm-agent-server -am -DskipTests install` 与 `mvn -B -pl cm-agent-server -DskipTests package spring-boot:repackage`，再结合 `cm-agent-desktop`（Electron 35）及 [`package-windows-desktop.ps1`](../scripts/package-windows-desktop.ps1) 生成带 `jlink` 精简 JRE 21 的桌面包，默认下载并校验 EDB PostgreSQL `16.16-3` Windows x64 二进制压缩包（SHA-256 严格比对后仅保留 `bin`/`lib`/`share`）内嵌至 `resources\backend\postgres`，最终压缩为 `cm-agent-desktop-<version>-win-x64-standalone.zip`。

支持两种触发方式：

1. **手动触发（`workflow_dispatch`）**：在 GitHub Actions 页面触发，产物上传为保留 30 天的 Workflow Artifacts（`cm-agent-local-client-<version>` 与 `cm-agent-desktop-<version>-win-x64`）。可选参数包括 `include_postgres`（默认 `true`，设为 `false` 时生成 `*-external-db.zip`）、`artifact_version`、`postgres_version` 与 `postgres_sha256`；修改 `postgres_version` 时必须同步提供对应版本的 64 位 `postgres_sha256`。
2. **标签发布（`v*` Tag）**：推送匹配 `v*` 的 Git 标签后自动构建双端产物（强制内嵌 PostgreSQL 16），汇总生成 `SHA256SUMS.txt` 并执行 `sha256sum -c` 校验，随后幂等创建或更新对应的 GitHub Release（含 `-` 后缀的 Tag 自动标记为 Pre-release）。

> **下载与安全提醒**：打包脚本会自动移除构建产物中内嵌的 `application*.properties/yaml/yml` 与 `.env*`，且工作流在干净的 GitHub Runner 中构建以隔离本地开发配置。当前 `CM Agent.exe` 尚未附加商业代码签名证书，首次运行遇到 Windows SmartScreen 提示时应先对照 Release 中的 `SHA256SUMS.txt` 核验压缩包哈希。

## 本机运行管理脚本

使用 [manage-local-runtime.ps1](../scripts/manage-local-runtime.ps1) 统一管理 8080 服务端和本机客户端：

```powershell
.\scripts\manage-local-runtime.ps1 status
.\scripts\manage-local-runtime.ps1 start
.\scripts\manage-local-runtime.ps1 stop
.\scripts\manage-local-runtime.ps1 restart
```

默认 `Target=both`，同时操作服务端和客户端；仅操作一端时使用 `-Target server` 或 `-Target client`。`restart -Build` 会先构建客户端 fat JAR、安装服务端依赖并更新运行包。脚本启动服务端后会等待 `/actuator/health` 返回 200，再启动客户端；停止时先关闭客户端，不删除设备身份或配对关系。

默认路径可通过 `-ProjectRoot`、`-RuntimeDirectory`、`-JavaHome`、`-MavenExecutable`、`-Port` 和 `-TimeoutSeconds` 覆盖（注意：Windows 版脚本中的默认路径含历史开发机默认值，在其他主机运行前务必按本机环境显式传入 `-JavaHome`、`-MavenExecutable` 与 `-RuntimeDirectory`）。日志位于运行目录的 `server-8080.*.log` 与 `client-run.*.log`。脚本只从 `.env` 写入进程环境，不显示密钥值；它不是 Windows 服务，电脑重启后仍需手动执行 `start`。

当前内置 `application-local.yml` 默认监听回环 `127.0.0.1` 并关闭非回环访问；如需局域网联调，须通过 `.env` 显式开启 `CM_AGENT_SERVER_ADDRESS=0.0.0.0` 及对应的非回环白名单开关。生产 profile 严禁启用本机项目非回环访问；Host、Origin、`X-CM-Agent-Local-Project`、Fetch Metadata 和转发头拒绝检查始终生效，`0.0.0.0` 通配地址不能作为浏览器来源。启用非回环访问会让远端会话操作服务端所在电脑的项目文件，属于高风险操作，必须配合 HTTPS、防火墙和网络隔离并在不需要时关闭。

Linux 使用 [manage-local-runtime.sh](../scripts/manage-local-runtime.sh)，保持相同的动作和目标语义：

```bash
chmod +x scripts/manage-local-runtime.sh
scripts/manage-local-runtime.sh status
scripts/manage-local-runtime.sh start
scripts/manage-local-runtime.sh stop
scripts/manage-local-runtime.sh restart
scripts/manage-local-runtime.sh start --target client
scripts/manage-local-runtime.sh restart --target server --build
```

Linux 版默认可执行文件来自 `JAVA_HOME` 或 `PATH`，Maven 来自 `PATH`，运行目录为 `${XDG_STATE_HOME:-$HOME/.local/state}/cm-agent/local-runtime`。目标机应安装 JDK 21；使用 `--build` 时还需要 Maven 3.9+。可通过 `--project-root`、`--runtime-dir`、`--java-home`、`--maven`、`--port` 和 `--timeout` 覆盖默认值。脚本使用 `nohup` 后台启动，停止时先关闭客户端，不删除 `~/.cm-agent/local-client/identity.json` 或配对关系。Linux 版也不是 systemd 服务，主机重启后需重新执行 `start`。

无法使用 Secret Service 的 Linux 客户端会使用加密口令身份。此类环境必须额外指定客户端状态目录和仅当前用户可读的 600 权限口令文件：

```bash
scripts/manage-local-runtime.sh start --target client \
  --client-state-dir /srv/cm-agent/local-client-state \
  --client-password-file /srv/cm-agent/secrets/client.pass
```

脚本需要 `python3` 为客户端提供伪终端，并等待 Java 关闭终端回显后再输入单行口令；口令不会出现在命令行、普通日志或终端转录中。缺少 `python3` 时脚本拒绝启动 PASSWORD 身份，不会退化到明文或弱口令方案。

2026-11-05 已在 Rocky Linux 9.3、JDK 21、MySQL 8.4 上完成 `restart --build` 验收：Flyway v28、服务端 HTTP 200、真实 Linux 设备配对 ACTIVE、客户端持续完成签名挑战。该次构建使用主机现有 Maven 3.6.3 成功，但生产环境仍按项目要求使用 Maven 3.9+。（MySQL 8.4 默认排序规则 `utf8mb4_0900_ai_ci` 要求已统一归入 [Flyway 运维](#flyway-运维)。）

在同一验收实例上，真实 DashScope `qwen-plus` 已通过 `FULL_ACCESS + READ_ONLY` 单轮授权调用 `local_client_read_files`。Run、工具调用和本机操作均为 `SUCCEEDED`，最终结果包含客户端侧文件原文。目标 Linux 无法直连模型时应配置受控 HTTPS 出网代理；该代理必须只对回环或受信网段开放，不得把模型 API Key 写入代理日志或命令行。

### 设备项目命令重启后的 UNKNOWN 核对

重启后的客户端会把孤立运行回执改记为 UNKNOWN；状态任务成功仅表示回报已接收，不代表原命令成功或进程静止。Server 保留最后已核验输出及序号。原主体在项目页核对命令状态、输出、本机回执和真实进程后，可以勾选并提交 UNKNOWN 对账；该操作只写元数据审计，不改变命令版本和 UNKNOWN 状态，也不释放项目隔离或自动重放。项目归档遇到 UNKNOWN 返回 409，应按命令编号继续核对，不要删除回执或直接改库。

### 设备项目选择确认与断线恢复

Windows x64 客户端在选择目录前展示配对服务端来源和完整请求编号；应与项目页编号一致后再确认。确认后显示 Windows 系统目录选择窗口。任务期限由服务端签发，客户端尝试关闭到期窗口，并在本机登记前再次检查期限；系统桌面无响应时，轮询有界返回且旧窗口未退出前拒绝新的目录选择。服务端与客户端时钟应保持同步，时钟偏差可能导致保守拒绝。结果未知时核对原请求，不自动重复选择。

升级时需停用旧客户端、核对并收敛旧的已领取选择任务，再同时更新 Server、项目页和客户端。新 Server 只向在签名请求正文中声明选择确认能力的客户端派发项目任务；旧客户端仍可完成其升级前已领取任务的受控回报，因此不能把升级本身当作撤销已派发选择的证明。不要通过回退 Server 绕开确认门禁。

短时网络连接中断后客户端保留受管进程并退避领取新任务；已领取任务或回执是否送达不确定时不自动重发。身份或协议被拒绝仍会终止客户端，不能假定所有失败都可自动恢复。服务端重启后，持久化的终态设备回执可补充状态与退出码，已有输出和序号不回退；对终态命令重复停止只发起设备状态查询。

真实运行中重启验证表明，设备命令可继续运行并经原主体查询和停止，但原 Run 的进程内句柄不会自动恢复；停止 Run 会返回 `RUN_CONTROL_UNAVAILABLE`。命令已停止不等于 Run 已收口，不应直接改库或把该 Run 标为成功。设备项目尚无可证明旧实例失效的持久执行归属与跨实例栅栏，完整 Run 恢复仍未交付。
