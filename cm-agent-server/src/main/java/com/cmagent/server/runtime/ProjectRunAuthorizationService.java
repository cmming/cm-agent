package com.cmagent.server.runtime;

import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.ClientProject;
import com.cmagent.core.domain.ClientProjectBinding;
import com.cmagent.core.domain.LocalProject;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.LocalClientDevice;
import com.cmagent.core.domain.ProjectRuntimeContext;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RuntimeCheckpoint;
import com.cmagent.core.repository.ClientProjectBindingRepository;
import com.cmagent.core.repository.ClientProjectRepository;
import com.cmagent.core.repository.LocalProjectBindingRepository;
import com.cmagent.core.repository.LocalProjectRepository;
import com.cmagent.core.repository.LocalClientDeviceRepository;
import com.cmagent.core.repository.ProjectRunAuthorizationRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** 项目运行工具授权的持久快照；项目入口关闭或快照缺失时拒绝调用。 */
@Service
public final class ProjectRunAuthorizationService implements ProjectRunAuthorizationRepository {
    private static final String KEY = "project_tool_authorization_v1";
    private static final String TYPE = "cm-agent-project-tool-authorization-v1";
    private final RuntimeCheckpointRepository checkpoints;
    private final RunRepository runs;
    private final ObjectProvider<LocalProjectBindingRepository> localBindings;
    private final ObjectProvider<LocalProjectRepository> localProjects;
    private final ObjectProvider<ClientProjectBindingRepository> clientBindings;
    private final ObjectProvider<ClientProjectRepository> clientProjects;
    /** 不启用设备功能时必须拒绝设备项目授权。 */
    private final ObjectProvider<LocalClientDeviceRepository> devices;
    private final ModelCredentialCipher cipher;
    private final ObjectMapper json;
    private final Clock clock;

    /** Spring 创建组件时不强制启用任一种项目执行入口。 */
    @org.springframework.beans.factory.annotation.Autowired
    public ProjectRunAuthorizationService(RuntimeCheckpointRepository checkpoints, RunRepository runs,
            ObjectProvider<LocalProjectBindingRepository> localBindings,
            ObjectProvider<LocalProjectRepository> localProjects,
            ObjectProvider<ClientProjectBindingRepository> clientBindings,
            ObjectProvider<ClientProjectRepository> clientProjects,
            ObjectProvider<LocalClientDeviceRepository> devices,
            ModelCredentialCipher cipher, ObjectMapper json) {
        this(checkpoints, runs, localBindings, localProjects, clientBindings, clientProjects,
                devices, cipher, json, Clock.systemUTC());
    }

