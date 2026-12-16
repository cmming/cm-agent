package com.cmagent.server.web;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.RunToolCall;
import com.cmagent.core.domain.SkillLoadStatus;
import com.cmagent.core.domain.SkillPreflightItemStatus;
import com.cmagent.core.domain.SkillPreflightScope;
import com.cmagent.core.domain.SkillPreflightStatus;
import com.cmagent.core.domain.SkillTrial;
import com.cmagent.core.domain.SkillTrialStatus;
import com.cmagent.server.runtime.RunPersistenceService;

import java.time.Instant;
import java.util.List;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 技能管理、绑定和运行读取接口的稳定响应对象集合。 */
public final class SkillResponses {
    private SkillResponses() {
    }

    /**
     * @param id 技能稳定标识
     * @param name 技能名称
     * @param description 当前版本描述
     * @param currentVersionId 当前版本标识
     * @param versionNo 当前版本号
     * @param enabled 是否启用
     * @param updatedAt 最近更新时间
     */
    public record Summary(UUID id, String name, String description, UUID currentVersionId,
                          UUID candidateVersionId, UUID publishedVersionId,
                          int versionNo, boolean enabled, Instant updatedAt) {
        /** 兼容旧调用方的当前版本摘要构造方式。 */
        public Summary(UUID id, String name, String description, UUID currentVersionId,
                       int versionNo, boolean enabled, Instant updatedAt) {
            this(id, name, description, currentVersionId, null, null, versionNo, enabled, updatedAt);
        }
    }

    /** 标识版本在发布治理中的状态。 */
    public enum VersionState {
        /** 当前候选版本，尚未正式发布。 */
        CANDIDATE,
        /** 当前正式发布版本。 */
        CURRENT_PUBLISHED,
        /** 曾正式发布但已被新版本替代。 */
        PREVIOUSLY_PUBLISHED,
        /** 从未形成正式发布事实的历史版本。 */
        UNPUBLISHED_HISTORY
    }

    /** 标识文本片段在两侧版本之间的变化。 */
    public enum DiffState {
        /** 仅新版本存在该资源。 */
        ADDED,
        /** 仅旧版本存在该资源。 */
        REMOVED,
        /** 两侧都存在但内容不同。 */
        CHANGED,
        /** 两侧内容一致。 */
        UNCHANGED
    }

    /**
     * @param versionId 版本标识
     * @param versionNo 技能内递增版本号
     * @param description 版本描述
     * @param sha256 版本规范摘要
     * @param createdBy 版本创建主体
     * @param createdAt 版本创建时间
     * @param state 发布治理状态
     */
    public record VersionSummary(UUID versionId, int versionNo, String description, String sha256,
                                 String createdBy, Instant createdAt, VersionState state) {
    }

    /**
     * @param state 文本变化状态
     * @param fromText 旧版本安全文本，缺失时为空
     * @param toText 新版本安全文本，缺失时为空
     */
    public record DiffPart(DiffState state, String fromText, String toText) {
        public DiffPart {
            fromText = fromText == null ? "" : fromText;
            toText = toText == null ? "" : toText;
        }
    }

    /**
     * @param path 规范化资源路径
     * @param state 资源变化状态
     * @param fromText 旧版本资源文本，缺失时为空
     * @param toText 新版本资源文本，缺失时为空
     */
    public record ResourceDiff(String path, DiffState state, String fromText, String toText) {
        public ResourceDiff {
            path = Objects.requireNonNull(path, "path 不能为空");
            Objects.requireNonNull(state, "state 不能为空");
            fromText = fromText == null ? "" : fromText;
            toText = toText == null ? "" : toText;
        }
    }

    /**
     * @param skillId 技能稳定标识
     * @param fromVersionId 差异左侧版本
     * @param toVersionId 差异右侧版本
     * @param instruction 指令正文差异
     * @param resources 资源差异，按规范化路径排序
     */
    public record VersionDiff(UUID skillId, UUID fromVersionId, UUID toVersionId,
                              DiffPart instruction, List<ResourceDiff> resources) {
        public VersionDiff {
            resources = List.copyOf(resources);
        }
    }

