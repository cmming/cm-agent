# CM Agent

CM Agent 是基于 [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) 2.0.2 的企业级智能体开源底座，提供零框架依赖的领域核心（Java SDK/Core）、Spring Boot Starter、独立受治理服务端、多版本 Web 控制台及 Windows 离线单机桌面壳。

与简单的模型代理不同，CM Agent 在大模型运行时外侧建立了稳定的**多租户隔离、RBAC 权限边界、受治理工具与 MCP 发布、HIGH 风险人工逐调用审批、Skill 版本与 Python 沙箱隔离、JDBC 持久化与严格安全审计**体系。

> 快速跳转：[快速开始](#快速开始) · [服务访问与控制台](#服务访问与控制台) · [核心能力与治理边界](#核心能力与治理边界) · [系统架构与模块说明](#系统架构与模块说明) · [技术栈与开发约定](#技术栈与开发约定) · [交付状态与边界](#交付状态与边界) · [文档导航与协议](#文档导航与协议)

---

## 核心特性

- **企业级治理底座**：服务端基于 Bearer JWT / `HttpOnly` 会话 Cookie 解析可信 `PrincipalRef`，全程按租户过滤读写与授权；管理写操作与运行生命周期受严格安全审计约束，模型 API Key 与外部凭据以 AES-256-GCM 密文落库且永不回显。
- **双策略真实运行时**：支持 AgentScope Java 2.0.2 的 `react` 与受控 `harness` 全数据集模式，适配 OpenAI Compatible 与 DashScope Provider；支持持久化会话、SSE 流式输出、显式停止本轮及高风险工具逐调用人工审批恢复。
- **工具与 MCP 治理**：支持服务端注册的 `LOCAL` 工具与控制台可视化配置的动态 `HTTP` 工具（树形参数自动生成 JSON Schema、`secret/...` 凭据引用、SSRF 与白名单防护），并可按需经无状态 MCP Streamable HTTP 端点对外发布。
- **Skill 生命周期与沙箱**：支持 Skill ZIP 候选上传、资源白名单校验、依赖预检、真实 `TEST` Run 验证与显式发布/回滚；可选启用受控 Docker Python 3 脚本沙箱（支持本地及远程 SSH / 双向 TLS Docker 端点）与独立加密文件产物下载。
- **工作区与多端形态**：默认提供面向聊天与治理一体化的 V3 控制台（含白名单热生效系统配置页），支持只读参考目录、本机资料受控导入，以及按部署条件启用的服务端本地项目、配对设备客户端与 Windows 离线单机桌面版（Electron + 内嵌 PostgreSQL 16）。

---

## 快速开始

### 前置条件

- **JDK 21** 与 **Maven 3.9+**（项目未提供 Maven Wrapper，构建前可用 `java -version` 与 `mvn -v` 核对 Maven 运行在 JDK 21）。
- **Docker**（可选）：本地拉起 MySQL 8.4 / PostgreSQL 16 / Redis，或启用技能 Python 沙箱时需要。
- **Node.js**（可选）：仅在运行 `cm-agent-console` 前端单测或构建 `cm-agent-desktop` Electron 桌面壳时需要。

### 方式一：本地开发启动（`local` / `test` Profile）

服务端内置环境已收敛为 `local`、`test` 与 `production`（通过 `spring.profiles.group` 兼容别名 `prod`、`supabase`），详见 [Profile 选择](docs/configuration.md#profile-选择)。

- `local` Profile 会自动加载仓库根目录可选的 `.env`（OS 环境变量与外部配置优先级更高），默认使用 JDBC 模式、真实 AgentScope 运行时（`harness`）与工具审批，监听 `127.0.0.1:8080`。切换 MySQL 或 PostgreSQL 仅需调整 `.env` 中的 `CM_AGENT_JDBC_*`，无需切换独立数据库 Profile。
- `test` Profile 默认使用 `memory` 持久化与 `fake-runtime`，适合无需数据库的快速冒烟验证。

1. **（使用 JDBC 时）启动本地数据库并准备 `.env`：**

```powershell
# 按需启动 PostgreSQL 16 或 MySQL 8.4（如需 Redis AgentState 示例再加 redis）
docker compose up -d postgres
```

在仓库根目录 `.env` 或环境变量中提供本地开发专用凭据（使用高熵占位值，**切勿提交到 Git，亦不得用于生产**）：`CM_AGENT_JWT_SECRET`（至少 32 字节）、`CM_AGENT_BOOTSTRAP_ADMIN_PASSWORD`、`CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY`（Base64 编码的 32 字节 AES-256 密钥）以及 `CM_AGENT_JDBC_URL` / `CM_AGENT_JDBC_USERNAME` / `CM_AGENT_JDBC_PASSWORD`。

2. **编译并启动服务端：**

```powershell
# 快速打包
mvn -q "-DskipTests" package

# 使用 local profile 启动（推荐显式指定）
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=local"
```

如需免数据库快速体验，可显式使用 `test` Profile（通过命令行占位参数注入测试凭据）：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=test --cm-agent.security.jwt-secret=<local-dev-only-jwt-secret-32bytes> --cm-agent.security.bootstrap-admin-password=<local-dev-only-password>"
```

> 本机同时管理 8080 服务端与本机客户端时，可使用 [manage-local-runtime.ps1](scripts/manage-local-runtime.ps1)（`status` / `start` / `stop` / `restart`），用法见 [本机运行管理脚本](docs/operations.md#本机运行管理脚本)。

### 方式二：Windows 离线单机桌面版（Electron + 内嵌 PostgreSQL 16）

除标准 Web 服务端部署外，仓库还提供面向 Windows x64 的独立窗口桌面壳（`cm-agent-desktop`，基于 Electron 35 + Java 21 + 内嵌 PostgreSQL 16）：

- **开箱免配数据库**：首次启动自动初始化内嵌 PostgreSQL 16 并执行全部 Flyway 迁移，使用加密安全随机数生成数据库密码、JWT 密钥、AES 主密钥与初始管理员密码并存入当前用户的 Windows 凭据管理器（不落明文）。
- **优雅启停与免密入口**：独立窗口直接进入 V3 控制台，支持中文菜单、系统托盘与单实例激活；关闭时自动优雅停止 Spring 与内嵌数据库。另保留兼容既有外部 JDBC 环境的试装模式。
- 完整构建打包命令（`scripts/package-windows-desktop.ps1` / `scripts/package-windows-pilot.ps1`）与错误码排查见 [Windows x64 桌面版与试装](docs/operations.md#windows-x64-桌面版与试装)。

### 首次使用推荐路径

1. 登录控制台并进入 **模型配置**，创建并启用当前租户可用的模型配置（API Key 加密落库，支持受控目录发现或手工填写模型名称）。
2. 进入 **Agent 管理**，创建 Agent 并绑定已启用的模型配置。
3. 按需在 **工具治理** 与 **技能管理** 中配置、调试、发布并向 Agent 授权工具或技能。
4. 进入 **会话聊天** 发起真实对话，并在 **运行记录** 与 **审计日志** 中核验工具调用、审批历史与操作追溯。

---

## 服务访问与控制台

服务启动后默认监听 `http://localhost:8080`，主要访问入口如下：

| 入口 | 地址 | 说明 |
| --- | --- | --- |
| 默认控制台（V3） | `http://localhost:8080/` 或 `/console/` | 302 跳转至 `/console/v3/login.html`，登录后默认进入会话聊天工作区 |
| V2 控制台 | `http://localhost:8080/console/v2/` | 跳转至 `/console/v2/login.html`，保留含独立项目页在内的 11 个页面 |
| 旧版控制台（V1） | `http://localhost:8080/console/v1/` | 保留原始单页兼容入口（JWT 仅存内存，刷新需重新登录） |
| 健康检查 | `http://localhost:8080/actuator/health` | Actuator 最小只读运维端点（仅暴露 `health,info`） |
| OpenAPI 文档 | `http://localhost:8080/swagger-ui/index.html` | 仅限非生产环境开发调试；生产 Profile 强制关闭公开访问 |

> **安全边界**：本地与测试环境的 Bootstrap 管理员凭据绝不可用于生产；生产与类生产环境（`prod`、`production`、`supabase`）必须关闭 Bootstrap 登录与公开 API 文档，通过受控外部 YAML、环境变量或密钥管理系统注入 JWT Secret、AES 主密钥与 JDBC 凭据，并由外部身份系统签发 Bearer JWT。

### V3 聊天工作区（默认入口）

V3 控制台以**会话聊天**为核心入口，提供固定短路径映射（`/console/v3/{login|overview|agents|model-configs|tools|skills|local-client|chat|runs|audit|settings}`）：

- **三栏协作布局**：左栏按「项目」「普通会话」「平台管理」组织导航，支持搜索浮层、项目菜单管理与多来源项目登记；中间承载流式对话、可展开执行过程、逐调用人工审批、按轮切换 Agent、项目操作授权与一键开启本机项目工具能力；右侧「工作台」提供文件与资料双槽位预览、项目正文搜索、项目文件 `@path` 引用、变更与审批及运行记录。
- **项目管理能力归位**：原独立页面 `/console/v3/projects(.html)` 已下线（保留严格校验 UUID 的 302 兼容跳转至 `/console/v3/chat.html`），原有能力已归位至侧栏项目菜单、聊天右侧工作台、双栏排障「运行记录」页与「工具治理」页。
- **参考资料与直选导入**：普通会话与项目会话均可在工作台只读浏览参考资料；支持单/多文件直选导入以及项目会话未附加资料时的首次中途补绑。
- **系统配置页（V3 专属）**：`/console/v3/settings.html` 提供白名单热生效配置管理与基础设施脱敏诊断。访问需独立平台级权限 `settings:read`，在线修改并恢复默认值需 `settings:write` 且强制记录严格审计；密钥、密码、数据库连接与 `execution-mode` 等安全红线项严禁在线修改。本地联调开关与生效优先级见 [V3 系统配置页与热生效边界](docs/configuration.md#v3-系统配置页与热生效边界)。

### V2 / V1 兼容与认证机制

- V3、V2 与 V1 复用相同的服务端 API、RBAC 权限、多租户隔离与严格审计边界。V2 保留独立的 `projects.html`（共 11 个独立静态 HTML 页面）；V1 保留原始单页。
- V2/V3 登录后使用仅作用于 `/api` 的 `HttpOnly`、`SameSite=Strict` 会话 Cookie 维持刷新认证，JWT 不写入浏览器存储或 URL，退出立即清除 Cookie。部署或升级静态资源后，已打开页面需刷新一次以加载新版脚本与样式。
- V3 视觉约束见 [V3 视觉规范](docs/design/console-v3/DESIGN.md)；V2 历史样式验收范围见 [v2 统一优化账本](docs/superpowers/progress/2026-10-15-v2-console-polish-ledger.md)。

---

## 核心能力与治理边界

> 下述能力中，标注为**默认关闭**或**未公开发布**的功能需结合目标环境的合并配置与部署门禁核对，详见 [配置说明](docs/configuration.md) 与 [运维说明](docs/operations.md)。

### 1. 真实运行时、会话与人工审批

- **双策略运行时**：基于 AgentScope Java 2.0.2 提供 `react`（属性初始值）与受控 `harness` 两种全数据集执行策略。受控 `harness` 复用 CM Agent 工具治理、固定 Skill、审批检查点与加密产物，显式关闭框架原生宿主文件、Shell、后台工具、动态 Skill 与长期记忆入口。JDBC 模式通过 Flyway V21 `runtime_execution_modes` 行锁串行化模式切换，切换前必须排空所有非终态 Run、TEST 与检查点。详见 [Harness 模块说明](docs/harness-module.md) 与 [部署切换步骤](docs/operations.md#react-与受控-harness-的部署切换)。
- **模型配置与动态同步**：支持 OpenAI Compatible 与 DashScope Provider（基础地址主机精确为 `opencode.ai` 时自动注入 `x-opencode-session` 请求头）。Server 中的 Agent 按模型配置 ID 绑定模型，修改模型配置名称后列表、详情与后续运行自动生效，不改写历史记录；API Key 须由外部提供的 256 位 AES 主密钥（`CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY`）加密写入 `model_configs`。模型目录受控发现见 [模型目录发现](docs/configuration.md#模型目录发现)。
- **持久化会话与显式停止**：持久化 USER/ASSISTANT 脱敏文本与受治理工具摘要，续聊注入最近 40 条且最多 60,000 字符的完整历史；流式 SSE 依次推送 `started`、`message-started`、`delta`、`completed` 或带稳定错误码与 `errorId` 的 `error`。支持聊天页显式停止本轮，保留已输出正文但不自动回滚外部工具副作用，详见 [会话停止本轮](docs/operations.md#会话停止本轮)。
- **HIGH 工具逐调用审批与历史**：开启 `cm-agent.agentscope.permission-enabled=true` 后，HIGH 风险工具在进入治理网关前暂停并保存 AES/GCM 加密检查点（`approval-ttl` 默认 15 分钟、最大 24 小时）。仅原运行发起人且同时拥有 `agent:run` 和 `agent:approve` 可逐项提交决定，恢复时重新校验授权与工具状态。系统默认每 30 秒主动扫描并收口过期审批（`cm-agent.approval-expiry`，每批最多 50 项）；拥有 `agent:read` 即可只读回看会话审批历史。

```yaml
cm-agent:
  fake-runtime-enabled: false
  agentscope:
    enabled: true
    execution-mode: react       # 可选 react | harness（切换前须停机排空）
    permission-enabled: true
    approval-ttl: 15m
  model-credentials:
    encryption-key: ${CM_AGENT_MODEL_CREDENTIAL_ENCRYPTION_KEY}
```

### 2. 动态 HTTP 工具、LOCAL 工具与 MCP 发布

- **动态 HTTP 工具（默认关闭出站执行）**：支持 `GET`/`POST`、URL 模板、树形扁平参数（自动生成 JSON Schema，支持 `PATH`/`QUERY`/`HEADER`/`BODY`/`BODY_ROOT`）、超时与 `secret/...` 请求头引用（运行时由 `SecretProvider` 解析，不保存或回显真实密钥）。启用前必须配置 `allowed-hosts` 精确主机白名单，服务端内置协议、SSRF、同源重定向与响应大小上限防护。详见 [动态 HTTP 工具配置](docs/configuration.md#动态-http-工具)。
- **工具治理生命周期**：支持工具创建、编辑（`tool:grant`，锁定工具类型与 LOCAL 名称）、调试（`tool:debug`，HIGH 工具须二次输入名称确认）与删除（`tool:delete`）。被 Agent 引用或已有调用历史的工具删除时返回明确的 `409 Conflict` 保护历史与审计链路；成功删除后在 JDBC 中保留不可见墓碑以避免在途 ToolCall 外键失败且不占用原名称。
- **MCP Streamable HTTP 发布（默认关闭）**：已启用的 HTTP/LOCAL 工具可显式发布到无状态 MCP 端点（默认 `/mcp`，需配置 `allowed-origins` 与 `allowed-hosts`）。调用方除有效 JWT 外还需 `tool:mcp:invoke` 权限；取消发布、停用或配置漂移立即生效。
- **LOCAL 工具与内置示例边界**：正式业务 LOCAL 工具必须在同一 Server JVM 中实现并注册 `ToolExecutor`，页面不支持上传或编写代码。非生产 JDBC 环境开启 `cm-agent.local-examples.enabled=true` 时，仅向固定 bootstrap 示例租户 `00000000-0000-0000-0000-000000000001` 展示内置 `echo`/`add` 示例目录（与 MySQL/PostgreSQL 方言解耦），非通用工具市场。开发指南见 [工具开发指南](docs/tool-development-guide.md)。

### 3. 技能治理、Python 脚本沙箱与加密产物

- **受治理发布流（`cm-agent.skills.enabled` 默认关闭）**：仅接受包含 `SKILL.md` 及扩展名白名单内文本资源的 ZIP 包（描述支持最长 1024 个 Unicode 字符）。上传新技能或升级版本先形成**候选版本**，不影响正式运行；须完成依赖映射预检与真实 Agent `TEST` Run 读取验证后才可显式发布。Agent 绑定支持跟随当前正式版或固定历史版本，且绑定绝不自动授予工具权限。
- **Python 3 脚本沙箱（默认关闭，生产强制默认关闭）**：启用 `cm-agent.skills.sandbox.enabled=true` 后自动将 `.py` 纳入资源白名单，模型经 `run_skill_script` 向 `stdin` 传参执行脚本。容器默认无网络、非 root、只读根文件系统、无宿主挂载，限制 0.5 核 CPU / 128 MiB 内存 / 32 PID 与私有 `/workspace`、`/tmp`（各 16 MiB），超时或异常立即销毁容器；不自动拉取镜像，需提前在执行主机执行 `docker pull python:3.12-alpine`。支持本地与远程 Docker（SSH 私钥/密码认证 + 可信 `known_hosts`，或双向 TLS）及租户端点管理，详见 [沙箱端点部署与管理](docs/skill-sandbox-endpoints.md) 与 [技能脚本沙箱配置](docs/configuration.md#技能脚本沙箱与远程-docker)。
- **加密文件产物（默认关闭，生产强制默认关闭）**：启用 `cm-agent.skills.sandbox.artifacts` 后，可收集脚本输出到 `CM_AGENT_ARTIFACT_DIR`（`/workspace/output`）的白名单文件，经独立私有持久卷与独立 AES-256 密钥加密保存；仅在 Run 成功落库且严格审计成功后向创建者开放下载。详见 [技能沙箱文件产物](docs/configuration.md#技能沙箱文件产物) 与 [持久卷与补偿运维](docs/operations.md#文件产物持久卷与补偿)。

```yaml
cm-agent:
  skills:
    enabled: true
    sandbox:
      enabled: true             # 需预拉取镜像，生产请使用 digest 与独立主机/强化 runtime
      image: python:3.12-alpine
      runtime: ""               # 可选 runsc / kata 等强化 OCI runtime
      timeout: 15s              # 须小于 cm-agent.agentscope.tool-timeout
      max-input-bytes: 32KB
      max-output-bytes: 32KB
      max-concurrent: 2
```

### 4. 工作区上下文、本地项目与本机客户端

| 能力 | 属性默认状态 | 适用环境与前置要求 | 执行与安全边界 | 专项文档 |
| --- | --- | --- | --- | --- |
| **只读参考目录** | 默认关闭 | 部署者预登记宿主机私有目录（Windows 按原生 SID 兼容所有者、`SYSTEM` 与 `Administrators` ACL） | 会话绑定、按 Run 加密冻结正文，按模型窗口收紧字节预算；无写文件与 Shell | [工作区目录选择](docs/configuration.md#工作区目录选择) · [运维](docs/operations.md#工作区目录选择运维) |
| **本机资料受控导入** | 默认关闭（整体验收未完成） | 依赖只读工作区开关、独立私有导入卷与独立 AES 密钥 | 显式确认后上传加密落盘、按原主体隔离并定期清理；READY 不代表全部发布门禁（T11–T14）已验收 | [导入存储](docs/configuration.md#本机只读导入存储基线t9) · [导入 API](docs/configuration.md#本机只读导入apit10) |
| **服务端本地项目工作区** | 默认关闭（**未公开发布**） | 仅限 Windows x64 `local`/`test`、JDBC、关闭转发头与 Studio、开启真实审批运行时、独立私有状态目录与 `project:*` 权限 | 原生选目录登记私有项目，文件变更与受控命令工具链须经审批；**命令继承服务运行账号 OS 权限，非 OS 级沙箱** | [本地项目配置](docs/configuration.md#本地项目开发工作区) · [本地项目运维](docs/operations.md#本地项目开发工作区运维) |
| **本机客户端与配对设备项目** | 默认关闭（按条件启用） | 需启用 `local-client`（设备项目另需 `client-projects` + JDBC + 审批运行时），客户端经签名配对包接入 | 在选定配对设备以客户端用户身份受治理执行文件/命令任务；远端部署须显式固定 `audience` 且非回环强制 HTTPS | [本机客户端开关](docs/configuration.md#本机客户端功能开关) · [设备项目纵切](docs/operations.md#已配对设备项目文件变更与命令纵切) |

---

## 系统架构与模块说明

核心依赖方向严格保持由外向内：`server → starter / persistence / console / agentscope-adapter → core → api`。领域层 `cm-agent-core` 零框架依赖，确保升级 Spring Boot 或 AgentScope 时领域契约保持稳定。

| 模块 / 目录 | 职责说明 |
| --- | --- |
| `cm-agent-api` | 跨模块共享的基础 API 契约（`PrincipalRef`、`TenantContext`、分页、错误码） |
| `cm-agent-core` | 不可变领域 `record`、运行时/仓储/审计 SPI、RBAC 与工具授权策略（零 Spring/JDBC/AgentScope 依赖），见 [Core 说明](cm-agent-core/README.md) |
| `cm-agent-persistence` | PostgreSQL 16 / MySQL 8.4 的 `Jdbc*Repository`、Flyway 公共与双库方言迁移（V1–V37，含 8 个公共脚本与各 29 个方言脚本）与数据库集成测试 |
| `cm-agent-spring-boot-starter` | Spring Boot 自动配置、`cm-agent.*` 属性绑定、默认内存实现与 Fake Runtime |
| `cm-agent-agentscope-adapter` | AgentScope Java 2.0.2（ReAct / 受控 Harness）适配层与受治理工具桥接（AgentScope 依赖为 `optional`），见 [Adapter 说明](cm-agent-agentscope-adapter/README.md) |
| `cm-agent-server` | 独立 Spring Boot 服务端：REST/SSE API、安全认证、运行编排、审批引擎、Skill 沙箱、MCP 端点、V3 系统配置与离线桌面启动桥 |
| `cm-agent-console` | V3 / V2 / V1 轻量 Web 控制台静态资源与前端单元测试 |
| `cm-agent-local-client` | 可独立分发的本机客户端（设备签名配对、挑战认证与受治理设备任务执行） |
| `cm-agent-desktop` | Windows 离线单机桌面应用外壳（Electron 35 + Java 21 + 内嵌 PostgreSQL 16） |
| `cm-agent-examples` | 接入示例工程：`starter-local-tool`（嵌入式本地工具）、`http-tool-client`（动态 HTTP 工具）、`dashscope-mcp-agent`（AgentScope 经 MCP 调用工具与 Redis/文件状态示例） |

---

## 技术栈与开发约定

### 核心技术栈与版本注意事项

- **基础平台**：Java 21（`maven.compiler.release=21`）、Spring Boot 3.5.0、Spring Security、Spring JDBC + Flyway（PostgreSQL 16 / Supabase PostgreSQL / MySQL 8.4）、JJWT 0.13.0、springdoc OpenAPI 2.8.9。
- **AgentScope 与 MCP 版本隔离**：真实运行时与 Studio 扩展统一使用 AgentScope Java 2.0.2；Server MCP Streamable HTTP 端点使用 MCP SDK `2.0.0`。`cm-agent-examples/dashscope-mcp-agent` 将 MCP 客户端固定为 `0.17.0`——因为 MCP 2.0.0 的 `McpSchema.Tool#inputSchema()` 返回类型变化与 AgentScope 客户端引用不兼容，混用可能在运行时触发 `NoSuchMethodError`。该示例引入 `agentscope-extensions-redis` 2.0.2 仅用于演示 AgentState，不代表 Server 使用 Redis 持久化。
- **关键功能依赖**：Skill ZIP 解析使用 `commons-compress` 1.27.1；HTTP 参数 Schema 校验使用 `com.networknt:json-schema-validator` 2.0.0；Windows 原生 ACL 校验使用 JNA 5.17.0；SSH 密码内存通道使用 JSch 2.28.7；配置大小项统一支持 Spring Boot `DataSize` 单位（如 `32KB`、`4MB`）并兼容纯字节数。
- **Testcontainers 解析版本核对**：根 POM 导入 Testcontainers BOM `2.0.5`，但当前有效依赖树由 Spring Boot BOM 解析为 `1.21.0`。修改测试依赖前请执行：
  `mvn -pl cm-agent-server -am dependency:tree -Dverbose -Dincludes=org.testcontainers:*`
- **Server 注解处理器（Lombok）**：`cm-agent-server` 同时配置了 `lombok`（`provided` 范围）与 `spring-boot-configuration-processor`。IDE 需重新导入 Maven 并启用注解处理；扩展处理器列表时必须保留两者，避免 `@Slf4j` 或 Spring 配置元数据缺失。

### 常用构建、验证与工具脚本

```powershell
# 全量测试（不依赖 Docker 的单元测试与 MockMvc）
mvn -q test

# 按模块执行快速测试
mvn -pl cm-agent-core -am test
mvn -pl cm-agent-server -am test

# 控制台前端单元测试（需 Node.js）
node --test cm-agent-console/src/test/js/*.test.cjs
```

- **容器与数据库集成验证**：涉及 Docker、Testcontainers、JDBC Repository、Flyway 迁移或真实 Python 容器沙箱集成测试，须按 [部署指南 · Rocky VM 容器验证](docs/deployment.md#rocky-vm-容器验证) 在 Rocky Linux 虚拟机中使用 `maven:3.9.9-eclipse-temurin-21` 容器执行（例如真实沙箱测试需设置 `CM_AGENT_TEST_SANDBOX=true` 后运行 `DockerSkillSandboxIntegrationTest`）。
- **导出指定提交文件**：需要将某个提交的新增/修改/重命名文件按目录结构导出以覆盖应用到其他工作区时，可执行（导出目录须为空或不存在；删除项记录于 `deleted-files.txt`，覆盖前须人工复核）：

```powershell
.\scripts\export-commit-files.ps1 -Commit <提交哈希> -OutputDirectory <导出目录>
```

### AgentScope Studio 本地调试

Studio 是 AgentScope 的开发期可视化工具。先按 [Studio 官方说明](https://github.com/agentscope-ai/agentscope-studio) 启动本地服务，再在非生产 Profile 显式开启开关：

```powershell
mvn -pl cm-agent-server -am spring-boot:run "-Dspring-boot.run.arguments=--spring.profiles.active=local --cm-agent.agentscope.studio.enabled=true"
```

可通过 `cm-agent.agentscope.studio.url`、`project` 与 `run-name` 分别覆盖目标地址、项目名与服务实例名。Studio 使用进程级全局 Hook：单个 Server 进程对应一个 Studio Run，多次 CM Agent 运行会汇集其中，不影响 CM Agent 自身的租户隔离、审计与持久化语义。`production`、`prod`、`supabase` Profile 及启用本地项目工作区时强制禁止此开关。

---

## 交付状态与边界

| 阶段 | 状态 | 主要范围 |
| --- | --- | --- |
| 阶段 1：基线骨架 | 已交付 | 领域核心、Starter、控制台、工具治理、多租户/RBAC 基线与 Fake Runtime |
| 阶段 2：生产持久化与安全收口 | 已交付 | PostgreSQL/MySQL JDBC Repository、Flyway 迁移、严格审计、JWT/Profile/脱敏安全边界与游标分页 |
| 阶段 3：真实运行时与治理闭环 | 已交付 | AgentScope 2.0.2（OpenAI Compatible / DashScope）、AES 模型凭据、HIGH 工具逐调用审批、持久化会话 SSE、动态 HTTP 工具与 MCP 发布 |
| 阶段 3 后增量 | 已交付 / 按门禁启用 | 受控 Harness、显式停止本轮、Skill 版本与 Python 沙箱/加密产物、只读工作区、V3 聊天工作区与系统配置页、Windows 离线桌面版，以及需按部署门禁启用的导入、本地项目与本机客户端能力 |
| 阶段 4：可观测性与运维增强 | 尚未交付 | 完整指标监控、分布式追踪与运维增强能力 |
| 阶段 5：交付与稳定性工程 | 尚未交付 | 正式交付流水线、稳定性演练与规模化治理能力 |

**当前合同明确不包含**：消息编辑或删除、会话归档、多模态或通用附件、长期记忆与自动摘要、写请求幂等自动重放、独立审批中心、进程中断后的跨实例自动接管，以及外部工具副作用自动回滚。完整规划见 [中文路线图](docs/roadmap.md)。

---

## 文档导航与协议

仓库采用 MkDocs Material 提供在线文档站点配置（[mkdocs.yml](mkdocs.yml)），文档职责分工与事实核验规则见 [文档总入口](docs/README.md#当前事实来源矩阵) 与 [文档治理 ADR](docs/adr/0001-documentation-governance.md)。

- **使用与生产**：[配置说明](docs/configuration.md) · [全量自定义配置参考](docs/application-custom-reference.yml) · [部署指南](docs/deployment.md) · [运维说明](docs/operations.md) · [技能沙箱端点](docs/skill-sandbox-endpoints.md) · [工具开发指南](docs/tool-development-guide.md) · [发布说明](docs/release-notes.md)
- **架构与开发**：[技术路线与实现逻辑](docs/technical-architecture.md) · [Harness 模块说明](docs/harness-module.md) · [Core 模块说明](cm-agent-core/README.md) · [AgentScope Adapter 说明](cm-agent-agentscope-adapter/README.md) · [协作与工程规则](AGENTS.md)
- **产品与设计**：[产品上下文](PRODUCT.md) · [设计系统](DESIGN.md) · [V3 视觉规范](docs/design/console-v3/DESIGN.md) · [术语表](GLOSSARY.md) · [中文路线图](docs/roadmap.md)
- **过程与历史**：[Superpowers 工作包索引](docs/superpowers/README.md) · [工作包状态目录](docs/superpowers/WORKPACK-STATUS.md)

**文档语言**：生产文档默认使用中文；英文文档仅作为补充，不替代中文权威说明。

**开源协议**：本项目基于 [Apache License 2.0](LICENSE) 开源。
