package com.cmagent.server.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.cmagent.core.audit.AuditEvent;
import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.store.InMemoryPlatformStore;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 覆盖 {@link SystemSettingsController} 的认证、独立 RBAC 权限、严格审计、乐观锁冲突、
 * 诊断日志同号关联、脱敏响应及 V3 静态页面访问边界。
 */
@SpringBootTest(classes = CmAgentServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "cm-agent.security.bootstrap-admin-enabled=true",
        "cm-agent.security.bootstrap-admin-password=admin-test-password-only",
        "cm-agent.security.bootstrap-admin-display-name=系统管理员",
        "cm-agent.http-tools.enabled=true",
        "cm-agent.skills.enabled=true"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class SystemSettingsControllerTest {

    private static final UUID TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private InMemoryPlatformStore store;

    @Test
    void 未认证请求返回401() throws Exception {
        mockMvc.perform(get("/api/system-settings"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(put("/api/system-settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":0,\"reason\":\"test\",\"updates\":{},\"resetKeys\":[]}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 默认Bootstrap管理员无系统配置权限调用返回403并记录拒绝审计() throws Exception {
        String loginBody = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin-test-password-only\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(loginBody, "$.accessToken");

        mockMvc.perform(get("/api/system-settings")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.errorId").isNotEmpty());

        List<AuditEvent> events = store.listAuditEvents(TENANT_ID);
        assertThat(events).anyMatch(event ->
                "ACCESS_DENIED".equals(event.eventType()) && "PLATFORM_SETTINGS".equals(event.resourceType()));
    }

    @Test
    void 仅持settingsRead可读取脱敏诊断但写入被拒并记录审计() throws Exception {
        String readToken = jwtService.createToken(TENANT_ID, "auditor", "平台只读", List.of("settings:read"));

        String body = mockMvc.perform(get("/api/system-settings")
                        .header("Authorization", "Bearer " + readToken))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.writable").value(false))
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.categories.length()").value(8))
                .andExpect(jsonPath("$.executionMode.currentMode").isNotEmpty())
                .andReturn().getResponse().getContentAsString();

        assertThat(body)
                .doesNotContain("admin-test-password-only")
                .doesNotContain("jdbc:postgresql://")
                .doesNotContain("jdbc:mysql://");

        mockMvc.perform(put("/api/system-settings")
                        .header("Authorization", "Bearer " + readToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersion": 0,
                                  "reason": "只读角色越权尝试",
                                  "updates": {"cm-agent.http-tools.max-redirects": 2},
                                  "resetKeys": []
                                }
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        List<AuditEvent> events = store.listAuditEvents(TENANT_ID);
        assertThat(events).anyMatch(event ->
                "ACCESS_DENIED".equals(event.eventType()) && "auditor".equals(event.principalId()));
    }

    @Test
    void 持settingsWrite可热更新并恢复默认且冲突与非法请求与诊断日志同号关联() throws Exception {
        String writeToken = jwtService.createToken(TENANT_ID, "ops-root", "平台管理员",
                List.of("settings:read", "settings:write"));

        // 1. 合法热更新
        mockMvc.perform(put("/api/system-settings")
                        .header("Authorization", "Bearer " + writeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersion": 0,
                                  "reason": "收敛 HTTP 重定向次数并添加白名单域名",
                                  "updates": {
                                    "cm-agent.http-tools.max-redirects": 2,
                                    "cm-agent.http-tools.allowed-hosts": ["api.safe.example"]
                                  },
                                  "resetKeys": []
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.overriddenCount").value(2));

        // 2. 验证严格审计记录
        List<AuditEvent> events = store.listAuditEvents(TENANT_ID);
        assertThat(events).anyMatch(event ->
                "SETTINGS_UPDATE".equals(event.eventType())
                        && "ops-root".equals(event.principalId())
                        && event.message().contains("收敛 HTTP 重定向次数"));

        // 3. 挂载诊断日志 Appender，验证 409 版本冲突与 400 参数非法均输出相同 errorId
        Logger diagnosticLogger = (Logger) LoggerFactory.getLogger(ApiExceptionHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        diagnosticLogger.addAppender(appender);
        try {
            String conflictBody = mockMvc.perform(put("/api/system-settings")
                            .header("Authorization", "Bearer " + writeToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "expectedVersion": 0,
                                      "reason": "使用过期版本号提交",
                                      "updates": {"cm-agent.http-tools.max-redirects": 1},
                                      "resetKeys": []
                                    }
                                    """))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_CONFLICT"))
                    .andExpect(jsonPath("$.errorId").isNotEmpty())
                    .andReturn().getResponse().getContentAsString();
            String conflictErrorId = JsonPath.read(conflictBody, "$.errorId");
            assertThat(appender.list)
                    .anyMatch(logEvent -> logEvent.getFormattedMessage().contains("errorId=" + conflictErrorId)
                            && logEvent.getFormattedMessage().contains("SYSTEM_SETTINGS_CONFLICT"));

            String invalidBody = mockMvc.perform(put("/api/system-settings")
                            .header("Authorization", "Bearer " + writeToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {
                                      "expectedVersion": 1,
                                      "reason": "尝试写入未开放密钥",
                                      "updates": {"cm-agent.security.jwt-secret": "fake-secret-value"},
                                      "resetKeys": []
                                    }
                                    """))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("SYSTEM_SETTINGS_INVALID"))
                    .andExpect(jsonPath("$.errorId").isNotEmpty())
                    .andReturn().getResponse().getContentAsString();
            String invalidErrorId = JsonPath.read(invalidBody, "$.errorId");
            assertThat(invalidBody).doesNotContain("fake-secret-value");
            assertThat(appender.list)
                    .anyMatch(logEvent -> logEvent.getFormattedMessage().contains("errorId=" + invalidErrorId)
                            && logEvent.getFormattedMessage().contains("SYSTEM_SETTINGS_INVALID"));
            assertThat(appender.list)
                    .noneMatch(logEvent -> logEvent.getFormattedMessage().contains("fake-secret-value"));
        } finally {
            diagnosticLogger.detachAppender(appender);
            appender.stop();
        }

        // 4. 恢复部署默认值
        mockMvc.perform(put("/api/system-settings")
                        .header("Authorization", "Bearer " + writeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersion": 1,
                                  "reason": "恢复 HTTP 重定向与主机白名单默认值",
                                  "updates": {},
                                  "resetKeys": ["cm-agent.http-tools.max-redirects", "cm-agent.http-tools.allowed-hosts"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.overriddenCount").value(0));
    }

    @Test
    void V3系统配置静态页面与短路径可达且V2不存在该页面() throws Exception {
        mockMvc.perform(get("/console/v3/settings"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/console/v3/settings.html"));

        mockMvc.perform(get("/console/v3/settings.html"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/html")));

        mockMvc.perform(get("/console/v2/settings.html"))
                .andExpect(status().isNotFound());
    }
}