    /**
     * @param path 资源相对路径
     * @param mediaType 文本媒体类型
     * @param byteLength UTF-8 字节数
     */
    public record ResourceEntry(String path, String mediaType, int byteLength) {
    }

    /**
     * @param summary 当前版本摘要
     * @param metadata 只读元数据
     * @param content 技能指令正文
     * @param resources 文本资源目录
     * @param boundAgentCount 当前绑定 Agent 数量
     */
    public record Detail(Summary summary, Map<String, Object> metadata, String content,
                         List<ResourceEntry> resources, long boundAgentCount) {
        public Detail {
            // 元数据领域契约允许显式 null；Map.copyOf 会误拒绝该合法值，因此保留顺序后冻结。
            metadata = Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
            resources = List.copyOf(resources);
        }
    }

    /**
     * @param skillId 技能稳定标识
     * @param versionId 固定版本标识
     * @param path 资源相对路径；{@code SKILL.md} 表示指令正文
     * @param mediaType 文本媒体类型
     * @param content 文本正文
     */
    public record Resource(UUID skillId, UUID versionId, String path, String mediaType, String content) {
    }

    /**
     * @param bindingId 绑定标识
     * @param skillId 技能稳定标识
     * @param name 技能名称
     * @param description 当前版本描述
     * @param versionNo 当前版本号
     * @param enabled 是否启用
     * @param mode 新建运行解析正式版本的策略
     * @param pinnedVersionId 固定策略选择的已发布版本；跟随发布时为空
     * @param revision 绑定策略的乐观锁修订
     */
    public record Binding(UUID bindingId, UUID skillId, String name, String description,
                          int versionNo, boolean enabled, String mode, UUID pinnedVersionId, long revision) {
    }

    /**
     * @param enabled 技能写入功能是否开启
     * @param allowedExtensions 允许的文本资源扩展名
     * @param maxZipBytes ZIP 字节上限
     * @param maxExpandedBytes 解压文本总字节上限
     * @param maxFiles 普通文件数量上限
     * @param maxInstructionBytes 指令正文字节上限
     * @param maxResourceBytes 单资源字节上限
     * @param maxPathLength 资源路径字符上限
     * @param maxBoundSkills 单 Agent 绑定数量上限
     * @param sandboxEnabled 是否开放受治理脚本执行
     * @param scriptLanguages 沙箱支持的脚本语言；关闭时为空
     * @param sandboxTimeoutSeconds 容器启动与执行时间上限
     * @param sandboxMaxInputBytes 脚本 stdin 字节上限
     * @param sandboxMaxOutputBytes 脚本原始输出字节上限
     * @param artifacts 文件收集的真实部署策略，不含根目录或密钥
     * @param codexImport 本机 Codex 技能目录只读导入能力投影，不含宿主机绝对路径
     */
    public record Capabilities(boolean enabled, List<String> allowedExtensions, int maxZipBytes,
                               int maxExpandedBytes, int maxFiles, int maxInstructionBytes,
                               int maxResourceBytes, int maxPathLength, int maxBoundSkills,
                               boolean sandboxEnabled, List<String> scriptLanguages, long sandboxTimeoutSeconds,
                               int sandboxMaxInputBytes, int sandboxMaxOutputBytes, ArtifactCapabilities artifacts,
                               CodexImportCapabilities codexImport) {
        public Capabilities {
            allowedExtensions = List.copyOf(allowedExtensions);
            scriptLanguages = List.copyOf(scriptLanguages);
            codexImport = codexImport == null
                    ? new CodexImportCapabilities(false, "当前服务端未开启从本机 Codex 目录读取技能", "~/.codex/skills")
                    : codexImport;
        }
    }

