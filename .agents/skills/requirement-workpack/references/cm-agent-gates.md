# CM Agent 分模块门禁与验证路由

生成或迭代工作包时，**只装配本次改动实际命中的模块门禁**，不为未涉及的模块堆砌样板。所有约束以当前 [AGENTS.md](../../../../AGENTS.md) 与 [文档总入口](../../../../docs/README.md#当前事实来源矩阵) 为准；版本号或测试总数以仓库实时核查结果为准，不硬编码易腐化计数。

## 1. 通用前置与收口门禁（所有代码与文档改动适用）

| 检查项 | 必须核对的内容 |
|---|---|
| 环境与基线 | 核实 `java -version` 与 `mvn -v` 均为 JDK 21（`maven.compiler.release=21`）、Maven 3.9+；记录开工 `HEAD`、工作树与暂存区，严禁覆盖无关脏文件 |
| 代码定位 | 仓库存在 `.codegraph/` 时先用 `codegraph explore` / `codegraph_explore` 定位符号与调用链，索引缺失或新文件未入库时再用搜索与源码直读补查并记录限制 |
| 中文代码注释 | 改动 Java 代码时逐条核对 [AGENTS.md 代码注释触发清单](../../../../AGENTS.md#代码注释与-javadoc-规范)（枚举常量、record `@param` JavaDoc、生命周期/并发/事务、权限与多租户边界、重试/降级/异常转换、框架隐式行为等），须在同次改动直接落地 |
| 敏感信息红线 | 严禁把真实 JWT secret、数据库密码、模型 API Key、完整生产 JDBC URL 或用户本机凭据写入代码、测试、日志、迁移或工作包 |
| 索引与发布说明 | 收口前运行 `validate_workpack.py`，在 [工作包索引](../../../../docs/superpowers/README.md) 登记/更新本主题；涉及对外可见行为变化时更新 [发布说明](../../../../docs/release-notes.md) 或在最终输出说明未更新原因 |
| 生产文档同步 | 配置、部署、安全、数据库、Profile 或控制台入口变化时，按 [事实来源矩阵](../../../../docs/README.md#当前事实来源矩阵) 同步对应权威说明（`README.md`、`docs/configuration.md`、`docs/deployment.md`、`docs/operations.md` 等） |

## 2. 按模块路由的专项门禁

### `cm-agent-api` / `cm-agent-core`

- **依赖红线**：零 Spring、零 JDBC、零 AgentScope 依赖；不引入 JPA Entity 或 Spring Data Repository。
- **领域不变量与注释**：领域模型以 Java `record` 为主，在紧凑构造器维护范围校验与防御性 `List.copyOf`；每个枚举常量补充中文 JavaDoc，每个 `record` 组件须在类型 JavaDoc 用 `@param` 逐一说明语义。
- **快速验证**：`mvn -pl cm-agent-core -am test`。

### `cm-agent-agentscope-adapter`

- **依赖与边界**：零 Spring/JDBC 依赖；AgentScope 与 Provider 扩展保持 `optional` 依赖，由装配方引入。
- **工具授权与重试策略**：模型重试 `1–5` 次，工具调用固定单次不重试；工具桥接器不得按 endpoint 自动联网，必须经 `ToolInvocationGateway` 二次授权（详见 [Adapter 说明](../../../../cm-agent-agentscope-adapter/README.md)）。
- **快速验证**：`mvn -pl cm-agent-agentscope-adapter -am test`。

### `cm-agent-persistence` / Flyway 数据库迁移

- **迁移版本号与不可变历史**：严禁修改已发布迁移（如 `V1__init_schema.sql` 等）；新增变更前先核查 `cm-agent-persistence/src/main/resources/db/migration/`（含 `postgresql/` 与 `mysql/` 方言子目录）当前最大版本号并顺序递增。
- **双库兼容与原生中文注释**：同时兼容 PostgreSQL 16（含 Supabase PostgreSQL）与 MySQL 8.4；新增/修改的每张表和每个字段都必须提供非空中文数据库原生注释（语法不兼容时在 `postgresql/` 与 `mysql/` 放置同版本号方言脚本并经 `CmAgentFlyway` 加载）。
- **租户隔离与 Repository**：使用 Spring `JdbcClient` 与命名参数；新表默认含 tenant 隔离、必要索引与创建/更新时间；跨租户读取必须补测试。
- **强制远程容器验证**：涉及 Flyway 迁移、JDBC Repository、Testcontainers 或 Docker Compose 时，**必须通过 `ssh rocky` 在 Rocky Linux 虚拟机的 `maven:3.9.9-eclipse-temurin-21` 容器中执行**（严禁排到本机 Docker Desktop）；执行前确认远程 Docker 可用、JDK 21 与 Git 提交一致；若环境不可达则在账本记录确切阻塞与未执行项。
- **验证命令**：在 Rocky 容器中执行 `mvn -pl cm-agent-persistence -am test`（确保覆盖 PostgreSQL `16-alpine` 与 MySQL `8.4` 逐表逐字段中文注释校验）。

### `cm-agent-spring-boot-starter`

- **属性与元数据**：持久化默认保持 `memory`；大小类配置统一支持 Spring `DataSize` 单位（如 `32KB`/`4MB`）并兼容纯字节数；变更 `cm-agent.*` 配置属性后核对 Spring 配置元数据与 [全量自定义配置参考](../../../../docs/application-custom-reference.yml)。
- **快速验证**：`mvn -pl cm-agent-spring-boot-starter -am test`。

### `cm-agent-server`

- **安全、多租户与审计**：Controller 仅做路由、校验、主体解析、授权与审计触发（不写 SQL、不直接操 DataSource）；`tenantId` 必须取自认证主体或受控上下文，绝不信任客户端入参覆盖；权限拒绝必须记录审计。
- **Profile 安全门禁**：Server Profile 已收敛为 `local`、`test`、`production`（分组别名 `prod`/`supabase`）；禁止在生产类 Profile 启用 bootstrap admin、dev JWT fallback 或 `memory` 持久化。
- **错误诊断规范**：跨层/异步失败须带可关联 `errorId`、稳定 `errorCode` 与脱敏中文原因；未知内部异常不泄露异常类名、堆栈、SQL、路径或内部 URL；前后端 `errorId` 必须与后台结构化失败日志一致，失败分支须补脱敏与关联测试。
- **编译注解处理器与依赖**：`cm-agent-server/pom.xml` 的 `annotationProcessorPaths` 必须同时保留 `lombok` 与 `spring-boot-configuration-processor`；MCP 服务端使用 `2.0.0`，禁止把 `2.0.0` 覆盖到依赖 `0.17.0` 的 `cm-agent-examples/dashscope-mcp-agent`。
- **本地脏配置隔离技巧**：工作区若存在开发者本地未提交的调试用 `application*.yml`，运行完整 `@SpringBootTest` / MockMvc 回归时可通过 `-DargLine=-Dspring.config.location=file:///<干净配置目录>/` 隔离验证，同时保护用户本地文件不被覆写。
- **验证命令**：`mvn -pl cm-agent-server -am test`（定向调试可加 `-Dtest=... -Dsurefire.failIfNoSpecifiedTests=false`）。

### `cm-agent-console`

- **视觉与版本兼容**：默认控制台为 V3，遵循 [V3 视觉规范](../../../../docs/design/console-v3/DESIGN.md)；改动不破坏 V1/V2 既有兼容入口（V2 基线见 [V2 设计系统](../../../../DESIGN.md)）。
- **视口与可用性**：常用桌面尺寸及最小窗口 `960 × 640`、窄屏/键盘焦点、中文长路径、高风险确认与脱敏展示须可操作无溢出。
- **协同技能**：涉及较复杂的页面重构、视觉层次或交互体验评审时，可联动本项目已安装的 `/impeccable` 技能。
- **验证命令**：
  - 前端语法检查：`node --check <改动 JS 文件>`
  - 前端单测：`node --test cm-agent-console/src/test/js/*.test.cjs`
  - 模块 Java 测试：`mvn -pl cm-agent-console test`

### `cm-agent-desktop` / `cm-agent-local-client`

- **产品与安全 ADR**：项目会话归属遵守 [ADR 0002](../../../../docs/adr/0002-desktop-project-conversation.md)（单会话固定归属单项目、跨项目强隔离）；项目内容外发与授权档位遵守 [ADR 0003](../../../../docs/adr/0003-desktop-project-model-disclosure.md)（拒绝外发严格零送达）。
- **源码运行 vs 打包产物边界**：验证真实桌面体验时不能只凭源码启动外推；须区分源码测试与真实安装包验收——先经 `mvn -q -pl cm-agent-server -am "-DskipTests" install` 与 `spring-boot:repackage` 生成可执行 Server JAR，再用 `scripts/package-windows-desktop.ps1` 打出 Windows x64 桌面包，并核对本地开发配置已剥离、内嵌 PostgreSQL 16 冷启动正常。
- **模型夹具 vs 真实在线模型边界**：在账本中必须显式区分确定性模型协议夹具覆盖范围与真实公网在线模型待补测范围，不得混同。
- **隔离验收与现场清理**：桌面端冷启动验证必须使用独立的 `--user-data-dir` 与 `CM_AGENT_PILOT_HOME`，严禁污染用户现有 `%LOCALAPPDATA%` 数据；验收结束后清理临时 Windows 凭据条目、临时目录与测试进程。
- **本机客户端平台测试**：`cm-agent-local-client` 涉及 Windows 原生 SID/ACL 校验（JNA）或平台相关用例时注意标注平台条件，避免在 Linux CI 上误触发失败。
- **验证命令**：`mvn -pl cm-agent-local-client -am test`、`node --check cm-agent-desktop/main.js` 及按需的真实打包端到端验收。

### `cm-agent-examples` / `scripts/` / CI 工作流

- **示例边界**：`dashscope-mcp-agent` 固定 MCP 客户端 SDK `0.17.0`（避免与 AgentScope 2.0.2 签名冲突）；示例配置全部使用环境变量或安全占位符。
- **脚本与工作流**：涉及 `scripts/manage-local-runtime.{ps1,sh}`、`scripts/package-windows-*.ps1` 或 `.github/workflows/*.yml` 时，注意仓库上下文、双平台路径分隔符与产物校验（如 `SHA256SUMS.txt`）。

## 3. 常用整仓验证命令速查

- 全量非容器/多模块测试：`mvn -q test`
- 快速打包（不含可执行 Server repackage）：`mvn -q "-DskipTests" package`
- 控制台全量 JS 单测：`node --test cm-agent-console/src/test/js/*.test.cjs`
- 工作包一致性校验：`python -B .agents/skills/requirement-workpack/scripts/validate_workpack.py --topic <YYYY-MM-DD>-<topic>`
- 空白与冲突检查：`git diff --check`
