package com.cmagent.core.repository;

import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunKind;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunStatus;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 定义 Agent 运行记录的创建、终态更新、查询和游标分页契约。
 */
public interface RunRepository {
    /**
     * 按可信项目绑定读取原生项目运行；调用方仍需检查权限、项目状态及运行用途。
     *
     * @param tenantId 已认证租户
     * @param ownerId 已认证主体
     * @param sourceKind 项目来源
     * @param projectId 项目标识
     * @param runId 运行标识
     * @return 来源和所有者匹配时返回运行，否则为空
     */
    default Optional<RunRecord> findProjectRun(UUID tenantId, String ownerId,
            com.cmagent.core.domain.ChatSourceKind sourceKind, UUID projectId, UUID runId) {
        throw new UnsupportedOperationException("当前运行仓储不支持项目来源");
    }
    /** 冷启动只描述执行结果未知，不声称已停止原进程或撤销原文件副作用。 */
    String INTERRUPTED_FAILURE_MESSAGE = "执行器已重建，原执行结果无法确认，请核对本机操作";
    /** 设备项目恢复已确认新代次，但旧外部任务只被隔离而未证明成功。 */
    String CLIENT_PROJECT_RECOVERY_FAILURE_MESSAGE = "设备项目原执行实例已失联，外部任务已隔离；请核对设备命令和文件变更";
    /**
     * 项目冷启动专用CAS，不能使用complete的CANCELLING转CANCELLED语义冒充确认停止。
     * @param snapshot 来自可信仓储的NORMAL/协议4、RUNNING或CANCELLING快照
     * @param finishedAt 服务端收口时间，以持久开始时间为下界
     * @return 完整tenant/agent/精确owner/kind/status/startedAt仍一致时标记FAILED，否则false
     */
    default boolean failInterrupted(RunRecord snapshot, Instant finishedAt) {
        throw new UnsupportedOperationException("当前运行仓储未实现失联执行CAS");
    }
    /**
     * 设备确认恢复代次后收口协议 5 Run，不修改设备任务或命令的 UNKNOWN 状态。
     *
     * @param snapshot 可信仓储读取且仍活动的协议 5 Run
     * @param finishedAt 服务端收口时间
     * @return tenant、agent、owner、origin、protocol、status、startedAt 仍一致时 true
     */
    default boolean failClientProjectRecovered(RunRecord snapshot, Instant finishedAt) {
        throw new UnsupportedOperationException("当前运行仓储未实现设备项目恢复收口");
    }
    /** @return 是否实现首次原子来源见证；旧嵌入仓储不得仅声明支持却忽略协议 */
    default boolean supportsWorkspaceProtocol(){return false;}
    /**
     * 内部安全见证：项目绑定及已知派生关联不随来源头降级而消失；调用方仍必须完成项目授权。
     * 不得通过 HTTP 暴露此结果；没有本机项目能力的旧实现默认返回 false。
     * @param tenantId 可信租户
     * @param agentId 已核实的当前资源 Agent；原生项目来源为空，不能视作忽略身份
     * @param runId 当前运行标识
     * @return 是否有持久项目来源证据，不表示当前主体拥有读取或执行权限
     */
    default boolean hasLocalProjectSource(UUID tenantId, UUID agentId, UUID runId) { return false; }
    /** 已配对设备项目Run来源见证；不能经普通运行列表旁路。 */
    default boolean hasClientProjectSource(UUID tenantId, UUID agentId, UUID runId) { return false; }
    /** 使用原发起人和等待态快照原子恢复 RUNNING；停止先赢得竞争时返回 false，不能重放原 Run。 */
    default boolean resumeWaitingApproval(RunRecord snapshot) {
        throw new UnsupportedOperationException("当前仓储不支持原子审批恢复");
    }
    /**
     * 使用可信仓储快照原子登记停止；归属、主体和状态变化时返回 false，不覆盖已完成结果。
     * 旧仓储默认明确拒绝，避免读写分离伪装成原子停止。
     */
    default boolean requestCancellation(RunRecord snapshot) {
        throw new UnsupportedOperationException("当前仓储不支持停止");
    }

    /**
     * 仅在可信租户、Agent、Run、发起人匹配且仍为 WAITING_APPROVAL 时原子收口为 DENIED。
     * 未命中返回 false，禁止随后删除检查点；不会覆盖已恢复的 RUNNING 或终态。
     */
    boolean expireWaitingApproval(RunRecord snapshot, Instant finishedAt);
    /**
     * 仅在 {@code run.tenantId()} 与 {@code tenantId} 一致时保存运行记录。
     *
     * <p>该判等是写入租户边界的唯一闸门：领域对象中的租户字段不可信时（例如反序列化自外部），
     * 实现必须拒绝保存而不是静默改写。</p>
     *
     * @param tenantId 当前租户标识
     * @param run 当前运行记录
     */
    RunRecord save(UUID tenantId, RunRecord run);