    /**
     * 一条逻辑依赖在当前租户的映射与预检状态。
     *
     * <p>响应只包含工具标识和管理员可读说明，不返回工具端点、HTTP 请求头或授权内部字段。</p>
     *
     * @param logicalKey 技能版本声明的逻辑工具键
     * @param required 是否为阻断性必需依赖
     * @param description 技能包提供的依赖用途说明
     * @param mappedToolId 已映射的工具标识；未映射时为空
     * @param status 最近一次预检状态；没有历史结果时为空
     * @param errorCode 未就绪时的稳定错误码
     * @param message 已脱敏的中文结果说明
     */
    public record DependencyEntry(String logicalKey, boolean required, String description,
                                  UUID mappedToolId, SkillPreflightItemStatus status,
                                  ApiErrorCode errorCode, String message) {
        public DependencyEntry {
            description = description == null ? "" : description;
            message = message == null ? "" : message;
        }
    }

    /**
     * 技能级依赖映射集合及其权威修订。
     *
     * @param skillId 技能稳定标识
     * @param revision 技能级映射修订，随任一映射变化单调递增
     * @param items 依赖明细，按技能声明的稳定顺序排列
     */
    public record DependencyView(UUID skillId, long revision, List<DependencyEntry> items) {
        public DependencyView {
            items = List.copyOf(items);
        }
    }

    /**
     * @param id 预检标识
     * @param skillId 目标技能
     * @param versionId 目标不可变版本
     * @param mappingRevision 预检采用的技能级映射修订
     * @param scope 预检场景
     * @param agentId 发布或结构预检为空，单 Agent 预检为目标 Agent
     * @param status 汇总状态
     * @param createdAt 预检完成时间
     */
    public record PreflightSummary(UUID id, UUID skillId, UUID versionId, long mappingRevision,
                                   SkillPreflightScope scope, UUID agentId,
                                   SkillPreflightStatus status, Instant createdAt) {
    }

    /**
     * @param checkId 所属预检标识
     * @param agentId 受检 Agent；纯结构检查为空
     * @param logicalKey 逻辑依赖键
     * @param required 是否为必需依赖
     * @param toolId 已解析的租户工具；未映射时为空
     * @param status 明细状态
     * @param errorCode 未就绪时的稳定错误码
     * @param message 已脱敏的中文说明
     * @param errorId 需要后台定位时的关联编号
     */
    public record PreflightItemView(UUID checkId, UUID agentId, String logicalKey, boolean required,
                                    UUID toolId, SkillPreflightItemStatus status,
                                    ApiErrorCode errorCode, String message, String errorId) {
    }

    /**
     * 一次依赖预检的完整结果。
     *
     * @param check 预检汇总
     * @param items 预检明细，按依赖声明顺序和受检 Agent 排列
     */
    public record PreflightView(PreflightSummary check, List<PreflightItemView> items) {
        public PreflightView {
            items = List.copyOf(items);
        }
    }

    /**
     * @param id 读取记录标识
     * @param skillId 技能标识，无法解析时为空
     * @param name 稳定技能名称，无法解析时为空
     * @param versionId 固定版本标识，无法解析时为空
     * @param versionNo 历史版本号，无法解析时为空
     * @param path 请求路径
     * @param status 读取结果
     * @param deliveredBytes 实际交付字节数
     * @param durationMillis 耗时毫秒数
     * @param errorCode 失败错误码
     * @param errorId 失败关联编号
     * @param createdAt 记录时间
     */
    public record Load(UUID id, UUID skillId, String name, UUID versionId, Integer versionNo,
                       String path, SkillLoadStatus status, int deliveredBytes, long durationMillis,
                       ApiErrorCode errorCode, String errorId, Instant createdAt) {
    }

