package com.cmagent.server.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 平台系统配置页面使用的不可变视图模型与命令模型集合。
 *
 * <p>所有视图字段仅包含受控运行策略与脱敏后的部署就绪状态，严禁承载密钥、密码、
 * 完整 JDBC URL 或宿主机绝对路径。</p>
 */
public final class PlatformSettingsModels {

    private PlatformSettingsModels() {
    }

    /**
     * 平台配置项的值类型，用于前后端统一渲染控件与执行严格反序列化校验。
     */
    public enum SettingValueType {
        /** 布尔开关（{@code true} / {@code false}）。 */
        BOOLEAN,
        /** 有界整数配置（如次数、文件数或字节上限）。 */
        INTEGER,
        /** 有界长整型配置（如计数类大整数配额）。 */
        LONG,
        /** 以字节为底层精确值、界面支持 B/KB/MB（1024 进制）换算编辑的大小配置。 */
        DATA_SIZE_BYTES,
        /** 以毫秒为单位表达的时长配置。 */
        DURATION_MILLIS,
        /** 以秒为单位表达的时长配置。 */
        DURATION_SECONDS,
        /** 以分钟为单位表达的时长配置。 */
        DURATION_MINUTES,
        /** 以小时为单位表达的时长配置。 */
        DURATION_HOURS,
        /** 以天为单位表达的时长配置。 */
        DURATION_DAYS,
        /** 规范化去重后的字符串列表（如主机白名单、Origin 白名单或扩展名列表）。 */
        STRING_LIST,
        /** 仅用于展示的脱敏只读诊断摘要文本。 */
        READONLY_TEXT
    }

    /**
     * 配置项在一期页面中的治理与生效分类。
     */
    public enum SettingApplyMode {
        /** 白名单内支持在线修改与恢复部署默认值的即时热生效配置。 */
        HOT,
        /** 依赖启动期装配或需修改部署配置后重启生效的只读诊断项。 */
        READONLY_DEPLOY,
        /** 涉及根密钥、凭据或宿主机绝对路径/可执行文件的安全红线只读项。 */
        READONLY_SECRET
    }

    /**
     * 系统配置页面的分组导航元数据。
     *
     * @param id 稳定分组标识（如 {@code runtime}、{@code outbound}、{@code security}）
     * @param name 分组中文展示名称
     * @param description 分组职责与生效边界中文说明
     */
    public record CategoryView(
            String id,
            String name,
            String description
    ) {
    }

    /**
     * 单个平台配置项或脱敏诊断项的完整只读视图。
     *
     * @param key 规范配置键或诊断分组键
     * @param category 所属分组标识，对应 {@link CategoryView#id()}
     * @param label 面向运维人员的中文名称
     * @param description 作用说明与边界提示
     * @param valueType 值类型枚举
     * @param applyMode 一期治理与生效级别
     * @param editable 当前会话与环境下是否允许在线编辑（已综合权限、模块装配态与严格 Profile 门禁）
     * @param lockedByProfile 是否因当前严格生产 Profile 安全门禁被强制锁定
     * @param lockReason 当不可编辑或被锁定时呈现的明确中文原因，可编辑时为空字符串
     * @param unit 数值或时长单位中文标签（如 {@code 秒}、{@code 字节}），无单位时为空字符串
     * @param minValue 数值或时长类配置允许的最小值，非数值类为 {@code null}
     * @param maxValue 数值或时长类配置允许的最大值，非数值类为 {@code null}
     * @param constraintText 面向页面展示的约束摘要说明
     * @param baselineValue 部署基线值（仅热生效项提供，只读项与当前值一致）
     * @param effectiveValue 当前实际生效值或脱敏诊断摘要
     * @param overridden 当前是否存在数据库/内存热覆盖（且不同于部署基线）
     * @param updatedBy 该覆盖项最近一次修改人；未覆盖时为 {@code null}
     * @param updatedAt 该覆盖项最近一次修改时间；未覆盖时为 {@code null}
     */
    public record SettingItemView(
            String key,
            String category,
            String label,
            String description,
            SettingValueType valueType,
            SettingApplyMode applyMode,
            boolean editable,
            boolean lockedByProfile,
            String lockReason,
            String unit,
            Long minValue,
            Long maxValue,
            String constraintText,
            Object baselineValue,
            Object effectiveValue,
            boolean overridden,
            String updatedBy,
            Instant updatedAt
    ) {
    }