    ProjectRunAuthorizationService(RuntimeCheckpointRepository checkpoints, RunRepository runs,
            ObjectProvider<LocalProjectBindingRepository> localBindings,
            ObjectProvider<LocalProjectRepository> localProjects,
            ObjectProvider<ClientProjectBindingRepository> clientBindings,
            ObjectProvider<ClientProjectRepository> clientProjects,
            ObjectProvider<LocalClientDeviceRepository> devices,
            ModelCredentialCipher cipher, ObjectMapper json, Clock clock) {
        this.checkpoints = Objects.requireNonNull(checkpoints);
        this.runs = Objects.requireNonNull(runs);
        this.localBindings = Objects.requireNonNull(localBindings);
        this.localProjects = Objects.requireNonNull(localProjects);
        this.clientBindings = Objects.requireNonNull(clientBindings);
        this.clientProjects = Objects.requireNonNull(clientProjects);
        this.devices = Objects.requireNonNull(devices);
        this.cipher = Objects.requireNonNull(cipher);
        this.json = Objects.requireNonNull(json);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * 冻结服务端已核验的项目上下文；恢复时只能验证原快照，不能用新工具集合重建授权。
     *
     * <p>调用方必须使用服务端持有的 Run 和上下文，首发须在项目运行的串行化边界调用。
     * 到期时间由调用方按审批恢复期限固定；已存在快照不会被续期或覆盖。</p>
     * @param context 服务端准备的固定项目和工具集合
     * @param expiresAt 不晚于运行及审批状态允许的授权截止时间
     * @param resume 是否为审批恢复
     */
    public synchronized void freeze(ProjectRuntimeContext context, Instant expiresAt, boolean resume) {
        Objects.requireNonNull(context, "项目上下文不能为空");
        Objects.requireNonNull(expiresAt, "授权期限不能为空");
        var binding = context.sourceBinding();
        if (binding.agentId() != null || binding.runId() == null || !expiresAt.isAfter(clock.instant()))
            throw new IllegalArgumentException("原生项目运行授权参数无效");
        Snapshot expected = new Snapshot(context.binding(), context.clientBinding(), context.protectedToolIds(),
                context.authorizationMode());
        if (!validSource(expected, binding.tenantId(), binding.ownerId(), binding.runId())
                || expected.toolIds().stream().anyMatch(id -> !managed(expected, binding.tenantId(), id)))
            throw new IllegalStateException("项目运行来源或固定工具无效");
        String user = user(binding.tenantId(), binding.ownerId());
        RuntimeCheckpoint existing = checkpoints.find(binding.tenantId(), user, binding.runId().toString(), KEY).orElse(null);
        if (existing != null) {
            Snapshot actual = read(existing);
            if (actual == null || !actual.equals(expected))
                throw new IllegalStateException("项目运行授权快照已失效或变化");
            return;
        }
        if (resume) throw new IllegalStateException("项目运行恢复授权快照缺失");
        try {
            Instant now = clock.instant();
            checkpoints.save(new RuntimeCheckpoint(UUID.randomUUID(), binding.tenantId(), user,
                    binding.runId().toString(), KEY, TYPE, false,
                    cipher.encrypt(json.writeValueAsString(expected)), expiresAt, now, now));
        } catch (IOException failure) {
            throw new IllegalStateException("项目运行授权快照无法编码", failure);
        }
    }

    /**
     * 在审批创建的短事务内续期原工具授权；保留原始密文和来源，禁止从当前工具目录重建。
     * @param run 仓储确认的待审批项目运行
     * @param expiresAt 新审批的权威截止时间
     */
    void retainForApproval(com.cmagent.core.domain.RunRecord run, Instant expiresAt) {
        String user = user(run.tenantId(), run.principalId());
        var row = checkpoints.find(run.tenantId(), user, run.id().toString(), KEY).orElse(null);
        var now = clock.instant();
        if (row == null || read(row) == null || !expiresAt.isAfter(now))
            throw new IllegalStateException("项目运行授权快照已失效");
        checkpoints.save(new RuntimeCheckpoint(row.id(), row.tenantId(), row.userId(), row.sessionId(), row.stateKey(),
                row.stateType(), false, row.encryptedPayload(), expiresAt, row.createdAt(), now));
    }

    @Override
    public boolean isToolAllowed(UUID tenantId, String ownerId, UUID runId, UUID toolId) {
        if (tenantId == null || ownerId == null || ownerId.isBlank() || runId == null || toolId == null) return false;
        var row = checkpoints.find(tenantId, user(tenantId, ownerId), runId.toString(), KEY).orElse(null);
        Snapshot snapshot = row == null ? null : read(row);
        return snapshot != null && snapshot.toolIds().contains(toolId)
                && managed(snapshot, tenantId, toolId) && validSource(snapshot, tenantId, ownerId, runId);
    }

    /**
     * Run 终态时删除本组件快照；调用方必须使用已经核验的运行主体，不接受 HTTP 自报的归属。
     * @param tenantId 可信租户
     * @param ownerId 原运行主体
     * @param runId 服务端运行标识
     */
    public void revoke(UUID tenantId, String ownerId, UUID runId) {
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(ownerId);
        Objects.requireNonNull(runId);
        checkpoints.delete(tenantId, user(tenantId, ownerId), runId.toString(), KEY);
    }

    private Snapshot read(RuntimeCheckpoint row) {
        if (row.listPayload() || !TYPE.equals(row.stateType()) || !row.expiresAt().isAfter(clock.instant())) return null;
        try {
            return json.readValue(cipher.decrypt(row.encryptedPayload()), Snapshot.class);
        } catch (IOException | IllegalArgumentException | IllegalStateException invalid) {
            // 损坏或不可解密的授权快照不能回退为项目当前工具目录。
            return null;
        }
    }

    private boolean validSource(Snapshot snapshot, UUID tenant, String owner, UUID runId) {
        if (snapshot.localBinding() != null) {
            var bindings = localBindings.getIfAvailable();
            var projects = localProjects.getIfAvailable();
            var fixed = snapshot.localBinding();
            if (bindings == null || projects == null || snapshot.clientBinding() != null
                    || fixed.agentId() != null) return false;
            if (!bindings.run(tenant, owner, runId).filter(fixed::equals).isPresent()) return false;
            if (!bindings.conversation(tenant, owner, fixed.conversationId()).filter(source -> source.runId() == null
                    && source.agentId() == null && source.projectId().equals(fixed.projectId())
                    && source.rootBindingId().equals(fixed.rootBindingId()) && source.rootIdentity().equals(fixed.rootIdentity())
                    && source.nodeId().equals(fixed.nodeId()) && source.projectVersion() == fixed.projectVersion()).isPresent()) return false;
            if (!projects.find(tenant, owner, fixed.projectId()).filter(p -> p.state() == LocalProject.State.ACTIVE
                    && p.rootBindingId().equals(fixed.rootBindingId()) && p.rootIdentity().equals(fixed.rootIdentity())
                    && p.nodeId().equals(fixed.nodeId())).isPresent()) return false;
            return active(runs.findProjectRun(tenant, owner, ChatSourceKind.LOCAL_PROJECT, fixed.projectId(), runId).orElse(null));
        }
        var fixed = snapshot.clientBinding();
        var bindings = clientBindings.getIfAvailable();
        var projects = clientProjects.getIfAvailable();
        var deviceRepository = devices.getIfAvailable();
        if (fixed == null || bindings == null || projects == null || deviceRepository == null || fixed.agentId() != null) return false;
        if (!bindings.run(tenant, owner, runId).filter(fixed::equals).isPresent()) return false;
        if (!bindings.conversation(tenant, owner, fixed.conversationId()).filter(source -> source.runId() == null
                && source.agentId() == null && source.projectId().equals(fixed.projectId())
                && source.deviceId().equals(fixed.deviceId()) && source.clientRootId().equals(fixed.clientRootId())
                && source.rootIdentity().equals(fixed.rootIdentity()) && source.projectVersion() == fixed.projectVersion()).isPresent()) return false;
        if (!projects.find(tenant, owner, fixed.projectId()).filter(p -> p.state() == ClientProject.State.ACTIVE
                && p.deviceId().equals(fixed.deviceId()) && p.clientRootId().equals(fixed.clientRootId())
                && p.rootIdentity().equals(fixed.rootIdentity())).isPresent()) return false;
        // 缓存的项目正文不需要设备再次联网，因此每次授权仍须按可信主体复查设备撤销状态。
        if (!deviceRepository.find(tenant, owner, fixed.deviceId()).filter(device ->
                device.tenantId().equals(tenant) && device.ownerId().equals(owner)
                        && device.id().equals(fixed.deviceId()) && device.state() == LocalClientDevice.State.ACTIVE).isPresent()) return false;
        return active(runs.findProjectRun(tenant, owner, ChatSourceKind.CLIENT_PROJECT, fixed.projectId(), runId).orElse(null));
    }

    private static boolean active(RunRecord run) {
        return run != null && (run.status() == RunStatus.RUNNING || run.status() == RunStatus.WAITING_APPROVAL);
    }

    private static boolean managed(Snapshot snapshot, UUID tenant, UUID toolId) {
        return snapshot.localBinding() != null ? LocalProjectToolCatalog.managed(tenant, toolId)
                : ClientProjectToolCatalog.managed(tenant, toolId);
    }

    private static String user(UUID tenant, String owner) { return tenant + ":" + owner; }

    /** @param localBinding 本机来源，设备来源时为空
     * @param clientBinding 设备来源，本机来源时为空
     * @param toolIds 首发冻结的精确工具标识集合
     * @param authorizationMode 首发冻结的操作确认方式 */
    private record Snapshot(LocalProjectBinding localBinding, ClientProjectBinding clientBinding, Set<UUID> toolIds,
                            OperationAuthorizationMode authorizationMode) {
        Snapshot {
            if ((localBinding == null) == (clientBinding == null)) throw new IllegalArgumentException("项目来源不唯一");
            toolIds = Set.copyOf(Objects.requireNonNull(toolIds));
            Objects.requireNonNull(authorizationMode);
        }
    }
}