    /**
     * 指定版本 TEST Run 的公开状态；不返回原始模型输入、工具参数或会话数据。
     *
     * @param runId TEST Run 标识，可用于刷新后恢复查询
     * @param skillId 临时注入的技能
     * @param versionId 临时注入的不可变版本
     * @param agentId 实际执行的 Agent
     * @param mappingRevision 试运行固定的依赖映射修订
     * @param status 试运行状态
     * @param qualifiesRelease 是否可作为当前候选发布依据
     * @param createdAt 创建时间
     * @param updatedAt 最近状态时间
     * @param preview 已脱敏的运行结果预览；不返回运行输入、租户或主体内部字段
     */
    public record Trial(UUID runId, UUID skillId, UUID versionId, UUID agentId, long mappingRevision,
                        SkillTrialStatus status, boolean qualifiesRelease, Instant createdAt, Instant updatedAt,
                        TrialPreview preview) {
        /** 保留仅包含试运行治理状态的旧构造方式，供既有 Java 调用方兼容。 */
        public Trial(UUID runId, UUID skillId, UUID versionId, UUID agentId, long mappingRevision,
                     SkillTrialStatus status, boolean qualifiesRelease, Instant createdAt, Instant updatedAt) {
            this(runId, skillId, versionId, agentId, mappingRevision, status, qualifiesRelease,
                    createdAt, updatedAt, null);
        }

        /** 将领域事实转换为不含租户和内部主体的公开视图。 */
        public static Trial from(SkillTrial trial) {
            return new Trial(trial.runId(), trial.skillId(), trial.versionId(), trial.agentId(),
                    trial.mappingRevision(), trial.status(), trial.qualifiesRelease(),
                    trial.createdAt(), trial.updatedAt());
        }

        /** 将试运行事实和已脱敏的持久化运行明细组装为公开预览。 */
        public static Trial from(SkillTrial trial, RunPersistenceService.RunDetail detail) {
            return new Trial(trial.runId(), trial.skillId(), trial.versionId(), trial.agentId(),
                    trial.mappingRevision(), trial.status(), trial.qualifiesRelease(), trial.createdAt(),
                    trial.updatedAt(), TrialPreview.from(detail));
        }
    }

    /**
     * 供技能管理页预览的 TEST Run 结果，不含调用输入原文或内部租户、主体和工具标识。
     *
     * @param status Agent 运行实际状态
     * @param output 已脱敏的最终输出
     * @param errorMessage 已脱敏的运行错误；成功时为空
     * @param startedAt 运行开始时间
     * @param finishedAt 运行结束时间；等待审批时为空
     * @param toolCalls 已脱敏并限长的工具调用摘要
     */
    public record TrialPreview(RunStatus status, String output, String errorMessage, Instant startedAt,
                               Instant finishedAt, List<TrialToolCall> toolCalls) {
        public TrialPreview {
            toolCalls = List.copyOf(toolCalls);
        }

        /** 仅从持久化层已脱敏的运行明细创建预览，避免直接序列化 Runtime 原始结果。 */
        public static TrialPreview from(RunPersistenceService.RunDetail detail) {
            return new TrialPreview(detail.run().status(), detail.run().output(), detail.run().errorMessage(),
                    detail.run().startedAt(), detail.run().finishedAt(),
                    detail.toolCalls().stream().map(TrialToolCall::from).toList());
        }
    }

