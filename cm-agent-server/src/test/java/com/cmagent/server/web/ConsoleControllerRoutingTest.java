package com.cmagent.server.web;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class ConsoleControllerRoutingTest {

    private final MockMvc mockMvc = standaloneSetup(new ConsoleController()).build();

    @Test
    void 默认入口和不带尾斜杠的别名跳转到v3登录页() throws Exception {
        for (String entry : new String[]{"/", "/console", "/console/"}) {
            mockMvc.perform(get(entry))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/login.html"));
        }
    }

    @Test
    void 显式v2入口及其别名仍跳转到v2登录页() throws Exception {
        for (String entry : new String[]{"/console/v2", "/console/v2/"}) {
            mockMvc.perform(get(entry))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v2/login.html"));
        }
    }

    @Test
    void 显式v3入口和固定短路径跳转到对应页面() throws Exception {
        for (String entry : new String[]{"/console/v3", "/console/v3/"}) {
            mockMvc.perform(get(entry))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/login.html"));
        }
        for (String page : new String[]{"login", "overview", "agents", "model-configs", "tools", "skills",
                "local-client", "chat", "runs", "audit", "settings"}) {
            mockMvc.perform(get("/console/v3/" + page))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/" + page + ".html"));
        }
        mockMvc.perform(get("/console/v3/unsupported"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/console/v3/https:external.example"))
                .andExpect(status().isNotFound());
    }

    @Test
    void 下线的v3项目管理入口兼容跳转到聊天工作区且仅透传合法UUID() throws Exception {
        String localId = "2ddb469e-dcdb-4bb5-95ae-3370c2808888";
        String clientId = "a9794278-6355-4493-be7d-6e4657a730b8";
        for (String entry : new String[]{"/console/v3/projects", "/console/v3/projects.html"}) {
            mockMvc.perform(get(entry))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/chat.html"));
            mockMvc.perform(get(entry).param("projectId", localId))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/chat.html?projectId=" + localId));
            mockMvc.perform(get(entry).param("clientProjectId", clientId))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/chat.html?clientProjectId=" + clientId));
            // 拒绝把非法参数或外部地址拼入 Location 标头
            mockMvc.perform(get(entry).param("projectId", "https://evil.example/phish"))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/console/v3/chat.html"));
        }
    }

    @Test
    /**
     * 验证 v1 兼容路径继续返回原始单页控制台。
     */
    void v1兼容入口返回原始页面() throws Exception {
        mockMvc.perform(get("/console/v1/"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/html"))
                .andExpect(content().string(containsString("CM Agent 控制台")))
                .andExpect(content().string(containsString("id=\"overviewPage\"")));
    }

}
