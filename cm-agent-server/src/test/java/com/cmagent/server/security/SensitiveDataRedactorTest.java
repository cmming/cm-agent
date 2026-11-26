package com.cmagent.server.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SensitiveDataRedactorTest {

    @Test
    /**
     * 验证系统会脱敏 {@code TokensCredentialsAndConnectionStrings}。
     */
    void redactsTokensCredentialsAndConnectionStrings() {
        String source = "Bearer eyJhbGciOiJIUzI1NiJ9.demo password=unit-test-password "
                + "apiKey=unit-test-api-key jdbc:postgresql://unit-user:unit-password@db.example/cm_agent";

        String redacted = new SensitiveDataRedactor().redact(source);

        assertThat(redacted)
                .contains("<已脱敏>")
                .doesNotContain("eyJhbGciOiJIUzI1NiJ9.demo", "unit-test-password", "unit-test-api-key", "unit-user:unit-password");
    }

    @Test
    /**
     * 工具入参和返回值以 JSON 快照传递给会话展示，因此键名被引号包围时也必须脱敏。
     */
    void redactsJsonStyleSecretAssignments() {
        String source = "{\"keyword\":\"客户\",\"token\":\"tool-secret\",\"apiKey\":\"return-secret\"}";

        String redacted = new SensitiveDataRedactor().redact(source);

        assertThat(redacted)
                .contains("token=<已脱敏>", "apiKey=<已脱敏>")
                .doesNotContain("tool-secret", "return-secret");
    }

    @Test
    /**
     * 验证流式增量脱敏会保留独立换行、空格与代码缩进分片，同时对含敏感信息的分片继续执行完整脱敏。
     */
    void redactStreamDeltaPreservesWhitespaceChunksAndRedactsSecrets() {
        SensitiveDataRedactor redactor = new SensitiveDataRedactor();

        assertThat(redactor.redactStreamDelta(null)).isEmpty();
        assertThat(redactor.redactStreamDelta("")).isEmpty();
        assertThat(redactor.redactStreamDelta("\n")).isEqualTo("\n");
        assertThat(redactor.redactStreamDelta("\n\n")).isEqualTo("\n\n");
        assertThat(redactor.redactStreamDelta(" ")).isEqualTo(" ");
        assertThat(redactor.redactStreamDelta("    ")).isEqualTo("    ");
        assertThat(redactor.redactStreamDelta("\t")).isEqualTo("\t");
        assertThat(redactor.redactStreamDelta("  apiKey=secret-chunk\n"))
                .isEqualTo("  apiKey=<已脱敏>\n");
        assertThat(redactor.redact("   \n")).isEmpty();
    }
}
