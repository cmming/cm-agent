# CM Agent

CM Agent 是基于 AgentScope Java 的企业级智能体开源底座。第一阶段完成 Java SDK、Spring Boot Starter、独立服务端、轻量控制台、工具治理、多租户和 RBAC 基线；阶段2完成生产持久化与安全收口；阶段3已接入 AgentScope Java 2.0.2 真实运行时。

真实运行时支持 `react` 与受控 `harness`；属性初始值为 `react`，实际模式以合并配置和数据集模式记录为准，工作树覆盖见[配置快照](docs/configuration.md#当前工作树配置快照)。两种策略使用同一 CM Agent 工具治理、HIGH 审批恢复、显式停止、固定 Skill/沙箱/文件产物和可选只读参考快照；长期记忆及跨实例自动接管不在当前合同内。模块职责、接入方式、当前状态与阶段验收统一见 [Harness 模块说明](docs/harness-module.md)；原阶段文档保留为历史证据，部署切换步骤见 [运维说明](docs/operations.md)。

## 快速开始

### v2 控制台页面

登录、总览、模型配置、Agent、工具、技能（含沙箱端点）、会话、运行与审计统一使用同源的`workbench.css`和SVG导航图标，保留既有接口与v1入口。更新时需完整部署HTML、CSS及SVG静态资源，并刷新已打开页面；跨页导航只替换页面内容，不能仅更新某一页的样式依赖。

2026-10-15 的历史样式验收覆盖当时九个入口及1920×1080、1440×1000、1024×900、390×844浏览器视口；不能据此宣布后续新增的本地项目和本机客户端页也通过该轮验收。1680px起采用宽屏规则；手机端按任务折叠，审计表格保留全部字段并支持局部横向滚动。该记录不等于真实手机、多浏览器或所有角色已完成验收，范围与证据见[v2统一优化账本](docs/superpowers/progress/2026-10-15-v2-console-polish-ledger.md)。

### Agent 模型名称同步

Server 中的 Agent 按模型配置 ID 绑定模型。修改配置中的模型名称后，Agent 列表、详情及后续准备的运行均使用当前配置的名称，已有 Agent 无需重新保存；读取不会改写历史 Agent 记录。模型停用或缺失仍会阻止运行。此规则适用于 Server 管理的 Agent，嵌入式 SDK 仍支持显式指定模型名称。升级服务端后需重启 Server 并刷新页面。

### 控制台技能升级

在 v2 技能页的列表栏展开“导入新技能”可创建技能；升级时先选中已有技能，在详情中展开“上传新版本”，选择 ZIP 并上传为候选版本。包内 `SKILL.md` 的 `name` 必须与原技能一致，ZIP 文件名可以不同。直接导入同名技能会被拒绝，不会覆盖已有技能。

候选上传不改变正式版本。核对内容与依赖，完成真实试运行后再发布；新建 Run 按 Agent 绑定策略解析版本，固定版本绑定不会自动升级。替换候选需重新验证新版本，旧 TEST 不作为新候选发布依据。并发冲突时刷新详情核对后重新上传；网络断开时先刷新确认结果，避免盲目重放。

跨页进入、再次进入和刷新技能页均初始化“技能与发布 / 沙箱端点”两个页签。更新静态资源后，已打开的控制台需刷新一次以加载新版依赖；离开页面会清空尚未提交的沙箱凭据输入。

技能描述支持最多 1024 个 Unicode 字符。JDBC 环境需按发布流程备份并应用 V18 描述字段扩容迁移，避免合法长描述在导入落库阶段失败；包解析成功不等于数据库写入或技能执行已通过。

### 技能脚本沙箱

本地/远程 Docker（SSH、双向 TLS）、租户端点管理、默认选择、凭据加密与 V16 迁移详见
[沙箱端点部署与管理](docs/skill-sandbox-endpoints.md)。配置项、默认值、环境变量和账号密码 YAML 示例见
[技能脚本沙箱与远程 Docker 配置](docs/configuration.md#技能脚本沙箱与远程-docker)。通用扩展使用注册的后端 SPI；当前仅交付 Docker 后端。

远程 SSH 可选私钥或主机账号密码认证，控制台在“沙箱端点 → SSH 认证方式”选择；密码只写、加密保存，
仍须提供可信 known_hosts。部署默认连接可配置 `ssh-auth-type: PASSWORD` 与 Secret 文件 `password-file`。
旧端点默认私钥，数据库升级新增 V17；账号密码不用于 Registry 登录或 Docker HTTP Basic。

技能脚本执行默认关闭。管理员启用 `cm-agent.skills.sandbox.enabled=true` 后，Skill ZIP 白名单自动补入
`.py`；仍须完成候选导入、真实 TEST、发布和 Agent 绑定流程。模型通过 `run_skill_script` 运行当前快照
中的 Python 脚本，并通过 `stdin` 传递输入文本。脚本可按相对路径读取同版本资源，`print` 输出作为脱敏
结果；不接受任意命令、在线安装依赖或宿主路径。当前解释器为 Python 3，其他语言只作为文本资源。

Linux 执行主机需要可用 Docker CLI 与 daemon，提前运行 `docker pull python:3.12-alpine`。
技能沙箱配置已直接整合在 `application.yml` 的 `cm-agent.skills.sandbox` 下，可直接通过外部配置或环境变量（如 `CM_AGENT_SKILL_SANDBOX_ENABLED`）覆盖：

```yaml
cm-agent:
  skills:
    sandbox:
      enabled: true
      image: python:3.12-alpine
      runtime: ""
      timeout: 15s
      max-input-bytes: 32KB
      max-output-bytes: 32KB
      max-concurrent: 2
```

生产 Profile 默认强制关闭脚本沙箱与文件产物，需在外部受控部署配置中显式开启。
可通过 `/api/skills/capabilities` 查询公开策略；接口不返回镜像、runtime、daemon 地址或凭据。

沙箱默认无网络、非 root、只读根文件系统，无宿主挂载，CPU 0.5 核、内存 128 MiB、PID 32；私有
`/workspace` 与 `/tmp` 各限 16 MiB，容器内资源修改随本次执行销毁。累计资源准备受既有 Run 读取预算约束。
执行前后重新校验租户、主体、固定版本、绑定/TEST 授权和撤销状态；准备读取记录表示资源交付沙箱，
准备记录使用 `SANDBOX_PREPARED`，不满足 TEST 的成功读取门禁；仍需由模型实际加载目标技能。
执行结果通过 `SKILL_EXECUTE` 审计与 Run 终态确认。同一调用标识拒绝再次执行；超时、中断或输出超限
会销毁本次容器。清理无法确认时该实例保留占用名额并返回失败，管理员应检查残留的 `cm-agent-skill-*` 容器。

Docker 共享宿主内核。生产执行不可信 Skill 应使用独立执行主机或配置强化 OCI runtime，并用可信镜像
digest 固定内容；配置的 runtime 不可用时直接失败。镜像属于可信部署边界，不应包含应用凭据、宿主挂载声明
或业务数据；Server 不向沙箱注入模型、JWT、数据库凭据，也不自动联网拉取镜像。Server 退出或执行主机
故障后应由部署运维检查孤立容器；当前不提供跨实例自动接管。沙箱超时应小于 AgentScope 工具超时。

最小脚本资源 `scripts/main.py` 可使用 `import sys; print(sys.stdin.read())`；在 `SKILL.md` 中说明
该路径与输入格式即可。技能 TEST 和正式 Run 使用相同沙箱路径，原生宿主代码执行能力始终关闭。

真实容器验证必须在 `ssh rocky` 的 Maven 21 容器中设置 `CM_AGENT_TEST_SANDBOX=true`，执行
`mvn -pl cm-agent-server -am -Dtest=DockerSkillSandboxIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false test`。

JDBC 模式新增 V15，仅更新 `skill_load_records.status` 的中文原生注释，不改变表结构。
写入 `SANDBOX_PREPARED` 后旧服务无法解析该状态；部署实例应使用相同版本，回退前需评估现存运行记录。

### 本地开发

Server 模块支持 Lombok，依赖版本由 Spring Boot BOM 管理，并同时配置了 Lombok 与 Spring Boot 配置元数据注解处理器。Lombok 仅参与编译，不作为运行时依赖；IDE 应重新导入 Maven 项目并启用注解处理，Maven 构建使用项目配置。扩展处理器列表时需保留这两个处理器，否则可能导致 `@Slf4j` 无法生成 `log` 字段或缺少配置元数据。

本地开发调试必须显式选择 `local` profile。该 profile 加载 `application-local.yml`；持久化、运行时、监听地址及可选能力还受公共配置、外部配置和环境变量影响，不能仅凭 profile 名称推断为 memory 或 fake runtime。启动前按[Profile 选择](docs/configuration.md#profile-选择)核对实际配置及功能门禁；开发凭据和 bootstrap admin 不用于生产。提交基线在未指定 profile 时不会加载 `local`，且安全校验会拒绝启动；当前工作树回退值可能不同，详见上述配置说明。

```powershell
mvn -q "-DskipTests" package
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=local"
```

测试启动同样需要显式选择 `test` profile：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=test"
```

## 技术栈与依赖

- 项目要求 Java 21，Spring Boot 3.5.0；真实运行时使用 AgentScope Java 2.0.2。Provider 扩展按模块引入，Server 提供 OpenAI Compatible、DashScope 与可选 Studio 集成。
- Server 的 MCP Streamable HTTP 端点使用 MCP SDK 2.0.0。独立 `dashscope-mcp-agent` 示例使用 AgentScope Core 2.0.2，并将 MCP 客户端构件固定为 0.17.0；MCP 2.0.0 的 `McpSchema.Tool#inputSchema()` 返回类型变化与 AgentScope 客户端引用的方法签名不兼容，混用可能在运行时触发 `NoSuchMethodError`。示例还引入 AgentScope Redis 扩展 2.0.2 演示 AgentState；这不表示 Server 使用 Redis 持久化。
- Skill ZIP 解析使用 `commons-compress` 1.27.1，HTTP 工具参数校验使用 `com.networknt:json-schema-validator` 2.0.0。
- 测试依赖管理需按最终解析树核对：根 POM 声明导入 Testcontainers BOM 2.0.5，但当前有效依赖树解析到 Testcontainers 1.21.0（Spring Boot BOM 的管理值）。修改或升级测试依赖前，先运行 `mvn -pl cm-agent-server -am dependency:tree -Dverbose -Dincludes=org.testcontainers:*` 确认实际版本。

## 导出指定提交文件

需要将某个提交的文件以覆盖方式应用到其他工作区时，可执行：

```powershell
.\scripts\export-commit-files.ps1 -Commit <提交哈希> -OutputDirectory <导出目录>
```

脚本会导出该提交相对首个父提交新增、修改和重命名后的文件，并保留仓库目录结构。导出内容取自该提交版本，可复制到目标工作区覆盖。`exported-files.txt` 会记录已导出的文件；已删除文件不会复制，而会列在 `deleted-files.txt` 中，覆盖前必须人工复核并处理这些删除项。导出目录必须不存在或为空，以避免混入旧的导出结果。

## 服务访问与控制台

本地和测试 profile 的 bootstrap admin 凭据只由代码/CI 注入或使用本地专用占位配置，不能复制到生产。生产和类生产环境必须使用受控外部 YAML 或 secret manager 提供 JWT secret 和 JDBC 凭据。

服务启动后访问：

- 健康检查：`http://localhost:8080/actuator/health`
- 控制台（默认 V3）：`http://localhost:8080/` 或 `http://localhost:8080/console/`，跳转到 `/console/v3/login.html`，登录后默认进入会话聊天
- V2 控制台：`http://localhost:8080/console/v2/`，跳转到 `/console/v2/login.html`
- 旧版控制台（v1）：`http://localhost:8080/console/v1/`
- OpenAPI：`http://localhost:8080/swagger-ui/index.html`

v2 控制台按版本化 URL 拆分为登录、能力总览、Agent 管理、模型配置、工具治理、技能管理、会话聊天、运行记录、审计日志、本地项目和本机客户端十一个独立 HTML 页面。页面之间使用真实链接和独立 URL，并在当前文档内加载目标 HTML，以兼容会隔离跨文档状态的嵌入式浏览器；直接刷新或访问页面时由仅作用于 `/api` 的 `HttpOnly`、`SameSite=Strict` 会话 Cookie 恢复认证。登录响应中的 JWT 只在当前页面内存中短暂使用，不会写入浏览器存储或 URL；退出时会立即清除 Cookie。用户名和密码不会保存。原始单页 `index.html` 继续作为 v1 从 `/console/v1/` 提供，v1 的 JWT 仍只保存在页面内存中，刷新后需要重新登录。

两个版本复用相同的服务端 API、权限、多租户和审计边界。v2 面向平台使用者提供能力总览、Agent 列表/详情/创建/编辑/删除、模型配置列表/详情/创建/编辑/删除、Tool 列表/创建/编辑/删除/授权、技能 ZIP 导入和版本资源预览、Agent 技能绑定、会话聊天、会话式运行调试、运行历史与工具/技能读取详情，以及审计日志游标分页。技能包只接受 `SKILL.md` 与配置开放的文本资源；首次导入形成候选版本，候选不会进入正式 Run。管理员需要完成依赖映射与预检、以真实 Agent 启动 `TEST` Run 并确认目标技能实际读取后，才能显式发布；`TEST` Run 不创建会话或消息，但真实工具仍可能产生外部副作用。新绑定默认跟随当前正式发布版本，也可以固定到曾发布版本；发布或回滚只影响之后的跟随型 Run。依赖映射不会自动授予工具权限，工具仍须经过 Agent 授权、风险审批和审计。运行详情只显示固定版本、路径、状态、字节数、耗时和错误编号，正文仅通过受控读取路径交给模型，不进入读取记录或控制台列表。聊天页按 Agent 切换、新建和继续持久化会话；运行页保留面向调试的运行详情与历史回看。USER/ASSISTANT 消息按会话内序号保存；续聊时服务端注入最近 40 条且最多 60,000 字符的完整消息历史。流式发送接口依次返回 `started`、`message-started`、带 `replyId/blockId` 的 `delta`、`completed` 或带稳定错误码和 `errorId` 的 `error`。连接断开不会取消已经启动的运行，最终结果仍按既有持久化和审计流程收口。原 `/runs` 与 `/runs/stream` 继续作为兼容的单轮 API。Agent 创建和编辑必须从当前租户的已启用模型配置中选择，服务端使用该配置的 ID 与模型名称，不能由浏览器自由填写模型名称。Agent 删除需要 `agent:delete`；已有会话或运行历史时返回 `409 Conflict`，应改为停用 Agent，以保留运行与审计链路。v2 会话聊天支持停止本轮，实际退出前保持发送锁；已输出正文保留，原回答不续跑。权限、单实例限制及副作用边界见[运维说明](docs/operations.md#会话停止本轮)。

模型配置 API 位于 `/api/model-configs`：读取需要 `model:read`，创建和更新需要 `model:write`，删除需要 `model:delete`。所有操作从认证主体取得 tenant，并记录权限拒绝或成功写操作审计；仍被 Agent 引用的配置删除时返回 `409 Conflict`。启动初始化器维护的系统默认配置不可删除，可通过更新接口停用或调整。创建和轮换时 API Key 仅接收后加密保存，任何响应均不回显。v2 页面还可通过受控的服务端发现接口从模型供应商读取名称候选；浏览器不直接访问供应商，未支持目录的网关或发现失败时仍可手工填写模型名称。详见 [配置说明](docs/configuration.md#模型目录发现)。

### 会话聊天页面操作

v2 聊天页支持 Enter 发送、Shift+Enter 换行，中文输入法组合选词期间不会提交。输入区随内容增长，向上阅读会暂停自动跟随，点击“回到最新”恢复。可复制回复正文或单独代码块；正文复制不包含思考、工具参数或审批记录。

“查找已加载会话”只过滤当前 Agent 已加载的标题（最多 50 个），不会搜索全部历史。手机通过“会话与 Agent”展开列表，选中会话后收起。空审批历史只占一行，可展开查看；读取失败会展开具体原因与错误编号。

未确认输入仅在当前页面内存中按 Agent 和会话保留，切换页面、退出或刷新后清空。收到运行已开始、已完成或待审批事件后清空已接受输入。网络断线或 5xx 不能证明发送未发生，页面保留输入并锁定发送；点击“核对状态”查询，确认新增用户消息后再恢复正常操作，不会自动重发。部署静态资源后，已打开控制台需刷新一次加载新版脚本与样式。

### V3 聊天工作区

V3 登录后默认打开「会话聊天」。左栏按参考工作区分为「项目」「普通会话」与「平台管理」。点项目标题旁的加号打开“新建项目”，先选择服务端文件夹，再填写项目名称并确认。展开项目即可查看所属会话，选择「开始普通聊天」可开启独立会话。「搜索会话」打开浮层查找已加载的项目和会话。切换到管理页后，侧栏仍可直接打开会话。项目文件、搜索、引用、重命名和归档可从「平台管理 → 项目管理」使用，聊天里的「查看项目文件」仍可直达对应项目。

聊天中间顶部显示当前项目或独立会话、会话标题和运行状态。用户消息在右，Agent 回答和可展开的执行过程在左。底部输入区集中提供文件资料、下一轮 Agent、核对状态、停止与发送。起步提示可填入输入框，按 Enter 发送，按 Shift+Enter 换行。

聊天右侧「工作台」提供新标签页、入口搜索和常用资源。快捷入口包含资料与权限、文件、变更与审批、运行记录。项目会话可在文件标签直接浏览目录、筛选已列文件或搜索整个项目，选择文件后可逐片查看带行号的脱敏文本。本机项目与配对设备项目分别使用已有只读接口。右上角“项目管理”打开完整管理页，独立会话可从文件标签选择只读参考目录。桌面宽屏默认并排显示，窄屏通过顶部工作台按钮打开抽屉。

在 V3 的「会话聊天」中，可以把服务端文件夹登记为项目，也可以直接创建独立会话。已有或新建会话都能选择下一轮 Agent，会话编号和项目归属保持固定。正在运行或待审批的轮次沿用其原 Agent 和授权。服务端本机项目使用项目目录执行时，可在输入框下方、下一轮 Agent 旁选择项目操作方式。也可以为下一轮单独选择配对设备。已有设备项目仍使用原设备和目录，V2 与旧调用继续使用既有接口。

能力总览、模型配置、Agent、工具、技能、运行、审计、本机客户端与系统配置均位于 `/console/v3/`。其中「系统配置」（`/console/v3/settings.html`）仅在 V3 提供，需独立平台级权限 `settings:read` 才在侧栏显示并允许只读诊断，在线修改白名单热生效项并恢复部署默认值还需 `settings:write`；配置边界与本地联调开关详见[V3 系统配置页与热生效边界](docs/configuration.md#v3-系统配置页与热生效边界)。V3 通过同源 API 使用 Cookie 认证，项目、会话、运行和审批分别核对租户与项目所有者。项目功能需要 JDBC 和对应的来源配置，详见[项目聊天配置](docs/configuration.md#v3-项目聊天配置)。

`/console/v3/` 和固定短路径由服务端转向对应 V3 页面。切换版本会加载对应文档，嵌入式浏览器如果隔离 Cookie，仍可能需要重新登录。升级静态资源后，应刷新已打开页面。V3 的[视觉规范](docs/design/console-v3/DESIGN.md)和[实施账本](docs/superpowers/progress/2026-11-21-console-v3-workspace-ledger.md)分别记录设计约束与实际验证边界。

## 动态 HTTP 工具与 MCP

控制台可创建 `HTTP` 工具：填写 `GET` 或 `POST`、URL 模板、树形参数定义、`secret/...` 请求头引用及超时。页面提交扁平 `parameters`，服务端据此生成输入 JSON Schema；调用方不再提交 Schema 或 JSON Pointer 映射。参数支持嵌套对象和数组，顶层位置包括 PATH、QUERY、HEADER、BODY 和 BODY_ROOT；PATH 占位符须与必填 PATH 参数同名。完整字段约束和示例见[动态 HTTP 工具配置](docs/configuration.md#动态-http-工具)。

工具不会保存或返回请求头密钥。Header 只能配置例如 `secret/integration/service-token` 的引用，运行时由受控 `SecretProvider` 解析。HTTP 执行在提交基线中默认关闭，部署配置可能覆盖；启用前必须配置可访问主机白名单；协议、SSRF、重定向、超时和响应大小均受服务端限制。完整配置和运维边界见[配置说明](docs/configuration.md)与[运维说明](docs/operations.md)。

控制台支持对单个 HTTP 或 LOCAL 工具调试，需要 `tool:debug` 权限；HIGH 风险工具还必须输入与工具名称完全一致的二次确认。调试结果与失败信息只显示受控、脱敏后的摘要。已发布的 HTTP/LOCAL 工具可选择通过 MCP Streamable HTTP 端点提供，提交基线默认关闭该端点，部署配置可覆盖；MCP 调用除 JWT 外还需要 `tool:mcp:invoke`，取消发布、禁用或运行配置漂移会立即使其不可调用。

工具编辑需要 `tool:grant` 权限，编辑时工具类型保持锁定，LOCAL 工具名称也不可修改；HTTP 工具必须提交完整且有效的 HTTP 配置，其他类型不能携带 HTTP 配置。编辑已发布的 LOCAL 工具会保持原 MCP 发布状态，也可在本次编辑中取消发布；未发布的 LOCAL 工具仍须使用独立的 MCP 发布操作。页面只回填 Secret 引用，不展示真实 Secret。

删除需要 `tool:delete` 权限并经过确认。只要工具仍被同租户任一 Agent 引用，删除就会返回明确的 `409 Conflict` 且不产生副作用；需先在 Agent 详情中确认解除关联（需要 `tool:grant`），随后才能删除。工具一旦产生调用历史，也会返回另一条明确的 `409 Conflict`，并保留工具定义、运行历史、调用记录和审计链路；这种冲突不能通过解除 Agent 关联来消除，控制台不会将其误提示为关联冲突。成功删除会立即从管理、授权、调试和 MCP 查询中隐藏工具，但 JDBC 会保留不可见的工具墓碑，确保删除前已经开始、删除后才落库的 ToolCall 仍能通过外键校验并进入运行历史；墓碑不会占用原工具名称。

在非生产环境且启用 `cm-agent.local-examples.enabled=true` 与 `jdbc` 持久化时，工具治理页只会向固定 bootstrap 示例租户 `00000000-0000-0000-0000-000000000001` 中具有 `tool:read` 权限的认证主体展示固定的 `echo`、`add` 内置 LOCAL 示例目录。这是非生产联调的隔离演示边界（与具体数据库方言 MySQL/PostgreSQL 解耦），不是面向所有 tenant 的工具安装能力：其他 tenant 的目录为空，安装请求返回 `404`。该示例租户中具有 `tool:grant` 权限的主体点击“添加示例工具”后，定义才会写入数据库；安装成功后页面会自动填入示例输入，并可由具有 `tool:debug` 权限的主体通过现有调试入口调用。服务启动只注册固定 Java 执行器，不会自动写入数据库。

该入口不支持上传或编写执行代码。正式业务 LOCAL 工具仍需在同一 Server JVM 中实现并注册 `ToolExecutor`；页面中的“运行时已就绪”只表示当前注册快照，实际调用仍会重新执行治理校验。

临时覆盖本地配置时，请使用占位符并确保只在本地调试范围内生效：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--cm-agent.security.jwt-secret=<local-dev-only-jwt-secret> --cm-agent.security.bootstrap-admin-enabled=true --cm-agent.security.bootstrap-admin-password=<local-dev-only-password>"
```

真实 Runtime 支持 AgentScope 2.0.2 的 OpenAI Compatible 与 DashScope Provider。启用时必须同时关闭 fake runtime；模型 API Key 由模型配置管理接口加密写入数据库，运行时按 `tenantId + modelConfigId` 读取：

`cm-agent.agentscope.execution-mode` 的属性初始值为 `react`；部署配置可覆盖。新增的受控 `harness` 策略复用工具治理、固定 Skill 和检查点，框架宿主文件、Shell、后台工具、动态 Skill 等能力关闭；AgentScope 构件保持 2.0.2。JDBC 新增 V21 全数据集模式记录，切换须先排空所有非终态 Run、TEST 和检查点，并停用未实现门禁的旧二进制。T2 交付及后续生产验收边界见[实施账本](docs/superpowers/progress/2026-10-10-harness-t2-ledger.md)，配置与切换流程见[配置说明](docs/configuration.md)和[运维说明](docs/operations.md)。

```yaml
cm-agent:
  fake-runtime-enabled: false
  agentscope:
    enabled: true
    permission-enabled: true
    approval-ttl: 15m
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
```

当 `OPENAI_COMPATIBLE` 的基础地址主机精确为 `opencode.ai` 时，CM Agent 会为每次运行自动附加 OpenCode Go 所需的 `x-opencode-session` 请求头，值为服务端创建的 `runId`。无需在模型配置、浏览器或提示词中填写该 Header；其他兼容网关不会收到它。

`CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY` 是 Base64 编码的 256 位 AES 主密钥，不是模型 API Key，必须由部署环境或密钥管理系统提供。模型 API Key 只以 AES/GCM 密文写入 `model_configs`，创建时必填、更新时可轮换，所有读取接口均不会回显。生产也可以提供自定义 `ModelCredentialProvider` 对接外部密钥管理系统。

`permission-enabled` 的属性初始值为关闭，部署配置可以覆盖；开启后 LOW/MEDIUM 工具继续执行，HIGH 工具在真正进入治理网关前暂停并在聊天页显示逐调用审批卡片。审批人必须是本轮发起人且同时拥有 `agent:run` 和 `agent:approve`；决定绑定当前 `toolCallId`、原工具 `toolId` 与输入哈希，恢复时仍会重新执行 ToolGrant、租户和工具状态校验。检查点使用与模型凭据相同的外部 AES 主密钥进行 AES/GCM 加密，`approval-ttl` 默认 15 分钟、最大 24 小时。会话和独立 TEST 的过期审批由系统主动扫描，原子标记 EXPIRED、将仍等待的 Run 收口为 DENIED 并清除该 Run 检查点；关联 TEST 状态同步为 FAILED。扫描默认开启，每批结束后间隔 30 秒、每批最多 50 项，可通过 `cm-agent.approval-expiry` 配置，见[配置说明](docs/configuration.md)。系统过期不执行模型或工具。进程中断后的已批准运行不自动接管，跨实例执行租约、长期授权和独立审批中心仍未提供，上线前须评估[运维限制](docs/operations.md)。

聊天页的人工确认需要先核对参数、逐项选择，再显式提交。多项的“全部选为允许/拒绝”只改变选择，按钮下方汇总会显示允许与拒绝数量；未选完不能提交。提交后区分“正在提交决定”和“决定已接受”，批准不等于工具执行成功。只读或网络结果不确定时使用“刷新审批状态”重新查询指定请求，不会再次发起决定。当前页面可短暂保留同一审批快照的选择，刷新页面后不保留，也不形成长期授权。

审批完成后，在**会话聊天 → 选择原会话 → 对应消息下方“审批记录”**展开查看；同一次运行多轮确认全部保留，每项决定及脱敏参数可单独展开。页面下方“审批历史”可刷新记录、加载更早审批；对应消息不在当前窗口的记录在该区域展示。默认加载最新 20 条，历史始终只读，刷新或重新进入会话会从服务端恢复。只需 `agent:read` 即可查看有权访问会话的审批历史，无需审批权限。JDBC 模式支持跨服务重启保存，memory 模式仅进程内保存。历史加载失败会显示原因及错误编号，可重试，不会自动重放工具。

完整交互与验证边界见[人工确认 UI 说明](docs/superpowers/implementation/2026-09-03-tool-approval-ui-ux-implementation-design.md)和[审批历史回显说明](docs/superpowers/implementation/2026-09-03-tool-approval-history-implementation-design.md)。

## AgentScope Studio 本地调试

Studio 是 AgentScope 的开发期可视化工具。先按 [Studio 官方说明](https://github.com/agentscope-ai/agentscope-studio) 启动本地服务，再在非生产 profile 显式打开开关：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=local --cm-agent.agentscope.studio.enabled=true"
```

`cm-agent.agentscope.studio.url`、`project` 和 `run-name` 可分别覆盖 Studio 地址、项目与当前服务实例名称。Studio 使用 AgentScope 的进程级全局 Hook：一个服务进程对应一个 Studio Run，多次 CM Agent 运行会汇集在该 Run 中；CM Agent 自身的 Run 查询、租户隔离、审计与持久化语义不变。`production`、`prod`、`supabase` profile 会拒绝此开关，避免将调试消息转发到外部 Studio。

## 当前状态

- 第一阶段：已交付工程骨架、核心领域接口、Starter、控制台、工具治理、多租户/RBAC 基线和 fake runtime。
- 阶段2：已交付 Run、ToolCall、Audit 的 JDBC Repository 与 Flyway V2/V3 查询索引，租户隔离、严格审计、JWT/profile/bootstrap/error/redaction 安全收口，以及运行启动/完成两段事务和 cursor 查询。
- 阶段3：已交付 AgentScope Java 2.0.2 真实运行、OpenAI Compatible/DashScope 模型适配、外部模型凭据、受治理工具调用、HIGH 工具在线逐调用审批、超时中止与结果映射；并交付消息一等公民的持久化会话、会话 SSE、动态 HTTP 工具、控制台调试与可选 MCP 发布。工具每次调用都会重新授权，endpoint 元数据不会被自动执行。
- 阶段3后增量：已接入受控 Harness、显式停止本轮、技能版本/依赖预检/试运行/发布回滚、Python 脚本沙箱与加密文件产物、只读参考工作区和受控导入，以及需按部署条件启用的本机客户端和本地项目实验能力。
- 阶段4：可观测性与运维增强尚未交付。
- 阶段5：交付与稳定性工程尚未交付。

当前会话只持久化脱敏文本、受治理工具摘要和加密的待恢复 AgentState，不提供消息编辑/删除、会话归档、附件、多模态、独立审批中心、自动摘要或写请求幂等重放。会话停止的配置与部署限制见[配置说明](docs/configuration.md#会话停止本轮)。模型与工具调用失败、审计严格失败以及外部副作用的重试/幂等边界见[配置说明](docs/configuration.md)和[运维说明](docs/operations.md)。

完整范围和后续依赖见[中文路线图](docs/roadmap.md)。

## 文档导航

- [文档总入口](docs/README.md)：按使用与生产、架构与开发、产品与设计、工作包与历史分组查找文档。
- [中文路线图](docs/roadmap.md)
- [工具开发指南](docs/tool-development-guide.md)
- [配置说明](docs/configuration.md)
- [部署指南](docs/deployment.md)
- [运维说明](docs/operations.md)
- [发布说明](docs/release-notes.md)

## 文档语言

生产文档默认使用中文。英文文档可以作为翻译补充，但不能替代中文文档。

## 文件产物与工作区

技能沙箱可通过独立 `cm-agent.skills.sandbox.artifacts` 配置收集固定 Python 生成的文件：脚本写入 `CM_AGENT_ARTIFACT_DIR` 指定的 `/workspace/output`，容器退出前传输，服务端持久卷独立 AES/GCM 加密，JDBC V19 保存归属与配额。Run 成功持久化且严格审计成功后，创建者可在 v2 技能 TEST、运行详情和聊天回复下载；等待审批、失败与跨主体不交付。默认关闭，生产必须显式提供私有持久卷、独立密钥和 JDBC；详见[文件配置](docs/configuration.md#技能沙箱文件产物)与[运维说明](docs/operations.md#文件产物持久卷与补偿)。固定 Python 验收技能位于 `cm-agent-server/src/test/resources/skill-artifacts`；原 Anthropic docx.zip 的 Node.js 动态脚本仍不受支持。
控制台会在选择技能时恢复本人当前版本最近的 TEST 结果；刷新或跨页返回后重新选择技能即可继续查看/下载，不自动重放执行。仅有读取权限的用户也可读取本人结果，试运行和发布仍需原写权限。产物组件最多并行下载两个文件，额外点击会提示等待。

### 会话工作区参考目录

控制台 v2 支持在首条消息前选择管理员登记的只读参考目录。目录绑定会话、正文按 Run 加密冻结；审批恢复继续使用原正文，换目录请新建会话。属性初始值为关闭，部署配置可以覆盖；旧无请求体创建及 input-only 运行调用保持兼容。配置和 API 示例见 [配置说明](docs/configuration.md#工作区目录选择)，部署、撤销与排空回退见 [运维说明](docs/operations.md#工作区目录选择运维)。这项能力不提供用户电脑目录选择、任意宿主路径、写文件或 Shell。

Windows服务器登记资料现在允许可信所有者、`SYSTEM`和本机内置`Administrators`的显式/继承权限，按固定SID识别，不必为了通过检查删除正常系统管理权限。其他主体的允许项仍拒绝，检查覆盖根及实际选中的目录/文件；不自动修改ACL，也不放宽本机上传密文、Skill产物或Harness临时目录。升级后需带上Server新增的JNA5.17.0依赖并重启服务，配置键不变。详见[Windows登记资料权限](docs/configuration.md#windows登记参考资料权限)及[部署与回退](docs/operations.md#windows登记资料acl部署与回退)。这项兼容不代表R1原生窗口、Provider和全部发布门禁已完成。

### 本机文件夹导入的分阶段边界

R1 已完成 T9 存储基线及 T10 受控导入 API：支持能力查询、明确确认后的 manifest/逐文件上传、READY 完成、结果核对和撤销；上传开关的属性初始值为关闭，部署配置可以覆盖。创建响应丢失可按同一次确认的 `requestId` 查询，不盲目重复创建。IMPORTED 派生会话/Run 的读取按原主体隔离，列表在游标分页前过滤；原三态保持原权限。

T10 验收时尚未接入 IMPORTED 运行绑定，`bindable` 和 `runtimeAvailable` 当时为 `false`。后续代码已提供受开关、存储和仓储能力约束的绑定与运行接线，以及浏览器目录选择入口；READY 不保证最终绑定或运行成功。T11–T14 的整体验收仍未完成，不能把代码接线或 API 验收当作真实窗口、模型与发布验收。部署和协议见 [导入存储配置](docs/configuration.md#本机只读导入存储基线t9)、[导入 API](docs/configuration.md#本机只读导入apit10) 及 [导入维护](docs/operations.md#本机只读导入存储维护t9)。

### 本地项目开发工作区（未发布）

控制台 v2 的“本地项目”支持通过 Windows 原生窗口选择本机文件夹，将原目录登记为私有项目，并在项目内创建绑定固定 Agent 的会话。项目页提供目录树、文本预览、搜索和带版本的文件引用；Agent 通过专用治理工具提出文件修改、条件撤销、命令和构建计划，实际文件写入或程序启动须逐调用 HIGH 审批。项目归档保留目录和历史，结果未知的操作不会自动重放。原只读参考资料及上传快照入口保留各自语义。

`cm-agent.local-projects.enabled` 的属性初始值为 `false`，部署配置可以覆盖。首期仅支持 Server 与文件夹同机的 Windows x64 `local`/`test` 部署，要求 JDBC、关闭转发头与 Studio、固定节点和私有状态目录，以及真实 ReAct 或受控 Harness 审批运行时。默认要求回环监听和回环来源；显式允许非回环访问前须核对[配置与安全条件](docs/configuration.md#本地项目开发工作区)。JDBC 新增 V26 五张项目表；四个 `project:*` 权限由部署者显式赋给主体。首次准备固定项目工具目录需要 `project:manage` 和 `tool:grant`。项目工具由原目录权限和该轮授权限定。V3 按轮选择 Agent 的入口同时支持该 Agent 已获授权的业务工具与技能；配对设备轮次只开放其选定设备的本机工具。旧项目入口沿用原工具范围。

命令在原项目目录执行，继承服务运行账号的操作系统权限，可能访问目录外资源和网络；Job 负责本次进程树的生命周期，不提供操作系统级沙箱。工具链须由部署者显式配置；空配置不会显示命令或构建可用。启用方式、预算、恢复及归档说明见[本地项目配置](docs/configuration.md#本地项目开发工作区)和[本地项目运维](docs/operations.md#本地项目开发工作区运维)。当前授权、页面、真实 Provider 与浏览器读取证据及剩余门禁见[项目页账本](docs/superpowers/progress/2026-11-03-projects-page-ledger.md)。