    /**
     * 单条可展示的工具调用摘要。
     *
     * @param toolName 工具名称快照
     * @param inputSummary 已脱敏且限长的调用输入摘要
     * @param outputSummary 已脱敏且限长的调用输出摘要
     * @param status 工具调用状态
     * @param durationMillis 工具调用耗时毫秒数；不可用时为空
     * @param authorized 本次调用是否通过授权复核
     * @param errorMessage 已脱敏的工具错误说明
     */
    public record TrialToolCall(String toolName, String inputSummary, String outputSummary, RunStatus status,
                                Long durationMillis, boolean authorized, String errorMessage) {
        /** 从运行持久化层已脱敏的工具调用记录中提取最小展示字段。 */
        public static TrialToolCall from(RunToolCall toolCall) {
            return new TrialToolCall(toolCall.toolName(), toolCall.inputSummary(), toolCall.outputSummary(),
                    toolCall.status(), toolCall.durationMillis(), toolCall.authorized(), toolCall.errorMessage());
        }
    }
    /**
     * 文件策略公开投影，不包含目录或密钥。
     * @param enabled 当前是否允许收集
     * @param allowedTypes 允许文件类型
     * @param maxFilesPerCall 单次文件数
     * @param maxFileBytes 单文件字节数
     * @param maxTotalBytesPerCall 单次总字节数
     * @param maxTotalBytesPerRun 单运行总字节数
     * @param maxStoredBytesPerTenant 租户存储字节数
     * @param maxFilesPerRun 单运行文件数
     * @param maxFilesPerTenant 租户存储文件数
     * @param retentionSeconds 保留期秒数
     */
    public record ArtifactCapabilities(boolean enabled,List<String> allowedTypes,int maxFilesPerCall,long maxFileBytes,
            long maxTotalBytesPerCall,long maxTotalBytesPerRun,long maxStoredBytesPerTenant,int maxFilesPerRun,int maxFilesPerTenant,long retentionSeconds) {
        public ArtifactCapabilities {allowedTypes=List.copyOf(allowedTypes);}
        /** 从执行所用的同一配置投影，能力接口不能自行放宽限制。 */
        static ArtifactCapabilities from(com.cmagent.server.config.SkillProperties properties) {
            var p=properties.getSandbox().getArtifacts();
            return new ArtifactCapabilities(properties.isEnabled()&&properties.getSandbox().isEnabled()&&p.isEnabled(),
                p.getAllowedTypes(),p.getMaxFilesPerCall(),p.maxFileBytes(),p.maxTotalBytesPerCall(),
                p.maxTotalBytesPerRun(),p.maxStoredBytesPerTenant(),p.getMaxFilesPerRun(),p.getMaxFilesPerTenant(),p.getRetention().toSeconds());
        }
    }

    /**
     * 本机 Codex 技能源的公开能力投影，不暴露宿主机绝对路径。
     *
     * @param available 当前实例是否具备可读的本机 Codex 技能源
     * @param reason 不可用时的脱敏中文原因；可用时为空字符串
     * @param sourceLabel 逻辑来源标签（如 {@code ~/.codex/skills} 或 {@code $CODEX_HOME/skills}）
     */
    public record CodexImportCapabilities(boolean available, String reason, String sourceLabel) {
        public CodexImportCapabilities {
            reason = reason == null ? "" : reason;
            sourceLabel = sourceLabel == null ? "~/.codex/skills" : sourceLabel;
        }
    }

    /** 标识 Codex 技能的来源分组。 */
    public enum CodexSkillGroup {
        /** 用户直接安装或维护的顶层技能。 */
        USER,
        /** Codex {@code .system} 目录下的系统内置技能，默认折叠且不勾选。 */
        SYSTEM
    }

    /** 标识单个 Codex 技能的导入预检结论。 */
    public enum CodexImportStatus {
        /** 全部文件符合白名单与限额，可直接导入为未启用候选。 */
        IMPORTABLE,
        /** {@code SKILL.md} 合法，但存在不受支持附属文件，需用户显式确认忽略后导入。 */
        NEEDS_CONFIRMATION,
        /** 存在结构非法、超限、符号链接或同名冲突等阻断项，不可导入。 */
        BLOCKED
    }

    /** 标识将被忽略的 Codex 附属文件对技能完整性的潜在影响等级。 */
    public enum CodexIgnoredImpact {
        /** 低影响：图标、图片、许可证或点文件标记，忽略通常不影响指令语义。 */
        LOW,
        /** 高影响：脚本、源码、测试或无扩展名可执行文件，忽略可能导致指令引用的脚本缺失。 */
        HIGH
    }

