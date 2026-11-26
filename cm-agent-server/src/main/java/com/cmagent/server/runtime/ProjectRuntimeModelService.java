package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.domain.ProjectRuntimeContext;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RuntimeCheckpoint;
import com.cmagent.core.domain.RuntimeExecutionProfile;
import com.cmagent.core.repository.ClientProjectRepository;
import com.cmagent.core.repository.LocalProjectRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ProjectChatConfigurationRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.repository.RuntimeCheckpointRepository;
import com.cmagent.server.config.AgentScopeRuntimeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 原生项目运行的模型选择及工具授权快照，审批恢复不得切换配置。 */
@Service
public final class ProjectRuntimeModelService {
    private static final String KEY = "project_model_runtime_v1";
    private static final String TYPE = "cm-agent-project-model-runtime-v1";
    private final ProjectChatConfigurationRepository configurations;
    private final ModelConfigRepository models;
    private final RuntimeCheckpointRepository checkpoints;
    private final RunRepository runs;
    private final ObjectProvider<LocalProjectRepository> localProjects;
    private final ObjectProvider<ClientProjectRepository> clientProjects;
    private final ProjectRunAuthorizationService authorizations;
    private final ModelCredentialCipher cipher;
    private final ObjectMapper json;
    private final AgentScopeRuntimeProperties properties;
    private final TransactionTemplate transaction;

    public ProjectRuntimeModelService(ProjectChatConfigurationRepository configurations, ModelConfigRepository models,
            RuntimeCheckpointRepository checkpoints, RunRepository runs, ObjectProvider<LocalProjectRepository> localProjects,
            ObjectProvider<ClientProjectRepository> clientProjects, ProjectRunAuthorizationService authorizations,
            ModelCredentialCipher cipher, ObjectMapper json, AgentScopeRuntimeProperties properties,
            @Nullable TransactionTemplate transaction) {
        this.configurations = configurations;
        this.models = models;
        this.checkpoints = checkpoints;
        this.runs = runs;
        this.localProjects = localProjects;
        this.clientProjects = clientProjects;
        this.authorizations = authorizations;
        this.cipher = cipher;
        this.json = json;
        this.properties = properties;
        this.transaction = transaction;
    }

