package com.cmagent.persistence;

import java.util.Locale;

/**
 * 构造 PostgreSQL 16 与 MySQL 8.4 行为一致的 {@code LIKE ... ESCAPE '!'} 模糊匹配模式。
 *
 * <p>MySQL 默认把反斜杠视作转义字符，而 PostgreSQL 遵循标准 SQL 不把反斜杠当默认转义符，
 * 显式使用 {@code '!'} 作为转义符可消除双库转义差异并避免用户输入中的 {@code %}、{@code _} 触发通配。</p>
 */
final class JdbcLikePattern {
    private JdbcLikePattern() {
    }

    /**
     * 将用户输入转换为小写包含匹配的 LIKE 模式，并转义特殊通配符。
     *
     * @param query 已经过非空与长度校验的关键词
     * @return 可直接绑定至 {@code LOWER(col) LIKE :pattern ESCAPE '!'} 的参数值
     */
    static String containsIgnoreCase(String query) {
        String escaped = query.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }
}
