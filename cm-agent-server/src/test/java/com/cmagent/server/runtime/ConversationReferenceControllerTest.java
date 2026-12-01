package com.cmagent.server.runtime;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.ProjectRuntimeContext;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.domain.WorkspaceContextResource;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.ConversationMessageRepository;
import com.cmagent.core.repository.ConversationRepository;
import com.cmagent.core.repository.ModelConfigRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.runtime.AgentRuntime;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.config.WorkspaceContextProperties;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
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
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 第三期（项目文件引用 + 项目外额外参考资料）真实 Spring Security / MockMvc 端到端契约测试。
 *
 * <p>位于 {@code com.cmagent.server.runtime} 包内以便在不放宽 {@link LocalProjectRunService}
 * 包级可见性的前提下注入受控项目桩，端到端验证：普通会话与非法路径的同步 400 + errorId 日志同号脱敏；
 * 项目会话默认 NONE、改绑 SELECTED、首发后锁定、项目外参考只读预览，以及同步发送时同时将
 * {@code projectContext}、{@code workspaceContext} 与受控 {@code <referenced-project-files>} 提示
 * 送入 Runtime 且保持持久化 USER 消息干净。</p>
 */
@SpringBootTest(classes = CmAgentServerApplication.class, properties = {
        "cm-agent.persistence.mode=memory",
        "cm-agent.local-projects.enabled=false",
        "cm-agent.client-projects.enabled=false",
        "cm-agent.workspace-context.enabled=true",
        "cm-agent.workspace-context.imports.enabled=false"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ActiveProfiles("test")
@Import(ConversationReferenceControllerTest.RuntimeConfig.class)
class ConversationReferenceControllerTest {
    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Path ROOT = createPrivateRoot();
    private static final Path IMPORT_ROOT = ROOT.resolveSibling(ROOT.getFileName() + "-imports");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtService jwt;
    @Autowired WorkspaceContextProperties policy;
    @Autowired AgentDefinitionRepository agents;
    @Autowired ModelConfigRepository models;
    @Autowired ConversationRepository conversations;
    @Autowired ConversationMessageRepository messages;
    @Autowired RunRepository runs;
    @Autowired ConversationService conversationService;
    @Autowired LocalProjectResourceAccess localProjectResources;
    @Autowired LocalProjectRunService localProjectRuns;
    @Autowired AtomicReference<AgentRunRequest> lastRuntimeRequest;

    private UUID agentId;
    private UUID modelId;
    private UUID catalogId;
    private UUID projectId;
    private PrincipalRef owner;
    private ListAppender<ILoggingEvent> validatorLogs;
    private Logger validatorLogger;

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
        reset(localProjectResources, localProjectRuns);
        lastRuntimeRequest.set(null);
        policy.setEnabled(true);

        agentId = UUID.randomUUID();
        modelId = UUID.randomUUID();
        catalogId = UUID.randomUUID();
        projectId = UUID.randomUUID();
        owner = new PrincipalRef(TENANT_A, "ref-owner-" + UUID.randomUUID(), "三期验证用户",
                Set.of("agent:read", "agent:run", "project:read"));

        models.save(new ModelConfig(modelId, TENANT_A, ModelProviderType.OPENAI_COMPATIBLE,
                "三期测试模型", "http://127.0.0.1:1/v1", "fake-model", true));
        agents.save(new AgentDefinition(agentId, TENANT_A, "三期测试 Agent", "", "",
                modelId, "fake-model", 0, 4, true, List.of(), owner.principalId(), owner.principalId()));

        String dirName = "extra-" + agentId;
        Path dir = ROOT.resolve(dirName);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("guide.md"), "项目外架构规范正文\nAuthorization: Bearer top-secret-ref-999");

        policy.setBindings(List.of());
        policy.setCatalog(List.of(new WorkspaceContextProperties.Entry(
                catalogId, "项目外架构规范", TENANT_A, List.of(agentId), dirName, List.of("guide.md"), true)));

        validatorLogger = (Logger) LoggerFactory.getLogger(ProjectFileReferenceValidator.class);
        validatorLogs = new ListAppender<>();
        validatorLogs.start();
        validatorLogger.addAppender(validatorLogs);
    }

    @AfterEach
    void tearDown() {
        validatorLogger.detachAppender(validatorLogs);
        policy.setBindings(List.of());
        policy.setCatalog(List.of());
        policy.setEnabled(true);
    }

    @Test
    void 普通会话同步与流式接口均在提交响应前拒绝referencedPaths且errorId与脱敏日志一致() throws Exception {
        var ordinary = conversationService.create(owner, agentId, null);

        for (String suffix : List.of("/messages", "/messages/stream")) {
            validatorLogs.list.clear();
            String raw = mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + ordinary.id() + suffix))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"input\":\"请看引用\",\"referencedPaths\":[\"docs/secret-ordinary-canary.md\"]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andReturn().getResponse().getContentAsString();
            JsonNode body = json.readTree(raw);
            String errorId = body.path("errorId").asText();
            assertThat(errorId).isNotBlank();
            assertThat(body.path("message").asText()).contains("仅项目会话");
            assertThat(raw).doesNotContain("secret-ordinary-canary.md");
            assertThat(validatorLogs.list).anySatisfy(event ->
                    assertThat(event.getFormattedMessage())
                            .contains("errorId=" + errorId, "VALIDATION_FAILED", TENANT_A.toString())
                            .doesNotContain("secret-ordinary-canary.md"));
        }
        assertThat(lastRuntimeRequest.get()).isNull();

        // 创建项目会话入口同样显式拒绝 workspaceSelection.mode = DEFAULT。
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"projectId\":\"" + projectId + "\",\"requestId\":\"" + UUID.randomUUID()
                                + "\",\"workspaceSelection\":{\"mode\":\"DEFAULT\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errorId").isNotEmpty());
    }

    @Test
    void 项目会话支持额外参考绑定预览与受控文件引用且持久化消息不混入提示词模板() throws Exception {
        Instant now = Instant.now();
        UUID convId = UUID.randomUUID();
        var projectConv = new Conversation(convId, TENANT_A, agentId, "三期项目会话", owner.principalId(), now, now);
        conversations.saveWithWorkspaceProtocol(TENANT_A, projectConv, LocalProjectBinding.PROTOCOL);

        var convBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId, null,
                UUID.randomUUID(), "a".repeat(64), "node-1", 1L, now);
        when(localProjectResources.conversation(any(), any())).thenReturn(convBinding);
        when(localProjectRuns.preflight(any(), any(), any(UUID.class))).thenAnswer(inv -> {
            UUID runId = inv.getArgument(2);
            return new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId, runId,
                    convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
        });
        when(localProjectRuns.prepare(any(), any(RunRecord.class), any(UUID.class), any(), anyBoolean()))
                .thenAnswer(inv -> {
                    RunRecord run = inv.getArgument(1);
                    var runBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId,
                            run.id(), convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
                    return new ProjectRuntimeContext(runBinding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
                });
        when(localProjectRuns.prepare(any(), any(RunRecord.class), any(UUID.class), any(), any(), anyBoolean()))
                .thenAnswer(inv -> {
                    RunRecord run = inv.getArgument(1);
                    OperationAuthorizationMode mode = inv.getArgument(4);
                    var runBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId,
                            run.id(), convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
                    return new ProjectRuntimeContext(runBinding, Set.of(),
                            mode == null ? OperationAuthorizationMode.ASK_ON_RISK : mode);
                });

        // 1. 项目会话默认不使用额外参考资料，并拒绝改绑为 DEFAULT。
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selection.mode").value("NONE"))
                .andExpect(jsonPath("$.displayName").value("不使用额外参考资料"))
                .andExpect(jsonPath("$.editable").value(true));

        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"DEFAULT\"},\"expectedVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_INVALID"));

        // 2. 改绑为指定服务端参考目录后可只读预览且自动脱敏、禁缓存。
        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"SELECTED\",\"workspaceId\":\"" + catalogId + "\"},\"expectedVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selection.mode").value("SELECTED"))
                .andExpect(jsonPath("$.version").value(1));
        assertThat(conversations.workspaceProtocol(TENANT_A, agentId, convId)).isEqualTo(LocalProjectBinding.PROTOCOL);

        String previewBody = mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace/text")
                        .param("path", "guide.md")))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
                .andExpect(jsonPath("$.redacted").value(true))
                .andReturn().getResponse().getContentAsString();
        assertThat(previewBody).contains("项目外架构规范正文", "<已脱敏>").doesNotContain("top-secret-ref-999");

        // 3. 项目会话发送目录遍历或敏感排除路径均返回 400 且日志与响应同号、不泄露非法原始路径。
        for (String badPath : List.of("../secret-traversal-canary.md", ".env.prod")) {
            validatorLogs.list.clear();
            String errRaw = mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + convId + "/messages"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"input\":\"读取文件\",\"referencedPaths\":[\"" + badPath + "\"]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andReturn().getResponse().getContentAsString();
            String errorId = json.readTree(errRaw).path("errorId").asText();
            assertThat(errorId).isNotBlank();
            assertThat(errRaw).doesNotContain("secret-traversal-canary", ".env.prod");
            assertThat(validatorLogs.list).anySatisfy(event ->
                    assertThat(event.getFormattedMessage())
                            .contains("errorId=" + errorId, "VALIDATION_FAILED", TENANT_A.toString())
                            .doesNotContain("secret-traversal-canary", ".env.prod"));
        }

        // 超过 8 条上限由 Bean Validation 直接在入口拒绝。
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + convId + "/messages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"读取文件\",\"referencedPaths\":[\"a/1.md\",\"a/2.md\",\"a/3.md\",\"a/4.md\",\"a/5.md\",\"a/6.md\",\"a/7.md\",\"a/8.md\",\"a/9.md\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errorId").isNotEmpty());

        // 4. 合法相对路径去重并送入 Runtime，同时叠加 projectContext 与 SELECTED workspaceContext。
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + convId + "/messages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"请分析启动流程\",\"referencedPaths\":[\"docs/README.md\",\"src/App.java\",\"docs/README.md\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("SUCCEEDED"));

        AgentRunRequest captured = lastRuntimeRequest.get();
        assertThat(captured).isNotNull();
        assertThat(captured.projectContext()).isNotNull();
        assertThat(captured.workspaceContext()).isNotNull();
        assertThat(captured.workspaceContext().resources())
                .extracting(WorkspaceContextResource::path)
                .containsExactly("guide.md");
        assertThat(captured.input())
                .contains("<referenced-project-files>", "- docs/README.md", "- src/App.java")
                .contains("服务端未预读文件内容，也不授予任何额外权限")
                .contains("<current-user-message>", "请分析启动流程");
        // 去重后 docs/README.md 仅出现一次。
        assertThat(captured.input().indexOf("- docs/README.md"))
                .isEqualTo(captured.input().lastIndexOf("- docs/README.md"));

        // 5. 持久化的 USER 消息只保存原始用户输入，不混入服务端拼装的引用提示模板。
        String messagesRaw = mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/messages")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode items = json.readTree(messagesRaw).path("items");
        assertThat(items.get(0).path("role").asText()).isEqualTo("USER");
        assertThat(items.get(0).path("contentBlocks").get(0).path("text").asText()).isEqualTo("请分析启动流程");
        assertThat(messagesRaw).doesNotContain("<referenced-project-files>");

        // 6. 首条消息完成后，项目外额外参考资料立即锁定不可改绑。
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editable").value(false));
        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"NONE\"},\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_CONFLICT"));
    }

    @Test
    void 已有消息且未附带额外参考资料的项目会话支持中途首次补绑一次且受运行中与归档保护() throws Exception {
        Instant now = Instant.now();
        UUID convId = UUID.randomUUID();
        var projectConv = new Conversation(convId, TENANT_A, agentId, "延迟补绑项目会话", owner.principalId(), now, now);
        conversations.saveWithWorkspaceProtocol(TENANT_A, projectConv, LocalProjectBinding.PROTOCOL);

        var convBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId, null,
                UUID.randomUUID(), "a".repeat(64), "node-1", 1L, now);
        when(localProjectResources.conversation(any(), any())).thenReturn(convBinding);
        when(localProjectRuns.isProjectActive(any(), any())).thenReturn(true);
        when(localProjectRuns.preflight(any(), any(), any(UUID.class))).thenAnswer(inv -> {
            UUID runId = inv.getArgument(2);
            return new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId, runId,
                    convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
        });
        when(localProjectRuns.prepare(any(), any(RunRecord.class), any(UUID.class), any(), anyBoolean()))
                .thenAnswer(inv -> {
                    RunRecord run = inv.getArgument(1);
                    var runBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId,
                            run.id(), convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
                    return new ProjectRuntimeContext(runBinding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
                });
        when(localProjectRuns.prepare(any(), any(RunRecord.class), any(UUID.class), any(), any(), anyBoolean()))
                .thenAnswer(inv -> {
                    RunRecord run = inv.getArgument(1);
                    OperationAuthorizationMode mode = inv.getArgument(4);
                    var runBinding = new LocalProjectBinding(TENANT_A, owner.principalId(), projectId, agentId, convId,
                            run.id(), convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now);
                    return new ProjectRuntimeContext(runBinding, Set.of(),
                            mode == null ? OperationAuthorizationMode.ASK_ON_RISK : mode);
                });

        // 1. 首轮不附加额外参考资料完成对话，workspaceContext 应为空。
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + convId + "/messages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"先看下项目目录结构\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("SUCCEEDED"));
        assertThat(lastRuntimeRequest.get().workspaceContext()).isNull();

        // 2. 项目已归档或不可用时，GET 返回 editable=false 且 PUT 被 409 拒绝。
        when(localProjectRuns.isProjectActive(any(), any())).thenReturn(false);
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.deferredBindOnly").value(false));
        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"SELECTED\",\"workspaceId\":\"" + catalogId + "\"},\"expectedVersion\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_CONFLICT"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("归档")));

        // 3. 存在活动 Run 时，GET 返回 editable=false 且 PUT 被 409 拒绝。
        when(localProjectRuns.isProjectActive(any(), any())).thenReturn(true);
        UUID activeRunId = UUID.randomUUID();
        var activeRun = RunRecord.create(activeRunId, TENANT_A, agentId, owner.principalId(), "进行中的任务", now);
        runs.saveWithWorkspaceProtocol(TENANT_A, activeRun, LocalProjectBinding.PROTOCOL);
        when(localProjectResources.run(any(), any())).thenReturn(new LocalProjectBinding(
                TENANT_A, owner.principalId(), projectId, agentId, convId, activeRunId,
                convBinding.rootBindingId(), convBinding.rootIdentity(), "node-1", 1L, now));
        messages.append(TENANT_A, new ConversationMessageDraft(UUID.randomUUID(), TENANT_A, convId,
                MessageRole.USER, owner.displayName(), List.of(MessageContentBlock.text("进行中的任务")), activeRunId, now));

        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.deferredBindOnly").value(false));
        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"SELECTED\",\"workspaceId\":\"" + catalogId + "\"},\"expectedVersion\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_CONFLICT"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("进行中或待审批")));

        // 结束该 Run 后恢复可补绑态。
        runs.complete(TENANT_A, activeRunId, RunStatus.SUCCEEDED, "完成", "", now.plusSeconds(1));

        // 4. 空闲活动项目会话返回 editable=true 且 deferredBindOnly=true；首次补绑 SELECTED 后立刻锁定。
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + convId + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selection.mode").value("NONE"))
                .andExpect(jsonPath("$.editable").value(true))
                .andExpect(jsonPath("$.deferredBindOnly").value(true));

        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"SELECTED\",\"workspaceId\":\"" + catalogId + "\"},\"expectedVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selection.mode").value("SELECTED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.deferredBindOnly").value(false));
        assertThat(conversations.workspaceProtocol(TENANT_A, agentId, convId)).isEqualTo(LocalProjectBinding.PROTOCOL);

        // 5. 后续轮次立即获得补绑的项目外只读参考资料快照，且不可二次改绑。
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + convId + "/messages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"结合架构规范评审代码\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("SUCCEEDED"));
        assertThat(lastRuntimeRequest.get().workspaceContext()).isNotNull();
        assertThat(lastRuntimeRequest.get().workspaceContext().resources())
                .extracting(WorkspaceContextResource::path)
                .containsExactly("guide.md");

        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + convId + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"NONE\"},\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_CONFLICT"));

        // 6. 普通会话（无项目来源）在 NONE 态发完首条消息后仍严格锁定，不能走延迟补绑。
        reset(localProjectResources, localProjectRuns);
        var ordinary = conversationService.create(owner, agentId, new com.cmagent.core.domain.WorkspaceSelection(
                com.cmagent.core.domain.WorkspaceSelection.Mode.NONE, null));
        mvc.perform(auth(post("/api/agents/" + agentId + "/conversations/" + ordinary.id() + "/messages"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"input\":\"普通首轮\"}"))
                .andExpect(status().isOk());
        mvc.perform(auth(get("/api/agents/" + agentId + "/conversations/" + ordinary.id() + "/workspace")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.editable").value(false))
                .andExpect(jsonPath("$.deferredBindOnly").value(false));
        mvc.perform(auth(put("/api/agents/" + agentId + "/conversations/" + ordinary.id() + "/workspace"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workspaceSelection\":{\"mode\":\"SELECTED\",\"workspaceId\":\"" + catalogId + "\"},\"expectedVersion\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_SELECTION_CONFLICT"));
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
            Path root = Files.createTempDirectory(cwd.getParent(), "cm-agent-ref-ctrl-");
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
            throw new IllegalStateException("无法创建控制器引用测试私有根目录", failure);
        }
    }

    /** 装配捕获型 Runtime 与受控本地项目桩，端到端校验协议 4 与项目外参考叠加链路。 */
    @TestConfiguration
    static class RuntimeConfig {
        @Bean
        AtomicReference<AgentRunRequest> lastRuntimeRequest() {
            return new AtomicReference<>();
        }

        @Bean
        LocalProjectResourceAccess mockLocalProjectResourceAccess() {
            return mock(LocalProjectResourceAccess.class);
        }

        @Bean
        LocalProjectRunService mockLocalProjectRunService() {
            return mock(LocalProjectRunService.class);
        }

        @Bean
        @Primary
        AgentRuntime referenceTestRuntime(AtomicReference<AgentRunRequest> lastRuntimeRequest) {
            return new AgentRuntime() {
                @Override
                public boolean supportsWorkspaceContext() {
                    return true;
                }

                @Override
                public boolean supportsLocalProjects() {
                    return true;
                }

                @Override
                public AgentRunResult run(AgentRunRequest request) {
                    lastRuntimeRequest.set(request);
                    Instant now = Instant.now();
                    return new AgentRunResult(request.runId(), RunStatus.SUCCEEDED, "已完成受控分析",
                            List.of(), now, now, "");
                }
            };
        }
    }
}
