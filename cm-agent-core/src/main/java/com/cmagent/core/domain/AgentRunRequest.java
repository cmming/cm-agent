package com.cmagent.core.domain;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.security.OperationAuthorizationSnapshot;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 封装一次 Agent 运行所需的定义、模型、主体、工具和固定技能上下文。
 *
 * @param runId 运行唯一标识，同时作为无会话运行时的 sessionId
 * @param tenantId 运行归属租户，全部参与对象的租户一致性以此为基准
 * @param agent 被运行的 Agent 定义；项目运行可为空
 * @param modelConfig 本次运行使用的模型配置，须与可信运行参数一致
 * @param principal 发起运行的认证主体
 * @param input 用户输入文本
 * @param tools 预筛选后的授权工具集合，构造时逐个校验租户归属
 * @param conversationId 可选的持久化会话标识；为空表示单轮或试运行
 * @param skills 本次运行已固定版本的技能集合
 * @param skillDependencies 按技能标识分组的固定依赖解析
 * @param cancellation 本运行独享的停止信号，由可信服务端创建，不接受客户端覆盖
 * @param workspaceContext 可选的可信只读参考快照；旧调用默认不携带，不授予文件或工具权限
 * @param projectContext 可选的可信项目Run及受保护工具标识；带固定 Agent 的项目运行允许叠加显式只读参考快照，无 Agent 原生运行仍禁止携带参考快照
 * @param localClientAuthorization 可选的本轮设备授权；旧调用默认没有本机客户端能力
 * @param projectModelDisclosure 本机项目模型发送边界，仅由运行宿主注入到当前项目 Run
 * @param executionProfile 运行宿主固定的模型及推理参数；旧 Agent 调用自动派生
 * @param credentialFingerprint 项目运行冻结的凭据密文摘要，由宿主提供，普通运行为空
 */
