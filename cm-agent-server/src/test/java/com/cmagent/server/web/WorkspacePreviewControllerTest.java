package com.cmagent.server.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.WorkspaceSelection;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.WorkspaceContextProperties;
import com.cmagent.server.runtime.ConversationService;
import com.cmagent.server.runtime.WorkspacePreviewService;
import com.cmagent.server.security.JwtService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 真实 Spring Security/MockMvc/WorkspaceSelectionController/WorkspacePreviewService 端到端契约测试。 */
@SpringBootTest(classes = CmAgentServerApplication.class, properties = {
        "cm-agent.persistence.mode=memory",
        "cm-agent.local-projects.enabled=false",
        "cm-agent.client-projects.enabled=false",
        "cm-agent.workspace-context.enabled=true",
        "cm-agent.workspace-context.imports.enabled=false"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(WorkspacePreviewControllerTest.RuntimeConfig.class)
class WorkspacePreviewControllerTest {
    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID TENANT_B = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Path ROOT = createPrivateRoot();
    private static final Path IMPORT_ROOT = ROOT.resolveSibling(ROOT.getFileName() + "-imports");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired WorkspaceContextProperties policy;
    @Autowired AgentDefinitionRepository agents;
    @Autowired ConversationService conversations;
    @SpyBean AuditAppender audit;

    private UUID agentId;
    private UUID catalogId;
    private PrincipalRef owner;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("cm-agent.workspace-context.root-directory", ROOT::toString);
        registry.add("cm-agent.workspace-context.imports.root-directory", IMPORT_ROOT::toString);
        registry.add("cm-agent.workspace-context.imports.encryption-key",
                () -> Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32)));
    }

    @AfterAll
    static void cleanupRoot() throws Exception {
        for (Path dir : List.of(ROOT, IMPORT_ROOT)) {
            if (Files.exists(dir)) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                    });
                }
            }
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        reset(audit);
        policy.setEnabled(true);
        agentId = UUID.randomUUID();
        catalogId = UUID.randomUUID();
        owner = new PrincipalRef(TENANT_A, "preview-owner-" + UUID.randomUUID(), "预览测试用户", Set.of("agent:read", "agent:run"));
        agents.save(new AgentDefinition(agentId, TENANT_A, "预览 Agent", "", "",
                UUID.fromString("00000000-0000-0000-0000-000000000301"), "fake", 0, 4, true,
                List.of(), owner.principalId(), owner.principalId()));

        String dirName = "case-" + agentId;
        Path dir = ROOT.resolve(dirName);
        Files.createDirectories(dir.resolve("docs"));
        Files.writeString(dir.resolve("README.md"),
                "项目参考说明\nAuthorization: Bearer top-secret-jwt-999\njdbc:postgresql://internal.db.invalid:5432/prod");
        Files.writeString(dir.resolve("docs/guide.md"), "子目录参考指南正文");

        policy.setBindings(List.of(new WorkspaceContextProperties.Binding(
                TENANT_A, agentId, dirName, List.of("README.md", "docs/guide.md"))));
        policy.setCatalog(List.of(new WorkspaceContextProperties.Entry(
                catalogId, "指南目录", TENANT_A, List.of(agentId), dirName, List.of("docs/guide.md"), true)));

        logger = (Logger) LoggerFactory.getLogger(WorkspacePreviewService.class);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        policy.setBindings(List.of());
        policy.setCatalog(List.of());
        policy.setEnabled(true);
    }

    @Test
    void 会话与草稿只读预览接口返回脱敏正文禁缓存且保护权限与跨租户边界() throws Exception {
        var conv = conversations.create(owner, agentId, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId));

        // 1. 未认证返回 401。
        mvc.perform(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/files"))
                .andExpect(status().isUnauthorized());

        // 2. 缺少 agent:read 权限返回 403 并写入严格访问拒绝审计。
        var noReadToken = jwt.createToken(TENANT_A, "no-read-user", "无读权限", List.of("tool:read"));
        mvc.perform(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/files")
                        .header("Authorization", "Bearer " + noReadToken))
                .andExpect(status().isForbidden());
        verify(audit).accessDenied(
                eq(new PrincipalRef(TENANT_A, "no-read-user", "无读权限", Set.of("tool:read"))),
                eq("AGENT"), eq(agentId.toString()), eq("agent:read"), anyString());

        // 3. 草稿预览需要同时具备 agent:read 与 agent:run。
        var readOnlyToken = jwt.createToken(TENANT_A, "read-only-user", "只读用户", List.of("agent:read"));
        mvc.perform(get("/api/agents/" + agentId + "/workspaces/files")
                        .param("mode", "DEFAULT")
                        .header("Authorization", "Bearer " + readOnlyToken))
                .andExpect(status().isForbidden());
        verify(audit).accessDenied(
                eq(new PrincipalRef(TENANT_A, "read-only-user", "只读用户", Set.of("agent:read"))),
                eq("AGENT"), eq(agentId.toString()), eq("agent:run"), anyString());

        // 4. 跨租户访问统一返回 404，不泄露会话存在性。
        var otherTenantToken = jwt.createToken(TENANT_B, "tenant-b-user", "跨租户用户", List.of("agent:read", "agent:run"));
        mvc.perform(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/files")
                        .header("Authorization", "Bearer " + otherTenantToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/agents/" + agentId + "/workspaces/files")
                        .param("mode", "DEFAULT")
                        .header("Authorization", "Bearer " + otherTenantToken))
                .andExpect(status().isNotFound());

        // 5. 合法主体访问已建会话（SELECTED）与草稿（DEFAULT），均带 no-store 且正文脱敏。
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/files")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.items[0].kind").value("DIRECTORY"))
                .andExpect(jsonPath("$.items[0].path").value("docs"));

        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/search")
                        .param("query", "guide")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.matches[0].path").value("docs/guide.md"));

        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/text")
                        .param("path", "docs/guide.md")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.content").value("子目录参考指南正文"))
                .andExpect(jsonPath("$.redacted").value(false));

        // 草稿 DEFAULT 预览 README.md 验证 Bearer 与 JDBC URL 被脱敏。
        String draftBody = mvc.perform(auth(get("/api/agents/" + agentId + "/workspaces/text")
                        .param("mode", "DEFAULT")
                        .param("path", "README.md")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.redacted").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(draftBody)
                .contains("项目参考说明", "<已脱敏>")
                .doesNotContain("top-secret-jwt-999", "internal.db.invalid", ROOT.toString());
    }

    @Test
    void 路径穿越与非法参数返回结构化错误码且响应errorId与后台日志一致不泄露敏感路径() throws Exception {
        var conv = conversations.create(owner, agentId, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId));

        String raw = mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + conv.id() + "/workspace/text")
                        .param("path", "../etc/passwd")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_INVALID"))
                .andReturn().getResponse().getContentAsString();
        JsonNode body = json.readTree(raw);
        String errorId = body.path("errorId").asText();
        assertThat(errorId).isNotBlank();
        assertThat(raw).doesNotContain(ROOT.toString(), "Exception", "stackTrace");
        assertThat(logs.list).anySatisfy(event ->
                assertThat(event.getFormattedMessage())
                        .contains("errorId=" + errorId, "WORKSPACE_SELECTION_INVALID", TENANT_A.toString())
                        .doesNotContain(ROOT.toString(), "top-secret-jwt-999"));

        // 草稿不支持 IMPORTED 模式，返回 400 + 稳定错误码与 errorId。
        mvc.perform(auth(get("/api/agents/" + agentId + "/workspaces/files")
                        .param("mode", "IMPORTED")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_INVALID"))
                .andExpect(jsonPath("$.errorId").isNotEmpty());
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder builder) {
        String token = jwt.createToken(owner.tenantId(), owner.principalId(), owner.displayName(), List.copyOf(owner.permissions()));
        return builder.header("Authorization", "Bearer " + token);
    }

    private static Path createPrivateRoot() {
        try {
            Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            for (Path p = cwd; p != null; p = p.getParent()) {
                if (Files.exists(p.resolve(".git"))) {
                    cwd = p;
                    break;
                }
            }
            Path root = Files.createTempDirectory(cwd.getParent(), "cm-agent-preview-ctrl-");
            var posix = Files.getFileAttributeView(root, PosixFileAttributeView.class);
            if (posix != null) {
                posix.setPermissions(PosixFilePermissions.fromString("rwx------"));
            } else {
                Files.getFileAttributeView(root, AclFileAttributeView.class).setAcl(List.of(AclEntry.newBuilder()
                        .setType(AclEntryType.ALLOW)
                        .setPrincipal(Files.getOwner(root))
                        .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                        .setFlags(AclEntryFlag.DIRECTORY_INHERIT, AclEntryFlag.FILE_INHERIT)
                        .build()));
            }
            return root;
        } catch (Exception failure) {
            throw new IllegalStateException("无法创建控制器预览测试私有根目录", failure);
        }
    }

    /** 声明工作区参考支持以满足启动校验；预览接口不会触发任何模型执行。 */
    @TestConfiguration
    static class RuntimeConfig {
        @Bean
        @Primary
        AgentRuntime previewTestRuntime() {
            return new AgentRuntime() {
                @Override
                public boolean supportsWorkspaceContext() {
                    return true;
                }

                @Override
                public AgentRunResult run(AgentRunRequest request) {
                    throw new AssertionError("只读参考预览测试不应触发模型运行");
                }
            };
        }
    }
}
