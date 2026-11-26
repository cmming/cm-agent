package com.cmagent.core.repository;

import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationPageRequest;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 会话元数据的租户隔离存储契约。 */
public interface ConversationRepository {
    /**
     * 通过可信租户、主体与项目来源读取原生项目会话，并核对持久化绑定。
     *
     * @param tenantId 已认证租户
     * @param ownerId 已认证主体
     * @param sourceKind 已确定的项目来源
     * @param projectId 项目标识
     * @param conversationId 会话标识
     * @return 归属匹配时返回会话，资源缺失或不匹配时为空
     */
    default Optional<Conversation> findProjectConversation(UUID tenantId, String ownerId,
            com.cmagent.core.domain.ChatSourceKind sourceKind, UUID projectId, UUID conversationId) {
        throw new UnsupportedOperationException("当前会话仓储不支持项目来源");
    }
    /** @return 是否能原子保存并读取独立来源头见证；旧嵌入实现默认不声明支持导入来源 */
    default boolean supportsWorkspaceProtocol() { return false; }

    /**
     * 内部安全见证：即使来源头损坏降级，已绑定项目或派生自项目运行的会话也不能回退旧来源。
     * 仅供可信服务分流，不作为对外存在性接口；没有本机项目能力的旧实现默认无此见证。
     * @param tenantId 可信租户
     * @param agentId 已核实的当前资源 Agent；原生项目来源为空，不能视作忽略身份
     * @param conversationId 当前资源标识
     * @return 是否仍有持久项目来源证据；不代表当前主体已获项目访问权限
     */
    default boolean hasLocalProjectSource(UUID tenantId, UUID agentId, UUID conversationId) { return false; }

    /**
     * 已配对设备项目来源见证；用于头字段损坏时仍阻止回退普通会话列表。
     */
    default boolean hasClientProjectSource(UUID tenantId, UUID agentId, UUID conversationId) {
        return false;
    }

    /**
     * 首次保存会话时原子固定当前来源头见证，不能在保存后另补写而暴露旧默认来源窗口。
     * @param tenantId 可信认证租户
     * @param conversation 已完成认证与归属检查的新会话
     * @param protocol 0为旧三态，3为IMPORTED，不能来自客户端任意协议号
     * @return 已保存会话；旧实现仅兼容0，不得静默保存3
     */
    default Conversation saveWithWorkspaceProtocol(UUID tenantId, Conversation conversation, int protocol) {
        if (protocol != 0 && protocol != 3) throw new IllegalArgumentException("会话工作区协议不合法");
        if (protocol == 3) throw new UnsupportedOperationException("当前仓储未实现导入会话来源见证");
        return save(tenantId, conversation);
    }

    /**
     * @param tenantId 可信租户
     * @param agentId 已核实的Agent
     * @param conversationId 目标会话
     * @return 当前持久来源见证；旧实现只兼容存在会话的0，缺失必须抛出而不能伪装为旧来源
     */
    default int workspaceProtocol(UUID tenantId, UUID agentId, UUID conversationId) {
        findByTenantAndAgentAndId(tenantId, agentId, conversationId)
                .orElseThrow(() -> new java.util.NoSuchElementException("会话不存在"));
        return 0;
    }

    /**
     * 宿主必须在同一空会话控制锁、JDBC行锁及短事务内与绑定更新一起调用；本方法不清空消息或改写标题/时间。
     * @param tenantId 可信租户
     * @param agentId 已核实的Agent
     * @param conversationId 已校验为空且可改绑的会话
     * @param protocol 新当前来源头见证，只能为0或3
     */
    default void updateWorkspaceProtocol(UUID tenantId, UUID agentId, UUID conversationId, int protocol) {
        if (protocol != 0 && protocol != 3) throw new IllegalArgumentException("会话工作区协议不合法");
        if (protocol == 3) throw new UnsupportedOperationException("当前仓储未实现导入会话来源见证");
        findByTenantAndAgentAndId(tenantId, agentId, conversationId)
                .orElseThrow(() -> new java.util.NoSuchElementException("会话不存在"));
    }

    /**
     * 在调用方短事务内锁定会话，串行化首发与目录选择；JDBC 必须覆盖为行锁。
     * memory/旧嵌入实现由宿主会话锁保护，默认只核对归属。
     * @return 可信范围内的会话，越界或不存在为空
     */
    default Optional<Conversation> lock(UUID tenantId, UUID agentId, UUID conversationId) {
        return findByTenantAndAgentAndId(tenantId, agentId, conversationId);
    }
    /**
     * 按可信 Run 查找其会话；普通单轮 Run 返回空，不能跨租户匹配消息。
     * 旧嵌入实现保持兼容；Server 的 memory/JDBC 实现必须覆盖本方法以复核下载 owner。
     */
    default Optional<Conversation> findByRun(UUID tenantId, UUID runId) { return Optional.empty(); }

