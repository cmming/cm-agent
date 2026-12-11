# 技能沙箱端点部署与管理

默认情况下技能脚本执行处于关闭状态。启用后，无论是本机还是远程 Docker 端点，均严格保留固定版本 Python 3、无网络、非 root、只读根文件系统、CPU/内存/PID 与输入输出限额、Run 授权、累计预算、防重执行及 TEST 门禁；远程连接不会扩大技能的可执行范围。

> 快速导航：[配置与优先级](#配置与优先级) · [SSH 与双向 TLS](#ssh与双向tls) · [租户控制台和 API](#租户控制台和api) · [持久化、扩展与验证](#持久化扩展与验证) · [端点执行后的文件交付](#端点执行后的文件交付)

## 配置与优先级

完整属性名、默认值、环境变量、限额和 SSH 账号密码示例见 [技能脚本沙箱与远程 Docker 配置](configuration.md#技能脚本沙箱与远程-docker)；本文侧重端点管理、连接操作和安全要求。

- **选择优先级**：优先使用当前可信租户的默认端点；没有租户默认时使用部署默认连接。
- **失败不降级与单次固定**：已选择端点连接失败直接报错，不自动回退到其他端点或本机。每次调用固定端点、配置版本、凭据版本与连接快照，运行期间切换默认端点或轮换凭据不会影响在途调用的执行与清理；停用或删除原端点会使交付阶段失败。
- **V3 热生效与部署红线分工**：`cm-agent.skills.sandbox.{timeout,max-input-bytes,max-output-bytes,allowed-targets}` 与 `artifacts.{retention,collection-timeout}` 可在 V3 系统配置页（`/console/v3/settings.html`）在线热改（作用于后续新调用）；`enabled`、`backend`、`image`、`runtime`、`max-concurrent`、`encryption-key` 与 `connection.*` 均属部署期只读或安全红线，须经外部配置重启生效。

部署配置位于 `cm-agent.skills.sandbox`（已直接整合在 `application.yml` 中，可通过外部 YAML 或环境变量覆盖）。以下仅为占位示例，不包含可用凭据：

```yaml
cm-agent:
  skills:
    sandbox:
      enabled: true
      backend: docker
      allowed-targets:
        - sandbox.example.invalid:22
        - sandbox-tls.example.invalid:2376
      encryption-key: ${CM_AGENT_SKILL_SANDBOX_ENCRYPTION_KEY:}
      connection:
        mode: SSH
        host: sandbox.example.invalid
        port: 22
        username: sandbox
        private-key-file: /run/secrets/sandbox-ssh-key
        known-hosts-file: /run/secrets/sandbox-known-hosts
```

- **端点凭据主密钥**：`encryption-key` 是独立的 32 字节随机值 Base64 编码，必须由部署 Secret 注入，严禁复用 JWT 或模型凭据主密钥。缺失或无效时服务仍可启动，但拒绝端点写入与远程凭据解密，读接口只返回未就绪状态。生产必须使用 JDBC 持久化（memory 仅限 `local`/`test`）。更换主密钥前须安排旧材料解密与重新加密，当前无自动跨主密钥轮换接口。
- **目标白名单与地址校验**：`LOCAL` 使用部署机 Docker socket（`host`/`username` 为空、`port=0`）。`SSH` 与 `TLS` 目标必须精确命中 `allowed-targets`（`host:port`），解析地址禁止未指定、链路本地或组播地址；私网主机亦须显式登记。连接固定已核验 IP，TLS 严格校验原 host 证书身份；此策略独立于业务 HTTP 工具的公网限制。

## SSH与双向TLS

| 连接模式 | 必需客户端/材料 | 核心安全约束 |
| --- | --- | --- |
| `LOCAL` | 本机 Docker CLI | 使用私有空 `--config` 与固定 `--host`，不继承全局 context 或代理 |
| `SSH`（`KEY`，默认） | Docker CLI + OpenSSH 客户端、无交互口令私钥、可信 `known_hosts` | 不读用户 SSH 配置/agent，不执行远端任意命令；`HostKeyAlias` 固定原 `host`（不附端口） |
| `SSH`（`PASSWORD`） | Docker CLI + 密码文件（部署）或加密密码（控制台）、可信 `known_hosts` | 通过 JSch 2.28.7 内存认证与固定 Unix socket 转发，远端 sshd 须允许 password（不支持 keyboard-interactive/MFA） |
| `TLS`（双向） | Docker CLI + CA 证书、客户端证书链、未加密 PKCS#8 PEM 私钥 | 服务端证书 SAN 须覆盖 `host` 且未过期；在内存建回环短期中继，材料不落 Docker 全局配置 |

**SSH 账号密码模式配置替换示例**（移除 `private-key-file` 并改为下述字段）：

```yaml
ssh-auth-type: PASSWORD
password-file: /run/secrets/sandbox-ssh-password
known-hosts-file: /run/secrets/sandbox-known-hosts
```

- **凭据安全边界**：`password-file` 仅限部署者提供宿主 Secret 路径，控制台不可提交文件路径。密码文件原样读取且不 trim（非空、UTF-8 ≤ 4096 字节、不含 NUL/CR/LF 或末尾换行），认证材料总计 ≤ 128 KiB。`KEY`/`TLS` 禁止附带密码，`PASSWORD` 禁止夹带私钥或 TLS 证书。密码绝不写入 CLI 参数、子进程环境、URL、日志、审计、明文临时文件或浏览器存储（JVM 堆中解密 `String` 仍受 GC 生命周期限制）。
- **连接隔离与镜像预拉取**：远端 Linux 账号须有权访问 `/var/run/docker.sock` 并允许 Unix socket 转发。显式 `LOCAL`/`SSH`/`TLS` 不继承 `DOCKER_HOST` 或用户 SSH 配置；仅当 `mode` 留空时兼容历史本机 unix/npipe `DOCKER_HOST`，旧远程 `DOCKER_HOST` 一律拒绝。镜像必须在目标 Docker daemon 预拉取，服务端不自动拉取镜像。

## 租户控制台和API

在技能管理页（默认 V3 `/console/v3/skills.html`，兼容 V2 `/console/v2/skills.html`）切换至「沙箱端点」页签：新建或编辑 → 保存 → 测试连接 → 设为默认。修改配置或轮换材料后既有探测版本立即失效，须重新测试；默认端点不可直接删除，需先切换或取消默认。测试连接校验远端 Linux 环境、资源配额支持、可信镜像及可选 runtime，不等同于技能 TEST 或发布验收。

### 权限清单

管理角色需分别授予以下权限（旧令牌需重新登录生效；端点权限不授予 Agent 运行或业务工具权限）：

| 权限 | 用途 |
| --- | --- |
| `sandbox:read` | 本租户端点列表与详情 |
| `sandbox:write` | 创建、更新与默认端点切换 |
| `sandbox:credential:write` | 提交或轮换认证材料（含转为 `LOCAL` 时清除旧材料） |
| `sandbox:test` | 对已保存端点的当前版本执行连接探测 |
| `sandbox:delete` | 删除非默认端点 |

### REST API 清单（前缀 `/api/skill-sandbox-endpoints`）

| 方法与路径 | 说明与并发约束 |
| --- | --- |
| `GET /` | 列出本租户端点投影（仅含 `hasCredential`、`credentialVersion`、探测版本等状态，不返回明文或密文） |
| `POST /` | 创建端点（`tenant` 仅取认证主体，禁止指定后端类、主密钥、宿主路径、镜像或限额） |
| `PUT /{id}` | 携带 `revision` 更新端点；省略 `credentials` 在协议与认证类型不变时保留原凭据 |
| `DELETE /{id}?revision=...` | 携带 `revision` 逻辑删除非默认端点 |
| `POST /{id}/probe` | 携带 `revision` 在事务外探测连接并按原版本回写（并发冲突返回 `409`） |
| `PUT /default` | 携带 `endpointId` 与 `revision` 切换默认端点（`endpointId=null` 表示取消租户默认） |

所有管理写变更均与严格审计在同一短事务完成。常见失败状态码如下（页面展示脱敏中文原因、稳定 `errorCode` 与可检索 `errorId`）：

| HTTP 状态 | 典型原因 |
| --- | --- |
| `400` / `401` | 参数/格式校验失败；未登录或认证失效 |
| `403` / `404` | 缺少对应 `sandbox:*` 权限或目标不在 `allowed-targets`；跨租户或端点不存在 |
| `409` / `429` | 版本冲突、仍为默认端点禁止删除；触发端点或并发配额限制 |
| `502` / `503` / `504` | 远端身份校验失败；审计/持久化/凭据主密钥不可用或容器清理异常；探测或执行超时 |

## 持久化、扩展与验证

- **数据库迁移（V16 → V17）**：
  - `V16` 新增 `skill_sandbox_endpoints` 与 `skill_sandbox_defaults`（PostgreSQL/MySQL 双方言均附逐表逐字段中文原生注释）；默认表以 `tenant_id` 为主键并用复合外键防止跨租户引用，通过 CAS 与租户行锁保证多实例默认唯一。凭据使用 AES-256-GCM 加密，AAD 绑定 `tenantId`、`endpointId` 与 `credentialVersion`，MySQL 以 `MEDIUMTEXT` 承载加密后的 128 KiB 材料上限。删除采用软删除，在途调用沿用原快照完成清理。
  - `V17` 为两库端点新增 `ssh_auth_type` 列（旧 V16 记录默认 `KEY`），并兼容既有认证材料密文格式。切换认证类型必须具备 `sandbox:credential:write` 并提交完整新材料（只提交空密码不会轮换）。混合版本实例不可管理 `PASSWORD` 端点，须统一升级后启用。
- **后端扩展 SPI**：通用扩展实现 `cm-agent-core` 的 `SkillSandboxBackend` 并通过 Server Bean 注册唯一 `backendId`（禁止配置任意类名反射加载）；当前仅提供 Docker 后端，未实现 HTTP/E2B/Kubernetes/任意 SSH 命令后端。句柄须支持线程取消与幂等关闭，清理无法确认时抛出失败；外层 `ManagedSkillSandbox` 统一施加预算、并发、资源限额与输出脱敏。
- **容器与远程网关验证**：Docker/JDBC/Flyway 验证须在 `ssh rocky` 的 `maven:3.9.9-eclipse-temurin-21` 容器执行。设置 `CM_AGENT_TEST_SANDBOX=true` 启用本机沙箱隔离回归；设置 `CM_AGENT_TEST_REMOTE_SANDBOX=true` 启用项目一次性 SSH/TLS 网关夹具（受限网络可通过 `CM_AGENT_TEST_SSH_PACKAGE_DIR` 指定离线 APK 目录，仍校验 Alpine 签名）。实际验证记录与限制见 [技能沙箱账本](superpowers/progress/2026-09-30-skill-sandbox-ledger.md)。断连后清理无法确认时，该实例保留占用配额并返回失败，运维仅检查残留的 `cm-agent-skill-*` 容器；当前不提供跨实例自动接管或脚本重放。

## 端点执行后的文件交付

文件产物策略由独立部署配置 `cm-agent.skills.sandbox.artifacts` 控制，不在租户端点表保存路径或文件密钥。`LOCAL`、`SSH KEY`、`SSH PASSWORD`、`TLS` 均在当前固定连接中完成执行、容器退出前回传和清理，禁止切换端点或回退本机；服务端持久卷绝不挂载到执行主机容器。

固定 Python 脚本通过 `os.environ["CM_AGENT_ARTIFACT_DIR"]` 写入 `/workspace/output`，仅收集允许类型的普通文件（链接、特殊文件、逃逸路径、畸形帧或超限均拒绝本次调用）。有效文件先暂存，待 Run 持久化及严格审计均成功后才公开；控制台 TEST、运行详情和聊天回复中的“生成文件”按当前会话鉴权下载，展示文件名、类型、大小与有效期。端点后续停用不影响历史文件归属，保留期与下载权限仍每次重新核验。完整配置与补偿说明见 [技能沙箱文件产物](configuration.md#技能沙箱文件产物) 与 [文件产物持久卷与补偿](operations.md#文件产物持久卷与补偿)。