public record AgentRunRequest(
        UUID runId,
        UUID tenantId,
        AgentDefinition agent,
        ModelConfig modelConfig,
        PrincipalRef principal,
        String input,
        List<ToolDefinition> tools,
        UUID conversationId,
        List<SkillVersionView> skills,
        Map<UUID, List<SkillDependencyResolution>> skillDependencies,
        com.cmagent.core.runtime.RunCancellation cancellation,
        WorkspaceContextSnapshot workspaceContext,
        ProjectRuntimeContext projectContext,
        OperationAuthorizationSnapshot localClientAuthorization,
        com.cmagent.core.runtime.ProjectModelDisclosureGateway projectModelDisclosure,
        RuntimeExecutionProfile executionProfile,
        String credentialFingerprint
) {
    /** 保留不携带凭据版本的嵌入式构造合同；生产项目运行始终附带服务端快照。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation, WorkspaceContextSnapshot workspaceContext,
            ProjectRuntimeContext projectContext, OperationAuthorizationSnapshot localClientAuthorization,
            com.cmagent.core.runtime.ProjectModelDisclosureGateway projectModelDisclosure,
            RuntimeExecutionProfile executionProfile) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills,
                dependencies, cancellation, workspaceContext, projectContext, localClientAuthorization,
                projectModelDisclosure, executionProfile, null);
    }

    /** 保留原完整构造合同；历史 Agent 调用沿用其定义中的执行参数。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation, WorkspaceContextSnapshot workspaceContext,
            ProjectRuntimeContext projectContext, OperationAuthorizationSnapshot localClientAuthorization,
            com.cmagent.core.runtime.ProjectModelDisclosureGateway projectModelDisclosure) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills,
                dependencies, cancellation, workspaceContext, projectContext, localClientAuthorization,
                projectModelDisclosure, null);
    }
    /** 保留设备授权调用合同，由当前运行编排按需接入模型发送边界。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation, WorkspaceContextSnapshot workspaceContext,
            ProjectRuntimeContext projectContext, OperationAuthorizationSnapshot localClientAuthorization) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills,
                dependencies, cancellation, workspaceContext, projectContext, localClientAuthorization, null);
    }
    /** 保留加入本机客户端授权前的十三参数合同；旧运行不能隐式取得设备能力。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation, WorkspaceContextSnapshot workspaceContext,
            ProjectRuntimeContext projectContext) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills,
                dependencies, cancellation, workspaceContext, projectContext, null);
    }

    /** 保留原十二参数合同；旧资料运行不隐式获得本机项目工具。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation, WorkspaceContextSnapshot workspaceContext) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills, dependencies,
                cancellation, workspaceContext, null);
    }
    /** 保留原十一参数调用；宿主未显式准备资料时不增加输入或状态。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> dependencies,
            com.cmagent.core.runtime.RunCancellation cancellation) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills, dependencies, cancellation, null);
    }
    /** 保留原十参数构造方式，嵌入式调用默认拥有独立且未请求停止的信号。 */
    public AgentRunRequest(UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
                           PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
                           List<SkillVersionView> skills, Map<UUID, List<SkillDependencyResolution>> skillDependencies) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills,
                skillDependencies, new com.cmagent.core.runtime.RunCancellation());
    }
    /** 保留既有七参数单轮调用方式。 */
    public AgentRunRequest(
            UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools
    ) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, null, List.of(), Map.of());
    }

    /** 保留既有八参数会话调用方式。 */
    public AgentRunRequest(
            UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId
    ) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, List.of(), Map.of());
    }

    /** 保留既有九参数技能调用方式，并默认没有逻辑依赖。 */
    public AgentRunRequest(
            UUID runId, UUID tenantId, AgentDefinition agent, ModelConfig modelConfig,
            PrincipalRef principal, String input, List<ToolDefinition> tools, UUID conversationId,
            List<SkillVersionView> skills
    ) {
        this(runId, tenantId, agent, modelConfig, principal, input, tools, conversationId, skills, Map.of());
    }

    /**
     * 校验运行请求的租户、主体、模型绑定、工具以及技能依赖边界。
     *
     * <p>tenantId 只能由可信运行编排传入；任何跨租户对象都在进入可替换 Runtime 前拒绝。
     * 依赖映射已在服务端预检阶段解析，本构造器只冻结结果，不授予额外工具权限。</p>
     */
    public AgentRunRequest {
        Objects.requireNonNull(cancellation, "cancellation 不能为空");
        Objects.requireNonNull(runId, "runId 不能为空");
        Objects.requireNonNull(tenantId, "tenantId 不能为空");
        if (agent == null && projectContext == null) {
            throw new IllegalArgumentException("没有 Agent 的运行必须绑定可信项目上下文");
        }
        if (credentialFingerprint != null && (agent != null || !credentialFingerprint.matches("[0-9a-f]{64}"))) {
            throw new IllegalArgumentException("项目模型凭据版本格式无效");
        }
        if (agent != null) Objects.requireNonNull(agent.modelProviderId(), "Agent 模型配置 ID 不能为空");
        if (executionProfile == null) executionProfile = RuntimeExecutionProfile.fromAgent(agent);
        if (agent != null && !executionProfile.equals(RuntimeExecutionProfile.fromAgent(agent))) {
            throw new IllegalArgumentException("运行参数与 Agent 定义不一致");
        }
        Objects.requireNonNull(modelConfig, "modelConfig 不能为空");
        Objects.requireNonNull(principal, "principal 不能为空");
        Objects.requireNonNull(input, "input 不能为空");
        if (workspaceContext != null && (!tenantId.equals(workspaceContext.tenantId())
                || agent == null || !agent.id().equals(workspaceContext.agentId()) || !runId.equals(workspaceContext.runId())
                || !principal.principalId().equals(workspaceContext.principalId()))) {
            throw new IllegalArgumentException("参考快照不属于当前可信运行主体或 Agent");
        }
        tools = List.copyOf(Objects.requireNonNull(tools, "tools 不能为空"));
        if (projectModelDisclosure != null && (projectContext == null || projectContext.binding() == null)) {
            throw new IllegalArgumentException("模型发送授权只适用于当前本机项目运行");
        }
        if (projectContext != null) {
            ProjectBinding fixed = projectContext.sourceBinding();
            // 带固定 Agent 的项目运行允许叠加显式绑定的只读参考快照（不授予额外工具权限，仍由 workspaceContext 自身校验租户/主体/Agent/Run 一致性）；
            // 无 Agent 原生项目运行因前文已校验 workspaceContext != null 时必须 agent != null，自然继续保持互斥。
            if (!tenantId.equals(fixed.tenantId()) || !runId.equals(fixed.runId())
                    || !Objects.equals(agent == null ? null : agent.id(), fixed.agentId()) || !Objects.equals(conversationId, fixed.conversationId())
                    || !principal.principalId().equals(fixed.ownerId())
                    || !tools.stream().map(ToolDefinition::id).collect(java.util.stream.Collectors.toSet())
                        .containsAll(projectContext.protectedToolIds()))
                throw new IllegalArgumentException("项目上下文不属于当前可信运行或包含未授权工具");
        }
        if (localClientAuthorization != null) {
            var authorization = localClientAuthorization;
            // 授权只能绑定本次已由可信运行编排创建的会话和运行，不能通过客户端请求体注入。
            if (!tenantId.equals(authorization.tenantId())
                    || !principal.principalId().equals(authorization.principalId())
                    || !runId.equals(authorization.runId())
                    || agent == null || !agent.id().equals(authorization.agentId())
                    || !authorization.conversationId().equals(conversationId)
                    || projectContext != null || workspaceContext != null) {
                throw new IllegalArgumentException("本机客户端授权不属于当前运行或范围互斥");
            }
        }
        skills = List.copyOf(Objects.requireNonNull(skills, "skills 不能为空"));
        skillDependencies = freezeDependencies(skillDependencies);
        // 项目运行暂不继承 Agent 技能；技能网关依赖独立的 Agent 授权上下文。
        if (agent == null && (!skills.isEmpty() || !skillDependencies.isEmpty())) {
            throw new IllegalArgumentException("项目运行不能加载 Agent 技能");
        }
        if (agent != null && !tenantId.equals(agent.tenantId())) {
            throw new IllegalArgumentException("Agent 不属于当前租户");
        }
        if (!tenantId.equals(modelConfig.tenantId())) {
            throw new IllegalArgumentException("模型配置不属于当前租户");
        }
        UUID modelConfigId = Objects.requireNonNull(modelConfig.id(), "模型配置 ID 不能为空");
        if (!executionProfile.modelConfigId().equals(modelConfigId)) {
            throw new IllegalArgumentException(agent == null ? "模型配置与运行参数不一致" : "模型配置与 Agent 绑定不一致");
        }
        if (!tenantId.equals(principal.tenantId())) {
            throw new IllegalArgumentException("调用主体不属于当前租户");
        }
        if (tools.stream().anyMatch(tool -> !tenantId.equals(tool.tenantId()))) {
            throw new IllegalArgumentException("工具不属于当前租户");
        }
        Set<String> skillNames = new HashSet<>();
        Set<UUID> skillIds = new HashSet<>();
        for (SkillVersionView skill : skills) {
            if (!tenantId.equals(skill.definition().tenantId())) {
                throw new IllegalArgumentException("技能版本不属于当前租户");
            }
            if (!skillNames.add(skill.definition().name())) {
                throw new IllegalArgumentException("运行技能名称不能重复");
            }
            skillIds.add(skill.definition().id());
        }
        if (!skillIds.containsAll(skillDependencies.keySet())) {
            throw new IllegalArgumentException("技能依赖解析包含未加载技能");
        }
    }

    /** @return 当前运行绑定的 Agent 标识 */
    public UUID agentId() {
        return agent == null ? null : agent.id();
    }

    private static Map<UUID, List<SkillDependencyResolution>> freezeDependencies(
            Map<UUID, List<SkillDependencyResolution>> source
    ) {
        Objects.requireNonNull(source, "skillDependencies 不能为空");
        Map<UUID, List<SkillDependencyResolution>> copy = new LinkedHashMap<>();
        source.forEach((skillId, dependencies) -> copy.put(
                Objects.requireNonNull(skillId, "依赖解析技能标识不能为空"),
                List.copyOf(Objects.requireNonNull(dependencies, "依赖解析集合不能为空"))));
        return Map.copyOf(copy);
    }
}