    /**
     * 全数据集执行策略的只读排空状态诊断视图。
     *
     * @param currentMode 当前持久化的执行策略（{@code react} 或 {@code harness}）
     * @param configuredMode 当前实例启动配置声明的执行策略
     * @param available 是否成功读取到权威排空聚合计数
     * @param drained 当前是否满足排空条件（计数可用且三项均为 0）
     * @param nonTerminalRuns 当前非终态运行聚合数量，不可用时为 {@code -1}
     * @param nonTerminalTrials 当前非终态技能试运行聚合数量，不可用时为 {@code -1}
     * @param checkpoints 当前未清理运行时加密检查点数量，不可用时为 {@code -1}
     */
    public record ExecutionModeDiagnosticView(
            String currentMode,
            String configuredMode,
            boolean available,
            boolean drained,
            long nonTerminalRuns,
            long nonTerminalTrials,
            long checkpoints
    ) {
    }

    /**
     * 平台核心安全密钥就绪汇总视图（不含任何密钥原文或长度细节）。
     *
     * @param readyCount 已就绪的核心密钥数量
     * @param totalCount 核心密钥检查总数
     * @param strictAuditEnabled 严格审计链路是否处于强制保护状态
     */
    public record SecurityReadinessView(
            int readyCount,
            int totalCount,
            boolean strictAuditEnabled
    ) {
    }

    /**
     * {@code GET /api/system-settings} 与 {@code PUT /api/system-settings} 返回的完整平台配置响应视图。
     *
     * @param version 当前全局乐观锁版本号
     * @param activeProfiles 当前激活的 Spring Profile 列表
     * @param strictProfile 当前是否处于严格生产安全门禁（{@code prod}/{@code production}/{@code supabase}）
     * @param persistenceMode 当前持久化模式（{@code JDBC} 或 {@code MEMORY}）
     * @param persistenceSummary 脱敏后的持久化摘要说明（不含密码与完整 JDBC URL）
     * @param writable 当前认证主体是否具备 {@code settings:write} 权限
     * @param overriddenCount 当前生效的在线覆盖项总数
     * @param hotEditableCount 当前运行环境下允许在线热修改的白名单配置项总数
     * @param updatedBy 最近一次配置变更的操作主体
     * @param updatedAt 最近一次配置变更的服务端 UTC 时间
     * @param executionMode 执行策略排空只读诊断视图
     * @param securityReadiness 核心安全密钥就绪汇总视图
     * @param categories 固定顺序的配置分组列表
     * @param items 全部热生效配置项与只读诊断项列表
     */
    public record PlatformSettingsView(
            long version,
            List<String> activeProfiles,
            boolean strictProfile,
            String persistenceMode,
            String persistenceSummary,
            boolean writable,
            int overriddenCount,
            int hotEditableCount,
            String updatedBy,
            Instant updatedAt,
            ExecutionModeDiagnosticView executionMode,
            SecurityReadinessView securityReadiness,
            List<CategoryView> categories,
            List<SettingItemView> items
    ) {
    }

    /**
     * 批量提交热生效系统配置更新与恢复部署默认值的命令对象。
     *
     * @param expectedVersion 调用方持有的条件乐观锁版本号
     * @param reason 必填的中文变更原因摘要，用于写入严格审计记录
     * @param updates 待写入或修改的热生效配置键值映射
     * @param resetKeys 待清除覆盖并恢复为部署基线默认值的配置键集合
     */
    public record UpdateCommand(
            long expectedVersion,
            String reason,
            Map<String, Object> updates,
            Set<String> resetKeys
    ) {
        public UpdateCommand {
            updates = updates == null ? Map.of() : Map.copyOf(updates);
            resetKeys = resetKeys == null ? Set.of() : Set.copyOf(resetKeys);
        }
    }
}
