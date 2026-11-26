package com.cmagent.core.audit;

import java.time.Instant;
import java.util.Locale;

/**
 * 审计事件查询条件，所有过滤条件始终叠加在可信租户隔离边界之内。
 *
 * @param status 精确匹配的事件状态（忽略大小写），为空表示不限制
 * @param eventType 精确匹配的事件类型（忽略大小写），为空表示不限制
 * @param principalId 精确匹配的主体标识，为空表示不限制
 * @param query 关键词或错误编号子串，匹配事件类型、资源类型、资源标识、主体与摘要消息，为空表示不限制
 * @param from 创建时间闭区间下界，为空表示不限制
 * @param to 创建时间闭区间上界，为空表示不限制
 */
public record AuditQueryFilter(
        String status,
        String eventType,
        String principalId,
        String query,
        Instant from,
        Instant to
) {
    /** 无筛选条件时的空过滤器常量。 */
    public static final AuditQueryFilter EMPTY = new AuditQueryFilter(null, null, null, null, null, null);

    public AuditQueryFilter {
        status = normalize(status, 64, "status");
        eventType = normalize(eventType, 128, "eventType");
        principalId = normalize(principalId, 160, "principalId");
        query = normalize(query, 200, "query");
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("开始时间不能晚于结束时间");
        }
    }

    /** 判断是否未指定任何筛选条件。 */
    public boolean isEmpty() {
        return status == null && eventType == null && principalId == null
                && query == null && from == null && to == null;
    }

    /**
     * 在内存中按与数据库 SQL 一致的语义判定单条审计事件是否满足筛选条件。
     *
     * @param event 已满足租户隔离边界的审计事件
     * @return 全部非空筛选条件均命中时返回 {@code true}
     */
    public boolean matches(AuditEvent event) {
        if (event == null) {
            return false;
        }
        if (status != null && (event.status() == null || !event.status().equalsIgnoreCase(status))) {
            return false;
        }
        if (eventType != null && (event.eventType() == null || !event.eventType().equalsIgnoreCase(eventType))) {
            return false;
        }
        if (principalId != null && (event.principalId() == null || !event.principalId().equals(principalId))) {
            return false;
        }
        if (from != null && event.createdAt().isBefore(from)) {
            return false;
        }
        if (to != null && event.createdAt().isAfter(to)) {
            return false;
        }
        if (query != null) {
            String lowered = query.toLowerCase(Locale.ROOT);
            return containsIgnoreCase(event.eventType(), lowered)
                    || containsIgnoreCase(event.resourceType(), lowered)
                    || containsIgnoreCase(event.resourceId(), lowered)
                    || containsIgnoreCase(event.principalId(), lowered)
                    || containsIgnoreCase(event.message(), lowered);
        }
        return true;
    }

    private static String normalize(String value, int maxLength, String field) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength);
        }
        return trimmed;
    }

    private static boolean containsIgnoreCase(String value, String loweredQuery) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(loweredQuery);
    }
}
