package com.cmagent.server.security;

import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

@Component
/** 对日志、错误和审计文本中的密钥、令牌等敏感内容进行脱敏。 */
public class SensitiveDataRedactor {
    private static final String MASK = "<已脱敏>";
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._-]+");
    private static final Pattern JDBC_URL = Pattern.compile("(?i)jdbc:(?:postgresql|mysql)://[^\\s\\\"']+");
    private static final Pattern HTTP_URL = Pattern.compile("(?i)https?://[^\\s\\\"']+");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])\\\"?(password|passwd|api[-_]?key|jwt[-_]?secret|secret|token)"
                    + "\\\"?\\s*[:=]\\s*(?:\\\"[^\\\"]*\\\"|'[^']*'|[^\\s,;}]+)"
    );

    /**
     * 脱敏字符串中的令牌、密钥和密码等敏感片段。
     *
     * @param value 待脱敏文本，可以为空
     * @return 脱敏后的文本；输入为空或纯空白时返回空串
     */
    public String redact(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return redactPatterns(value);
    }

    /**
     * 脱敏流式文本增量，同时保留纯空白分片中的换行与缩进字符。
     *
     * <p>大模型 SSE 流常将 {@code "\n"}、{@code "\n\n"}、单空格或代码缩进作为独立分片返回；
     * 若沿用 {@link #redact(String)} 的 {@code isBlank() -> ""} 规则，会吞掉全部独立换行与缩进，
     * 使代码块、标题、列表和表格在流式接收期间粘连错乱，直到终态拉取完整消息后才恢复。
     * 纯空白分片不包含密钥、令牌或 URL，因此原样保留；含非空白字符的分片仍执行完整脱敏。</p>
     *
     * @param value 待脱敏的流式文本增量，可以为空
     * @return 已脱敏且保留换行与缩进的文本增量；输入为 {@code null} 或空串时返回空串
     */
    public String redactStreamDelta(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        if (value.isBlank()) {
            return value;
        }
        return redactPatterns(value);
    }

    private String redactPatterns(String value) {
        String redacted = JDBC_URL.matcher(value).replaceAll(MASK);
        redacted = HTTP_URL.matcher(redacted).replaceAll(MASK);
        redacted = BEARER_TOKEN.matcher(redacted).replaceAll("Bearer " + MASK);
        return SECRET_ASSIGNMENT.matcher(redacted).replaceAll("$1=" + MASK);
    }
}
