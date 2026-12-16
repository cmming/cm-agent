package com.cmagent.server.web;

import com.cmagent.server.audit.AuditPersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerTest {
    private MockMvc mockMvc;

    @Test
    void JDBC诊断保留数据库编号但接口只返回稳定脱敏错误(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/test/persistence-length")
                        .header(RequestCorrelationFilter.ERROR_ID_HEADER, "jdbc-diagnostic-error-id"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PERSISTENCE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("数据服务暂不可用"))
                .andExpect(jsonPath("$.errorId").value("jdbc-diagnostic-error-id"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(RequestCorrelationFilter.ERROR_ID_HEADER, "jdbc-diagnostic-error-id"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private-row-value"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("sqlState"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("SQLException"))));
        org.assertj.core.api.Assertions.assertThat(output.getOut())
                .contains("errorId=jdbc-diagnostic-error-id", "sqlState=22001", "vendorCode=1406",
                        "字段长度超限", "Caused by:")
                .doesNotContain("private-row-value", "private-jdbc-password", "private-db.invalid", "INSERT INTO");
    }

    @Test
    void 沙箱失败保持独立状态错误码和原错误编号() throws Exception {
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_TIMEOUT"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.code").value("SKILL_SANDBOX_TIMEOUT"))
                .andExpect(jsonPath("$.errorId").value("sandbox-error-id"));
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_DISABLED")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_UNAVAILABLE")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/test/sandbox/AUDIT_UNAVAILABLE")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/test/sandbox/PERSISTENCE_UNAVAILABLE")).andExpect(status().isServiceUnavailable());
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_INVALID")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_DUPLICATE")).andExpect(status().isConflict());
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_LIMIT_EXCEEDED")).andExpect(status().isTooManyRequests());
        mockMvc.perform(get("/test/sandbox/SKILL_SANDBOX_FAILED"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("SKILL_SANDBOX_FAILED"))
                .andExpect(jsonPath("$.message").value("技能沙箱受控失败"))
                .andExpect(jsonPath("$.errorId").value("sandbox-error-id"));
    }

    @BeforeEach
    /**
     * 准备每个测试用例共享的前置数据。
     */
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new FailingController())
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new RequestCorrelationFilter())
                .build();
    }

    @Test
    /**
     * 验证或支持 {@code validationFailureUsesControlledChineseResponse} 所描述的测试场景。
     */
    void validationFailureUsesControlledChineseResponse() throws Exception {
        mockMvc.perform(get("/test/resources/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("请求参数不合法"));
    }

    @Test
    /**
     * 验证或支持 {@code persistenceFailureDoesNotExposeJdbcCredentialsOrSql} 所描述的测试场景。
     */
    void persistenceFailureDoesNotExposeJdbcCredentialsOrSql(CapturedOutput output) throws Exception {
        mockMvc.perform(get("/test/persistence").header(RequestCorrelationFilter.ERROR_ID_HEADER, "api-error-20260810"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PERSISTENCE_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("数据服务暂不可用"))
                .andExpect(jsonPath("$.errorId").value("api-error-20260810"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(RequestCorrelationFilter.ERROR_ID_HEADER, "api-error-20260810"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("unit-user:unit-password"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("select * from"))));
        org.assertj.core.api.Assertions.assertThat(output.getOut())
                .contains("errorId=api-error-20260810")
                .doesNotContain("unit-user:unit-password", "select * from");
    }

    @Test
    /**
     * 验证或支持 {@code auditPersistenceFailureMapsToServiceUnavailable} 所描述的测试场景。
     */
    void auditPersistenceFailureMapsToServiceUnavailable() throws Exception {
        mockMvc.perform(get("/test/audit-persistence"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AUDIT_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("审计服务暂不可用"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("database unavailable"))));
    }

    @Test
    /**
     * 验证或支持 {@code runtimeFailureDoesNotExposeBearerTokenOrApiKey} 所描述的测试场景。
     */
    void runtimeFailureDoesNotExposeBearerTokenOrApiKey() throws Exception {
        mockMvc.perform(get("/test/runtime"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.message").value("服务内部错误"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("unit-test-token"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("unit-test-api-key"))));
    }

    @Test
    /**
     * 验证或支持 {@code conflictUsesControlledBusinessReason} 所描述的测试场景。
     */
    void conflictUsesControlledBusinessReason() throws Exception {
        mockMvc.perform(get("/test/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message").value("工具已有调用历史，为保留运行记录不能删除"));
    }

    @Test
    void 审批冲突和过期使用独立稳定错误码() throws Exception {
        mockMvc.perform(get("/test/conversations/c1/approvals/conflict"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOOL_APPROVAL_CONFLICT"))
                .andExpect(jsonPath("$.message").value("审批状态已变化"));
        mockMvc.perform(get("/test/conversations/c1/approvals/expired"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("TOOL_APPROVAL_EXPIRED"))
                .andExpect(jsonPath("$.message").value("审批请求已过期"));
    }

    @RestController
    static class FailingController {
        @GetMapping("/test/persistence-length")
        void persistenceLength() {
            throw new org.springframework.dao.DataIntegrityViolationException(
                    "SQL [INSERT INTO private_table VALUES ('private-row-value')]",
                    new java.sql.SQLException("Data too long private-row-value jdbc:mysql://user:private-jdbc-password@private-db.invalid/db",
                            "22001", 1406));
        }
        @GetMapping("/test/sandbox/{code}")
        public void sandbox(@PathVariable("code") com.cmagent.api.ApiErrorCode code) {
            throw new com.cmagent.core.runtime.SkillAccessException(code, "技能沙箱受控失败", "sandbox-error-id", true);
        }
        @GetMapping("/test/resources/{id}")
        /**
         * 验证或支持 {@code resource} 所描述的测试场景。
         *
         * @param id 测试辅助方法使用的 id 参数
         */
        UUID resource(@PathVariable UUID id) {
            return id;
        }

        @GetMapping("/test/persistence")
        /**
         * 验证或支持 {@code persistence} 所描述的测试场景。
         */
        void persistence() {
            throw new DataAccessResourceFailureException(
                    "select * from users where password='unit-password' jdbc:postgresql://unit-user:unit-password@db.example/cm_agent"
            );
        }

        @GetMapping("/test/runtime")
        /**
         * 验证或支持 {@code runtime} 所描述的测试场景。
         */
        void runtime() {
            throw new IllegalStateException("Bearer unit-test-token apiKey=unit-test-api-key");
        }

        @GetMapping("/test/audit-persistence")
        /**
         * 验证或支持 {@code auditPersistence} 所描述的测试场景。
         */
        void auditPersistence() {
            throw new AuditPersistenceException(
                    "审计写入失败",
                    new IllegalStateException("database unavailable password=unit-test-password")
            );
        }

        @GetMapping("/test/conflict")
        /**
         * 验证或支持 {@code conflict} 所描述的测试场景。
         */
        void conflict() {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "工具已有调用历史，为保留运行记录不能删除"
            );
        }

        @GetMapping("/test/conversations/c1/approvals/conflict")
        void approvalConflict() {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "审批状态已变化");
        }

        @GetMapping("/test/conversations/c1/approvals/expired")
        void approvalExpired() {
            throw new ResponseStatusException(HttpStatus.GONE, "审批请求已过期");
        }
    }
}
