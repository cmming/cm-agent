package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ClientProject;
import com.cmagent.core.domain.LocalProject;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ProjectChatConfiguration;
import com.cmagent.core.repository.ClientProjectRepository;
import com.cmagent.core.repository.LocalProjectRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.ProjectChatConfigurationRepository;
import com.cmagent.server.audit.AuditAppender;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** 项目聊天选择的模型配置；不保存或返回模型凭据。 */
@Service
public class ProjectChatConfigurationService {
    private final ProjectChatConfigurationRepository configurations;
    private final ModelConfigRepository models;
    private final AuditAppender audit;
    private final TransactionTemplate transaction;
    private final ObjectProvider<LocalProjectRepository> localProjects;
    private final ObjectProvider<ClientProjectRepository> clientProjects;

    public ProjectChatConfigurationService(ProjectChatConfigurationRepository configurations,
            ModelConfigRepository models, AuditAppender audit, @Nullable TransactionTemplate transaction,
            ObjectProvider<LocalProjectRepository> localProjects, ObjectProvider<ClientProjectRepository> clientProjects) {
        this.configurations = configurations;
        this.models = models;
        this.audit = audit;
        this.transaction = transaction;
        this.localProjects = localProjects;
        this.clientProjects = clientProjects;
    }

    /**
     * 读取项目模型选择；调用方须先验证项目来源、所有者及读取权限。
     * @param principal 已认证主体
     * @param kind 已核实的项目种类
     * @param projectId 当前主体可见的项目
     * @return 配置，不存在时返回 null
     */
    public ProjectChatConfiguration get(PrincipalRef principal, ProjectChatConfiguration.ProjectKind kind, UUID projectId) {
        return configurations.find(principal.tenantId(), principal.principalId(), kind, projectId).orElse(null);
    }

    /**
     * 更新项目模型选择，使用版本条件避免并发覆盖。
     * @param principal 已认证主体，租户和所有者只来自此上下文
     * @param kind 已核实的项目种类
     * @param projectId 已验证管理权限的项目
     * @param modelId 当前租户已启用的模型标识
     * @param expectedVersion 零表示首次写入，否则为当前版本
     * @return 保存后的版本
     */
    public synchronized ProjectChatConfiguration put(PrincipalRef principal, ProjectChatConfiguration.ProjectKind kind,
            UUID projectId, UUID modelId, long expectedVersion) {
        if (expectedVersion < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "配置版本无效");
        // 内存仓储无法与审计写入及模型删除共享事务和行锁；拒绝写入避免留下未审计配置或失效引用。
        if (transaction == null || configurations instanceof com.cmagent.server.store.InMemoryProjectChatConfigurationRepository)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "当前存储模式不支持安全更新项目聊天配置，请使用 JDBC 存储");
        try {
            return transaction.execute(status -> save(principal, kind, projectId, modelId, expectedVersion));
        } catch (DuplicateKeyException conflict) {
            // 跨实例首次创建依靠数据库唯一约束判定，失败时不能覆盖另一请求的选择。
            throw new ResponseStatusException(HttpStatus.CONFLICT, "项目聊天配置已变化，请刷新后重试");
        }
    }

    private ProjectChatConfiguration save(PrincipalRef principal, ProjectChatConfiguration.ProjectKind kind,
            UUID projectId, UUID modelId, long expectedVersion) {
        lockActiveProject(principal, kind, projectId);
        ModelConfig model = models.findByTenantAndIdForUpdate(principal.tenantId(), modelId)
                .filter(ModelConfig::enabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "模型配置不可用，请选择当前租户中已启用的模型"));
        var configuration = new ProjectChatConfiguration(principal.tenantId(), principal.principalId(), kind,
                projectId, model.id(), expectedVersion + 1);
        if (expectedVersion == 0) {
            if (get(principal, kind, projectId) != null) throw conflict();
            configurations.insert(configuration);
        } else if (!configurations.update(configuration, expectedVersion)) {
            throw conflict();
        }
        audit.appendControlled(principal.tenantId(), principal.principalId(), "PROJECT_CHAT_CONFIG_UPDATE",
                "PROJECT", projectId.toString(), "SUCCEEDED", "更新项目聊天模型选择");
        return configuration;
    }

    /** 项目行锁与归档、运行快照共用，防止校验后配置写入已归档的项目。 */
    private void lockActiveProject(PrincipalRef principal, ProjectChatConfiguration.ProjectKind kind, UUID projectId) {
        boolean active;
        if (kind == ProjectChatConfiguration.ProjectKind.LOCAL) {
            var repository = localProjects.getIfAvailable();
            var project = repository == null ? null
                    : repository.lock(principal.tenantId(), principal.principalId(), projectId).orElse(null);
            active = project != null && project.state() == LocalProject.State.ACTIVE;
        } else {
            var repository = clientProjects.getIfAvailable();
            var project = repository == null ? null
                    : repository.lock(principal.tenantId(), principal.principalId(), projectId).orElse(null);
            active = project != null && project.state() == ClientProject.State.ACTIVE;
        }
        if (!active) {
            throw new RunControlException(ApiErrorCode.PROJECT_CHAT_MODEL_CONFLICT, "项目已归档或不可用，无法修改聊天配置");
        }
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "项目聊天配置已变化，请刷新后重试");
    }
}
