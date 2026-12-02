package com.cmagent.core.domain;

import java.time.Duration;

/**
 * 服务端导入预算，DRAFT、撤销和过期数据在物理删除前均计入配额。
 *
 * <p>本 record 同时作为工作区参考资料与本机导入的硬上限单一真相来源，供 Core 领域不变量、
 * Server 启动配置、HTTP 有界读取器与 V3 系统配置热改校验共用，避免多处写死数值漂移。</p>
 *
 * @param maxFiles 单批次文件数
 * @param maxFileBytes 单文件字节
 * @param maxTotalBytes 单批次总字节
 * @param ownerImports 主体跨 Agent 的批次数上限
 * @param tenantImports 租户批次数上限
 * @param ownerBytes 主体跨 Agent 的总字节上限
 * @param tenantBytes 租户总字节上限
 * @param draftTtl DRAFT 固定期限，最长一小时
 * @param readyTtl READY 固定期限，最长九十天
 */
public record WorkspaceImportLimits(int maxFiles, int maxFileBytes, int maxTotalBytes, int ownerImports,
        int tenantImports, long ownerBytes, long tenantBytes, Duration draftTtl, Duration readyTtl) {
    /** 单次运行与单导入批次允许的最大参考文件数。 */
    public static final int MAX_FILES = 16;
    /** 单个 UTF-8 参考文本文件允许的最大字节数（256 KiB）。 */
    public static final int MAX_FILE_BYTES = 262_144;
    /** 单次运行与单导入批次允许的参考文本累计最大字节数（512 KiB）。 */
    public static final int MAX_TOTAL_BYTES = 524_288;
    /** 单主体跨 Agent 未物理回收导入批次数的硬上限。 */
    public static final int MAX_OWNER_IMPORTS = 128;
    /** 单租户未物理回收导入批次总数的硬上限。 */
    public static final int MAX_TENANT_IMPORTS = 1_024;
    /** 单主体未物理回收导入明文字节总硬上限（16 MiB）。 */
    public static final long MAX_OWNER_BYTES = 16L * 1024L * 1024L;
    /** 单租户未物理回收导入明文字节总硬上限（256 MiB）。 */
    public static final long MAX_TENANT_BYTES = 256L * 1024L * 1024L;
    /** DRAFT 批次最短允许有效期。 */
    public static final Duration MIN_DRAFT_TTL = Duration.ofMinutes(1);
    /** DRAFT 批次最长允许有效期。 */
    public static final Duration MAX_DRAFT_TTL = Duration.ofHours(1);
    /** READY 批次最短允许有效期（领域层保留分钟级以兼容测试，热改页按天配置）。 */
    public static final Duration MIN_READY_TTL = Duration.ofMinutes(1);
    /** READY 批次最长允许有效期（90 天）。 */
    public static final Duration MAX_READY_TTL = Duration.ofDays(90);

    public WorkspaceImportLimits {
        if (maxFiles < 1 || maxFiles > MAX_FILES || maxFileBytes < 1 || maxFileBytes > MAX_FILE_BYTES
                || maxTotalBytes < maxFileBytes || maxTotalBytes > MAX_TOTAL_BYTES
                || ownerImports < 1 || ownerImports > MAX_OWNER_IMPORTS
                || tenantImports < ownerImports || tenantImports > MAX_TENANT_IMPORTS
                || ownerBytes < maxTotalBytes || ownerBytes > MAX_OWNER_BYTES
                || tenantBytes < ownerBytes || tenantBytes > MAX_TENANT_BYTES
                || draftTtl == null || draftTtl.compareTo(MIN_DRAFT_TTL) < 0 || draftTtl.compareTo(MAX_DRAFT_TTL) > 0
                || readyTtl == null || readyTtl.compareTo(MIN_READY_TTL) < 0 || readyTtl.compareTo(MAX_READY_TTL) > 0)
            throw new IllegalArgumentException("导入预算或期限不合法");
    }

    /** @return 4文件、16KiB/32KiB 与小配额的默认只读策略 */
    public static WorkspaceImportLimits defaults() {
        return new WorkspaceImportLimits(4, 16384, 32768, 8, 64, 262144, 2097152, Duration.ofHours(1), Duration.ofDays(30));
    }
}