    /**
     * 首次插入运行时原子固定工作区协议，后续状态转换不能改变该见证；不能由HTTP指定。
     * @param tenantId 可信租户
     * @param run 服务端新运行
     * @param protocol 0为旧目录/无资料，3为IMPORTED不可降级协议
     * @return 已保存运行；旧嵌入实现只兼容0，不能静默保存3
     */
    default RunRecord saveWithWorkspaceProtocol(UUID tenantId, RunRecord run, int protocol) {
        if (protocol != 0) throw new UnsupportedOperationException("当前仓储未实现导入运行来源见证");
        return save(tenantId, run);
    }

    /** @return 可信Run的持久协议；不存在必须抛出，不能把丢失记录当作旧协议0 */
    default int workspaceProtocol(UUID tenantId, UUID agentId, UUID runId) {
        findByTenantAndAgentAndId(tenantId, agentId, runId).orElseThrow(() -> new java.util.NoSuchElementException("运行不存在"));
        return 0;
    }

    /**
     * 在选择行丢失时仍用messages→Run来源见证保护派生会话，旧三态不增加owner限制。
     * @param conversation 可信会话记录
     * @param principalId 认证主体
     * @return 所有关联IMPORTED运行及原会话创建者是否均匹配当前主体
     */
    default boolean visibleConversationFromWorkspace(com.cmagent.core.domain.Conversation conversation, String principalId) {
        throw new UnsupportedOperationException("当前仓储未实现导入派生会话见证过滤");
    }

    /** 将 RUNNING 运行原子转换为 WAITING_APPROVAL。 */
    RunRecord waitForApproval(UUID tenantId, UUID runId);