    /**
     * 固定或验证运行模型与工具授权，项目行锁使首次快照和恢复跨实例串行化。
     * @param principal 原运行发起主体
     * @param run 可信持久化项目运行
     * @param context 已核验的项目来源及固定工具集合
     * @param resume 审批恢复时为 true，缺失或变化必须拒绝
     * @return 模型和无 Agent 的执行参数
     */
    public Prepared prepare(PrincipalRef principal, RunRecord run, ProjectRuntimeContext context, boolean resume) {
        Objects.requireNonNull(principal);
        Objects.requireNonNull(run);
        Objects.requireNonNull(context);
        if (transaction == null || run.sourceKind() == ChatSourceKind.AGENT || run.agentId() != null
                || !principal.tenantId().equals(run.tenantId()) || !principal.principalId().equals(run.principalId())
                || !Objects.equals(run.projectId(), context.sourceBinding().projectId())
                || !run.id().equals(context.sourceBinding().runId()))
            throw new IllegalArgumentException("项目运行上下文不属于当前可信主体");
        return Objects.requireNonNull(transaction.execute(status -> {
            lockProject(run);
            if (runs.findProjectRun(run.tenantId(), run.principalId(), run.sourceKind(), run.projectId(), run.id()).isEmpty())
                throw conflict("项目运行来源已失效");
            var kind = run.sourceKind() == ChatSourceKind.LOCAL_PROJECT
                    ? ProjectChatConfiguration.ProjectKind.LOCAL : ProjectChatConfiguration.ProjectKind.CLIENT;
            var configuration = configurations.find(run.tenantId(), run.principalId(), kind, run.projectId())
                    .orElseThrow(() -> conflict("请先为当前项目选择可用模型"));
            var model = models.findByTenantAndIdForUpdate(run.tenantId(), configuration.modelConfigId())
                    .filter(ModelConfig::enabled).orElseThrow(() -> conflict("项目模型配置不可用，请重新选择模型"));
            String credential = models.findEncryptedApiKeyByTenantAndId(run.tenantId(), model.id()).orElse("");
            var profile = new RuntimeExecutionProfile(model.id(), "项目助手", "你是项目助手，请在授权范围内协助用户。",
                    model.modelName(), 0.7, 10);
            String fingerprint = DatabaseModelCredentialProvider.fingerprint(credential);
            var expected = new Snapshot(configuration, model, profile, fingerprint);
            String user = run.tenantId() + ":" + run.principalId();
            var existing = checkpoints.find(run.tenantId(), user, run.id().toString(), KEY).orElse(null);
            Instant now = Instant.now();
            Instant expiresAt = now.plus(properties.getApprovalTtl());
            if (existing == null) {
                if (resume) throw conflict("项目运行的模型快照已失效，请新建一轮会话");
                try {
                    checkpoints.save(new RuntimeCheckpoint(UUID.randomUUID(), run.tenantId(), user, run.id().toString(),
                            KEY, TYPE, false, cipher.encrypt(json.writeValueAsString(expected)), expiresAt, now, now));
                } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
                    throw new IllegalStateException("项目运行模型快照无法保存", failure);
                }
            } else {
                if (!TYPE.equals(existing.stateType()) || existing.listPayload() || !existing.expiresAt().isAfter(now))
                    throw conflict("项目运行的模型快照已失效，请新建一轮会话");
                try {
                    if (!expected.equals(json.readValue(cipher.decrypt(existing.encryptedPayload()), Snapshot.class)))
                        throw conflict("项目模型配置已变化，请新建一轮会话");
                } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
                    throw new IllegalStateException("项目运行模型快照损坏", failure);
                }
                expiresAt = existing.expiresAt();
            }
            // 工具快照与模型快照共同受项目行锁保护；不能从当前浏览器参数补发授权。
            authorizations.freeze(context, expiresAt, resume);
            return new Prepared(model, profile, fingerprint);
        }));
    }

    private void lockProject(RunRecord run) {
        if (run.sourceKind() == ChatSourceKind.LOCAL_PROJECT) {
            var projects = localProjects.getIfAvailable();
            if (projects == null || projects.lock(run.tenantId(), run.principalId(), run.projectId()).isEmpty())
                throw conflict("本机项目不可用");
        } else {
            var projects = clientProjects.getIfAvailable();
            if (projects == null || projects.lock(run.tenantId(), run.principalId(), run.projectId()).isEmpty())
                throw conflict("设备项目不可用");
        }
    }

    /** 终态、取消或失败后删除本运行授权；调用方只能传入可信仓储 Run。 */
    public void cleanup(RunRecord run) {
        if (run.sourceKind() == ChatSourceKind.AGENT) return;
        authorizations.revoke(run.tenantId(), run.principalId(), run.id());
        checkpoints.delete(run.tenantId(), run.tenantId() + ":" + run.principalId(), run.id().toString(), KEY);
    }

    /**
     * 仅在新审批与等待运行同事务创建时延长模型快照到该审批的权威期限。
     * @param run 可信项目运行
     * @param expiresAt 同事务创建的审批截止时间
     */
    public void retainForApproval(RunRecord run, Instant expiresAt) {
        if (transaction == null || !org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("项目模型快照只能与审批在同一事务续期");
        Objects.requireNonNull(expiresAt);
        lockProject(run);
        var persisted = runs.findProjectRun(run.tenantId(), run.principalId(), run.sourceKind(), run.projectId(), run.id())
                .filter(value -> value.status() == com.cmagent.core.domain.RunStatus.WAITING_APPROVAL)
                .orElseThrow(() -> conflict("项目运行不再等待审批"));
        String user = persisted.tenantId() + ":" + persisted.principalId();
        var row = checkpoints.find(persisted.tenantId(), user, persisted.id().toString(), KEY)
                .orElseThrow(() -> conflict("项目运行的模型快照已失效"));
        Instant now = Instant.now();
        if (row.listPayload() || !TYPE.equals(row.stateType()) || !row.expiresAt().isAfter(now) || !expiresAt.isAfter(now))
            throw conflict("项目运行的模型快照已失效");
        // 只延长同一密文，不从当前模型配置重建；恢复时仍会复核冻结版本和凭据摘要。
        checkpoints.save(new RuntimeCheckpoint(row.id(), row.tenantId(), row.userId(), row.sessionId(), row.stateKey(),
                row.stateType(), false, row.encryptedPayload(), expiresAt, row.createdAt(), now));
        authorizations.retainForApproval(persisted, expiresAt);
    }

    private static RunControlException conflict(String reason) {
        return new RunControlException(com.cmagent.api.ApiErrorCode.PROJECT_CHAT_MODEL_CONFLICT, reason);
    }

    /**
     * @param model 已校验的模型配置
     * @param profile 无 Agent 的运行参数
     * @param credentialFingerprint 适配器实际读取凭据时需要核对的冻结摘要
     */
    public record Prepared(ModelConfig model, RuntimeExecutionProfile profile, String credentialFingerprint) { }
    /** @param configuration 固定的项目模型选择 @param model 固定的模型元数据
     * @param profile 固定的运行参数 @param credentialDigest 密文摘要，不含模型凭据 */
    private record Snapshot(ProjectChatConfiguration configuration, ModelConfig model,
            RuntimeExecutionProfile profile, String credentialDigest) { }
}
