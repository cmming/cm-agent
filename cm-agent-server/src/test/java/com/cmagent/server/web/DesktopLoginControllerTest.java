package com.cmagent.server.web;

import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.desktop.DesktopSingleUseLoginService;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.security.ConsoleSessionCookie;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DesktopLoginControllerTest {

    @Test
    void 生产profile或未启用bootstrapAdmin时拒绝装配一次性登录服务() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("spring.profiles.active", "production");
        prodEnv.setActiveProfiles("production");
        BootstrapAdminProperties enabledProps = new BootstrapAdminProperties(prodEnv);
        enabledProps.setBootstrapAdminEnabled(true);

        assertThatThrownBy(() -> new DesktopSingleUseLoginService(prodEnv, enabledProps))
                .isInstanceOf(IllegalStateException.class);

        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setActiveProfiles("local");
        BootstrapAdminProperties disabledProps = new BootstrapAdminProperties(localEnv);
        disabledProps.setBootstrapAdminEnabled(false);

        assertThatThrownBy(() -> new DesktopSingleUseLoginService(localEnv, disabledProps))
                .isInstanceOf(IllegalStateException.class);
    }

    @Nested
    @SpringBootTest(classes = CmAgentServerApplication.class)
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @TestPropertySource(properties = {
            "cm-agent.desktop.single-use-login-enabled=true",
            "cm-agent.local-projects.enabled=false",
            "cm-agent.workspace-context.enabled=false",
            "cm-agent.workspace-context.imports.enabled=false",
            "cm-agent.workspace-context.imports.root-directory=",
            "cm-agent.skills.sandbox.enabled=false",
            "cm-agent.mcp.enabled=false"
    })
    class EnabledDesktopLoginIntegrationTest {
        @Autowired
        MockMvc mockMvc;

        @Autowired
        DesktopSingleUseLoginService loginService;

        @Test
        void 本机回环持有效票据登录一次成功并写入HttpOnly会话Cookie且拒绝重放() throws Exception {
            String ticket = loginService.issueTicket();

            MvcResult result = mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", ticket)
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "/console/v2/chat.html"))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andReturn();

            String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
            assertThat(setCookie)
                    .contains(ConsoleSessionCookie.NAME + "=", "HttpOnly", "SameSite=Strict", "Path=/api");
            String token = extractCookieValue(setCookie, ConsoleSessionCookie.NAME);

            mockMvc.perform(get("/api/auth/me").cookie(new Cookie(ConsoleSessionCookie.NAME, token)))
                    .andExpect(status().isOk());

            // 同一票据第二次提交必须失效，防止重放。
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", ticket)
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isUnauthorized());

            // 支持白名单 next 跳往 V3 页面，拒绝任意外部开放重定向并安全回退到默认页。
            String v3Ticket = loginService.issueTicket();
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", v3Ticket)
                            .param("next", "/console/v3/chat.html")
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "/console/v3/chat.html"));

            String evilNextTicket = loginService.issueTicket();
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", evilNextTicket)
                            .param("next", "https://evil.example/phish")
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isFound())
                    .andExpect(header().string(HttpHeaders.LOCATION, "/console/v2/chat.html"));
        }

        @Test
        void 拒绝非回环来源与代理转发头以及非回环Host头() throws Exception {
            String ticket = loginService.issueTicket();

            // 非回环客户端 IP 拒绝。
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", ticket)
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .with(req -> {
                                req.setRemoteAddr("192.168.1.50");
                                return req;
                            }))
                    .andExpect(status().isForbidden());

            // 携带转发头拒绝。
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", ticket)
                            .header(HttpHeaders.HOST, "127.0.0.1:18180")
                            .header("X-Forwarded-For", "127.0.0.1")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isForbidden());

            // DNS Rebinding 非回环 Host 头拒绝。
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", ticket)
                            .header(HttpHeaders.HOST, "attacker.example:18180")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isForbidden());
        }

        private static String extractCookieValue(String setCookieHeader, String name) {
            String prefix = name + "=";
            int start = setCookieHeader.indexOf(prefix);
            assertThat(start).isGreaterThanOrEqualTo(0);
            int end = setCookieHeader.indexOf(';', start);
            return end > start ? setCookieHeader.substring(start + prefix.length(), end)
                    : setCookieHeader.substring(start + prefix.length());
        }
    }

    @Nested
    @SpringBootTest(classes = CmAgentServerApplication.class)
    @AutoConfigureMockMvc
    @ActiveProfiles("test")
    @TestPropertySource(properties = {
            "cm-agent.local-projects.enabled=false",
            "cm-agent.workspace-context.enabled=false",
            "cm-agent.workspace-context.imports.enabled=false",
            "cm-agent.workspace-context.imports.root-directory=",
            "cm-agent.skills.sandbox.enabled=false",
            "cm-agent.mcp.enabled=false"
    })
    class DisabledByDefaultIntegrationTest {
        @Autowired
        MockMvc mockMvc;

        @Test
        void 未显式启用桌面单机开关时端点保持受保护不可匿名访问() throws Exception {
            mockMvc.perform(get("/api/auth/desktop-login")
                            .param("ticket", "any-ticket")
                            .with(req -> {
                                req.setRemoteAddr("127.0.0.1");
                                return req;
                            }))
                    .andExpect(status().isUnauthorized());
        }
    }
}