    /**
     * 定位跨轮换用 Agent 的会话。这里只限制可信租户，调用方必须复核会话的原始来源和访问权限。
     * 旧嵌入实现缺省不支持该入口。
     *
     * @param tenantId 已认证租户
     * @param conversationId 会话唯一标识
     * @return 当前租户内的候选会话，缺失或不匹配时为空
     */
    default Optional<Conversation> findByTenantAndId(UUID tenantId, UUID conversationId) { return Optional.empty(); }
    /**
     * 保存新会话。
     *
     * <p>实现必须验证参数 {@code tenantId} 与会话所属租户一致，不能允许调用方借由领域对象
     * 覆盖可信租户边界。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param conversation 待保存的会话
     * @return 已保存的会话
     */
    Conversation save(UUID tenantId, Conversation conversation);

    /**
     * 在租户和 Agent 双重边界内查询会话。
     *
     * <p>不存在、跨租户或属于其他 Agent 时均返回空，避免向上层泄露资源是否存在。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param agentId 会话应归属的 Agent 标识
     * @param conversationId 目标会话标识
     * @return 当前边界内的会话；不匹配时为空
     */
    Optional<Conversation> findByTenantAndAgentAndId(UUID tenantId, UUID agentId, UUID conversationId);

    /**
     * 按最后更新时间和会话标识倒序读取 Agent 的会话页。
     *
     * <p>实现必须将 {@code updatedAt + id} 视为稳定复合游标，避免同一时间戳下分页出现漏项或重复。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param agentId 目标 Agent 标识
     * @param pageRequest 游标和页容量
     * @return 当前页会话，顺序为 {@code updatedAt DESC, id DESC}
     */
    List<Conversation> listByTenantAndAgent(UUID tenantId, UUID agentId, ConversationPageRequest pageRequest);

    /**
     * 在游标排序及LIMIT前过滤IMPORTED的其他owner，原三态保持原权限；principalId须来自认证上下文。
     * 未实现的旧仓储明确拒绝，不能先截断分页再在页面隐藏私有会话。
     * @return 当前可信主体可见的一页会话
     */
    default List<Conversation> listVisible(UUID tenantId, UUID agentId, String principalId, ConversationPageRequest pageRequest) {
        throw new UnsupportedOperationException("当前仓储未实现导入会话可见分页");
    }

    /**
     * 跨 Agent 分页列出独立会话，项目及不可见导入必须在分页前排除。
     *
     * @param tenantId 可信租户
     * @param principalId 认证主体
     * @param pageRequest 稳定活动时间和会话编号组成的游标
     * @return 当前可见独立会话页
     */
    default List<Conversation> listStandalone(UUID tenantId, String principalId, ConversationPageRequest pageRequest) {
        throw new UnsupportedOperationException("当前仓储不支持跨 Agent 会话分页");
    }

    /**
     * 在当前主体可见的独立会话范围内按关键字检索标题或历史消息正文。
     *
     * <p>检索条件必须叠加在租户隔离、软删除排除、项目排除和导入资料主体隔离之后；
     * 不能跨租户或越权命中其他主体的私有导入会话消息。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param principalId 当前认证主体标识
     * @param query 已去除首尾空白的非空搜索关键词
     * @param limit 最大返回会话数（1 到 100）
     * @return 按最后更新时间倒序排列的匹配独立会话
     */
    default List<Conversation> searchStandalone(UUID tenantId, String principalId, String query, int limit) {
        throw new UnsupportedOperationException("当前仓储不支持跨会话关键字检索");
    }

    /**
     * 在可信租户边界内对会话执行软删除。
     *
     * <p>由于历史运行、消息、审批和项目操作对 {@code conversations} 存在非级联外键约束，
     * 软删除仅标记 {@code deleted_at} 而不物理抹除关联审计与运行轨迹；已软删除会话不得再被常规列表或读取接口返回。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param conversationId 待删除会话标识
     * @param deletedAt 删除时间
     * @return 成功标记删除时返回 {@code true}；会话不存在、跨租户或已删除时返回 {@code false}
     */
    default boolean softDelete(UUID tenantId, UUID conversationId, Instant deletedAt) {
        throw new UnsupportedOperationException("当前仓储不支持删除会话");
    }

    /**
     * 更新会话标题和最后活动时间。
     *
     * <p>该操作是消息追加或重命名的可观察副作用；实现必须保留会话的创建者、创建时间和 Agent 归属。</p>
     *
     * @param tenantId 当前可信租户标识
     * @param conversationId 目标会话标识
     * @param title 新标题
     * @param updatedAt 当前活动时间
     * @return 更新后的会话
     * @throws java.util.NoSuchElementException 会话不存在、已删除或不属于当前租户时抛出
     */
    Conversation touch(UUID tenantId, UUID conversationId, String title, Instant updatedAt);
}
