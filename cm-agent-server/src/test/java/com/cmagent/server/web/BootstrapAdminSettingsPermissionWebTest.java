package com.cmagent.server.web;

import com.cmagent.server.CmAgentServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证非生产环境显式配置 {@code cm-agent.security.bootstrap-admin-settings-permissions} 后，
 * Bootstrap 管理员登录响应与 {@code /api/auth/me} 附带对应系统配置权限且可访问系统配置接口。
 */
@SpringBootTest(classes = CmAgentServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "cm-agent.security.bootstrap-admin-enabled=true",
        "cm-agent.security.bootstrap-admin-password=admin-test-password-only",
        "cm-agent.security.bootstrap-admin-display-name=系统管理员",
        "cm-agent.security.bootstrap-admin-settings-permissions=settings:read,settings:write"
})
class BootstrapAdminSettingsPermissionWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void 显式附加配置权限后Bootstrap管理员登录后可直接读写系统配置() throws Exception {
        String loginBody = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin-test-password-only\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.permissions", hasItems("settings:read", "settings:write")))
                .andReturn().getResponse().getContentAsString();

        String token = JsonPath.read(loginBody, "$.accessToken");
        mockMvc.perform(get("/api/system-settings")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.writable").value(true));
    }
}