    /**
     * 将在导入时被忽略的单个附属文件说明。
     *
     * @param path 技能目录内的规范相对路径
     * @param byteLength 文件字节大小
     * @param impact 忽略影响等级
     * @param reason 忽略原因的中文说明
     */
    public record CodexIgnoredFile(String path, long byteLength, CodexIgnoredImpact impact, String reason) {
    }

    /**
     * 单个 Codex 技能的预检结果条目，不含宿主机绝对路径与文件内容正文。
     *
     * @param sourceId 服务端生成的受限相对标识，供导入请求回传
     * @param group 技能分组（用户或系统内置）
     * @param directoryName 技能所在目录名
     * @param name 解析出的技能名称；frontmatter 不可解析时退回目录名
     * @param description 解析出的技能描述；不可解析时为空字符串
     * @param status 导入预检分类
     * @param alreadyExists 当前租户是否已存在同名技能
     * @param includedFileCount 将纳入导入的文件数（含 {@code SKILL.md}）
     * @param includedBytes 将纳入导入的文本总字节数
     * @param ignoredFiles 将被忽略的不受支持附属文件清单
     * @param blockReasons 不可导入时的阻断原因列表
     * @param previewDigest 规范预览摘要，用于导入阶段防 TOCTOU 校验；不可导入时为空字符串
     */
    public record CodexSkillItem(
            String sourceId,
            CodexSkillGroup group,
            String directoryName,
            String name,
            String description,
            CodexImportStatus status,
            boolean alreadyExists,
            int includedFileCount,
            long includedBytes,
            List<CodexIgnoredFile> ignoredFiles,
            List<String> blockReasons,
            String previewDigest
    ) {
        public CodexSkillItem {
            description = description == null ? "" : description;
            ignoredFiles = List.copyOf(ignoredFiles);
            blockReasons = List.copyOf(blockReasons);
            previewDigest = previewDigest == null ? "" : previewDigest;
        }
    }

    /**
     * 本机 Codex 技能源扫描列表响应。
     *
     * @param sourceLabel 逻辑来源标签，不含绝对路径
     * @param truncated 是否因达到 {@code maxListedSkills} 上限而截断
     * @param maxListedSkills 本次扫描应用的技能数量上限
     * @param items 按分组与标识排序的技能预检列表
     */
    public record CodexSkillList(String sourceLabel, boolean truncated, int maxListedSkills, List<CodexSkillItem> items) {
        public CodexSkillList {
            items = List.copyOf(items);
        }
    }

    /**
     * 批量导入中单条 Codex 技能的处理结果。
     *
     * @param sourceId 对应的相对技能标识
     * @param status 单条结果状态：{@code CREATED} 或 {@code FAILED}
     * @param skillId 导入成功时生成的技能标识；失败时为空
     * @param skillName 技能名称；失败无法解析时为空
     * @param versionNo 创建的候选版本号；失败时为空
     * @param ignoredCount 本次导入忽略的附属文件数量
     * @param errorCode 失败时的稳定错误码；成功时为空
     * @param errorId 失败时与后台诊断日志关联的错误编号；成功时为空
     * @param message 面向前端展示的脱敏中文结果说明
     */
    public record CodexImportItemResult(
            String sourceId,
            String status,
            UUID skillId,
            String skillName,
            Integer versionNo,
            int ignoredCount,
            ApiErrorCode errorCode,
            String errorId,
            String message
    ) {
    }

    /**
     * 批量从 Codex 目录导入候选技能的汇总结果；单条失败不回滚已成功条目。
     *
     * @param totalCount 请求导入的总条数
     * @param createdCount 成功创建为停用候选的条数
     * @param failedCount 失败条数
     * @param items 逐条详细结果
     */
    public record CodexImportBatchResult(int totalCount, int createdCount, int failedCount,
                                         List<CodexImportItemResult> items) {
        public CodexImportBatchResult {
            items = List.copyOf(items);
        }
    }
}