    /**
     * 将当前租户内处于非终态的运行记录收口为终态。
     *
     * <p>只有 RUNNING、WAITING_APPROVAL 或 CANCELLING 记录允许完成，防止已终态记录被重复收口或改写历史；
     * 运行不存在、不属于该租户或已终态时的行为由实现定义并有测试覆盖。</p>
     *
     * @param tenantId 当前租户标识
     * @param runId 目标运行标识
     * @param status 目标运行状态
     * @param output 模型或工具输出
     * @param errorMessage 已控制敏感信息的错误说明
     * @param finishedAt 流程完成时间
     */
    RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt
    );

    /**
     * 将当前租户内处于非终态的运行记录收口为终态，并持久化可选的模型 Token 用量统计。
     *
     * <p>默认实现委托给 6 参数 {@link #complete(UUID, UUID, RunStatus, String, String, Instant)} 以保持旧嵌入式仓储兼容；
     * 生产 JDBC 和内存仓储覆盖本方法以保存 Token 指标。</p>
     *
     * @param tenantId 当前租户标识
     * @param runId 目标运行标识
     * @param status 目标运行状态
     * @param output 模型或工具输出
     * @param errorMessage 已控制敏感信息的错误说明
     * @param finishedAt 流程完成时间
     * @param promptTokens 累计输入 Token 数，可为空
     * @param completionTokens 累计输出 Token 数，可为空
     * @param totalTokens 累计总 Token 数，可为空
     * @return 更新后的运行记录
     */
    default RunRecord complete(
            UUID tenantId,
            UUID runId,
            RunStatus status,
            String output,
            String errorMessage,
            Instant finishedAt,
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens
    ) {
        return complete(tenantId, runId, status, output, errorMessage, finishedAt);
    }

    /**
     * 按租户、Agent 和运行标识查询唯一运行记录。
     *
     * @param tenantId 当前租户标识
     * @param agentId 目标 Agent 标识
     * @param runId 目标运行标识
     * @return 命中时返回运行记录；跨租户或不存在的查询一律返回空，不泄露资源存在性
     */
    Optional<RunRecord> findByTenantAndAgentAndId(UUID tenantId, UUID agentId, UUID runId);

    /**
     * 使用可信租户定位候选 Run，保留该轮实际执行的 Agent。调用方还需复核原会话和来源权限。
     *
     * @param tenantId 已认证租户
     * @param runId 先通过会话关联定位的运行标识
     * @return 当前租户内的候选运行，缺失或不匹配时为空
     */
    default Optional<RunRecord> findByTenantAndId(UUID tenantId, UUID runId) { return Optional.empty(); }

    /**
     * 为刚创建的正式 Run 固定执行范围。调用方必须在 Run、项目见证和设备授权的共同短事务中写入。
     * 范围由服务端验证后决定，既有运行或已有范围不能被更新。
     *
     * @param tenantId 认证租户
     * @param runId 同一事务创建的 Run
     * @param scope 本轮所用执行范围
     */
    default void fixConversationExecutionScope(UUID tenantId, UUID runId,
            com.cmagent.core.domain.ConversationExecutionScope scope) {
        throw new UnsupportedOperationException("当前仓储不支持按轮固定执行范围");
    }

    /**
     * 读取不可变执行范围；空结果只代表旧入口没有显式选择。
     *
     * @param tenantId 认证租户
     * @param runId 已核验归属的运行标识
     * @return 本轮固定范围
     */
    default Optional<com.cmagent.core.domain.ConversationExecutionScope> conversationExecutionScope(UUID tenantId, UUID runId) {
        return Optional.empty();
    }

    /**
     * 按 {@code startedAt DESC, id DESC} 排序，使用已验证的游标请求列出运行记录。
     * 实现必须只返回复合游标 {@code (startedAt, id)} 严格之前的记录。
     *
     * <p>排序和判等语义须与 {@link #keysetOrder()}、{@link #compareIdsByDatabaseOrder(UUID, UUID)}
     * 保持一致，使内存分页测试与数据库 keyset 查询行为相同。</p>
     *
     * @param tenantId 当前租户标识
     * @param agentId 目标 Agent 标识
     * @param pageRequest 游标位置和页面容量
     * @return 按游标排序的当前页运行记录
     */
    List<RunRecord> listByTenantAndAgent(UUID tenantId, UUID agentId, RunPageRequest pageRequest);

    /**
     * 在租户与 Agent 边界内按筛选条件和复合游标分页列出运行记录。
     *
     * @param tenantId 当前可信租户标识
     * @param agentId 目标 Agent 标识
     * @param pageRequest 复合游标和容量
     * @param filter 可选筛选条件；为空时与无筛选分页等价
     * @return 符合条件的当前页运行记录
     */
    default List<RunRecord> listByTenantAndAgent(
            UUID tenantId,
            UUID agentId,
            RunPageRequest pageRequest,
            RunQueryFilter filter
    ) {
        if (filter == null || filter.isEmpty()) {
            return listByTenantAndAgent(tenantId, agentId, pageRequest);
        }
        throw new UnsupportedOperationException("当前运行仓储不支持条件筛选");
    }

    /**
     * 在游标/LIMIT之前过滤IMPORTED固定来源及其派生会话的其他owner，原三态保持原权限。
     * principalId只能来自认证上下文；旧仓储不允许通过截断后过滤伪装支持。
     * @return 当前主体可见的NORMAL运行页
     */
    default List<RunRecord> listVisible(UUID tenantId, UUID agentId, String principalId, RunPageRequest pageRequest) {
        throw new UnsupportedOperationException("当前仓储未实现导入运行可见分页");
    }

    /**
     * 在可见性过滤和游标截断之前叠加运行状态、关键词及时间筛选条件。
     *
     * @param tenantId 当前可信租户标识
     * @param agentId 目标 Agent 标识
     * @param principalId 当前可信主体标识
     * @param pageRequest 复合游标和容量
     * @param filter 可选筛选条件；为空时等价于无筛选可见分页
     * @return 符合条件且当前主体可见的运行页
     */
    default List<RunRecord> listVisible(
            UUID tenantId,
            UUID agentId,
            String principalId,
            RunPageRequest pageRequest,
            RunQueryFilter filter
    ) {
        if (filter == null || filter.isEmpty()) {
            return listVisible(tenantId, agentId, principalId, pageRequest);
        }
        throw new UnsupportedOperationException("当前运行仓储不支持带条件筛选的可见分页");
    }

    /** 按指定运行类型分页查询；试运行只能通过显式类型入口读取。 */
    default List<RunRecord> listByTenantAndAgentAndKind(
            UUID tenantId,
            UUID agentId,
            RunKind kind,
            RunPageRequest pageRequest
    ) {
        Objects.requireNonNull(kind, "kind 不能为空");
        return listByTenantAndAgent(tenantId, agentId, pageRequest).stream()
                .filter(run -> run.kind() == kind)
                .toList();
    }

    /**
     * 构造与数据库游标查询一致的运行记录倒序比较器。
     *
     * @return 先按开始时间、再按标识倒序排列的比较器
     */
    static Comparator<RunRecord> keysetOrder() {
        return Comparator.comparing(RunRecord::startedAt)
                .reversed()
                .thenComparing(RunRecord::id, (left, right) -> compareIdsByDatabaseOrder(right, left));
    }

    /**
     * 按数据库存储的规范化小写字符串表示比较 UUID，与 {@code runs.id CHAR(36)} 列的排序一致。
     *
     * <p>数据库按字符串而非 UUID 数值序排序，若在内存中用 {@code UUID.compareTo} 会产生
     * 与 SQL 查询不一致的分页顺序；内存分页工具必须复用该方法。</p>
     *
     * @param left 参与比较的左侧值
     * @param right 参与比较的右侧值
     * @return 按字符串序比较的结果
     */
    static int compareIdsByDatabaseOrder(UUID left, UUID right) {
        return left.toString().compareTo(right.toString());
    }

    /**
     * 判断运行记录是否严格位于给定复合游标之后的下一页范围内。
     *
     * @param run 当前运行记录
     * @param pageRequest 游标位置和页面容量
     * @return 记录应进入下一页时返回 {@code true}
     */
    static boolean isStrictlyBeforeCursor(RunRecord run, RunPageRequest pageRequest) {
        Objects.requireNonNull(run, "run 不能为空");
        Objects.requireNonNull(pageRequest, "pageRequest 不能为空");
        if (pageRequest.beforeStartedAt() == null) {
            return true;
        }
        int startedAtComparison = run.startedAt().compareTo(pageRequest.beforeStartedAt());
        return startedAtComparison < 0
                || (startedAtComparison == 0 && compareIdsByDatabaseOrder(run.id(), pageRequest.beforeId()) < 0);
    }
}
