package com.cmagent.server.web;

import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditEventRepository;
import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.config.SkillProperties;
import com.cmagent.server.security.JwtService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 验证本机 Codex 技能读取接口的认证、授权审计、租户隔离、能力投影与无绝对路径脱敏。 */
@SpringBootTest(classes = CmAgentServerApplication.class, properties = {
        "cm-agent.skills.enabled=true",
        "cm-agent.skills.codex-import.enabled=true",
        "cm-agent.persistence.mode=memory"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class SkillCodexSourceControllerTest {

    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID TENANT_B = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @TempDir
    Path tempDir;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtService jwtService;
    @Autowired
    private SkillProperties properties;
    @Autowired
    private AuditEventRepository audits;

    @BeforeEach
    void setupFixtureRoot() throws Exception {
        Path skillsRoot = tempDir.resolve("codex-skills");
        Path skillA = skillsRoot.resolve("demo-codex-skill");
        Files.createDirectories(skillA.resolve("assets"));
        Files.writeString(skillA.resolve("SKILL.md"),
                "---\nname: demo-codex-skill\ndescription: 示例 Codex 技能\n---\n正文步骤", StandardCharsets.UTF_8);
        Files.writeString(skillA.resolve("assets").resolve("icon.png"), "png-bytes", StandardCharsets.UTF_8);
        properties.getCodexImport().setRoots(List.of(skillsRoot.toString()));
    }

    @Test
    void 仅具备skillRead权限时拒绝列出并记录安全审计() throws Exception {
        mockMvc.perform(get("/api/skills/codex-source/skills"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/skills/codex-source/skills")
                        .header("Authorization", "Bearer " + token(TENANT_A, "skill:read")))
                .andExpect(status().isForbidden());

        List<AuditEvent> events = audits.listByTenant(TENANT_A, 50);
        assertThat(events).anySatisfy(event -> {
            assertThat(event.resourceType()).isEqualTo("SKILL_CODEX_SOURCE");
            assertThat(event.status()).isEqualTo("DENIED");
        });
    }

    @Test
    void 能力投影与列表导入全流程保持脱敏和租户隔离() throws Exception {
        String capBody = mockMvc.perform(get("/api/skills/capabilities")
                        .header("Authorization", "Bearer " + token(TENANT_A, "skill:read")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.codexImport.available").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(capBody).doesNotContain(tempDir.toString());

        String listBody = mockMvc.perform(get("/api/skills/codex-source/skills")
                        .header("Authorization", "Bearer " + token(TENANT_A, "skill:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].sourceId").value("demo-codex-skill"))
                .andExpect(jsonPath("$.items[0].status").value("NEEDS_CONFIRMATION"))
                .andExpect(jsonPath("$.items[0].ignoredFiles[0].path").value("assets/icon.png"))
                .andReturn().getResponse().getContentAsString();
        assertThat(listBody).doesNotContain(tempDir.toString());

        String digest = JsonPath.read(listBody, "$.items[0].previewDigest");
        String importPayload = """
                {"items":[{"sourceId":"demo-codex-skill","previewDigest":"%s","confirmIgnoreUnsupported":true}]}
                """.formatted(digest);

        String importBody = mockMvc.perform(post("/api/skills/codex-source/imports")
                        .header("Authorization", "Bearer " + token(TENANT_A, "skill:write", "skill:read"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(importPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.createdCount").value(1))
                .andExpect(jsonPath("$.failedCount").value(0))
                .andExpect(jsonPath("$.items[0].status").value("CREATED"))
                .andExpect(jsonPath("$.items[0].ignoredCount").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(importBody).doesNotContain(tempDir.toString());

        // 租户 B 不受租户 A 同名技能影响，仍可看到该技能为未导入。
        mockMvc.perform(get("/api/skills/codex-source/skills")
                        .header("Authorization", "Bearer " + token(TENANT_B, "skill:write")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].alreadyExists").value(false))
                .andExpect(jsonPath("$.items[0].status").value("NEEDS_CONFIRMATION"));
    }

    private String token(UUID tenantId, String... permissions) {
        return jwtService.createToken(tenantId, "user-" + tenantId.toString().substring(0, 4), "测试管理员", List.of(permissions));
    }
}
