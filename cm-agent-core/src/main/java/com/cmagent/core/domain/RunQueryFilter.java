package com.cmagent.core.domain;

import java.time.Instant;
import java.util.Locale;

/**
 * 运行历史查询条件，所有筛选条件均作用在可信租户与可见性过滤之后、分页截断之前。
 *
 * @param status 运行状态过滤，为空表示不限制
 * @param query 关键字或运行/错误编号子串，匹配运行 ID、主体、输入与错误摘要，为空表示不限制
 * @param from 开始时间闭区间下界，为空表示不限制
 * @param to 开始时间闭区间上界，为空表示不限制
 */
public record RunQueryFilter(
        RunStatus status,
        String query,
        Instant from,
        Instant to
) {
    /** 无筛选条件时的空过滤器常量。 */
    public static final RunQueryFilter EMPTY = new RunQueryFilter(null, null, null, null);

    public RunQueryFilter {
        if (query != null) {
            String trimmed = query.trim();
            if (trimmed.isEmpty()) {
                query = null;
            } else if (trimmed.length() > 200) {
                throw new IllegalArgumentException("query 长度不能超过 200");
            } else {
                query = trimmed;
            }
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("开始时间不能晚于结束时间");
        }
    }

    /** 判断是否未指定任何筛选条件。 */
    public boolean isEmpty() {
        return status == null && query == null && from == null && to == null;
    }

    /**
     * 在内存中按与数据库 SQL 一致的语义判定单条运行记录是否命中筛选条件。
     *
     * @param run 已通过租户和可见性边界校验的运行记录
     * @return 全部非空筛选条件均命中时返回 {@code true}
     */
    public boolean matches(RunRecord run) {
        if (run == null) {
            return false;
        }
        if (status != null && run.status() != status) {
            return false;
        }
        if (from != null && run.startedAt().isBefore(from)) {
            return false;
        }
        if (to != null && run.startedAt().isAfter(to)) {
            return false;
        }
        if (query != null) {
            String lowered = query.toLowerCase(Locale.ROOT);
            return containsIgnoreCase(run.id().toString(), lowered)
                    || containsIgnoreCase(run.principalId(), lowered)
                    || containsIgnoreCase(run.input(), lowered)
                    || containsIgnoreCase(run.errorMessage(), lowered);
        }
        return true;
    }

    private static boolean containsIgnoreCase(String value, String loweredQuery) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredQuery);
    }
}
