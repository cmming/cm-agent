package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunRequest;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.LocalProjectBinding;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.ModelConfig;
import com.cmagent.core.domain.ModelProviderType;
import com.cmagent.core.domain.ProjectRuntimeContext;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.WorkspaceBinding;
import com.cmagent.core.domain.WorkspaceContextResource;
import com.cmagent.core.domain.WorkspaceContextSnapshot;
import com.cmagent.core.domain.WorkspaceImport;
import com.cmagent.core.domain.WorkspaceImportFile;
import com.cmagent.core.domain.WorkspaceImportLease;
import com.cmagent.core.domain.WorkspaceImportLimits;
import com.cmagent.core.domain.WorkspaceImportScope;
import com.cmagent.core.domain.WorkspaceSelection;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.repository.RunRepository;
import com.cmagent.core.runtime.RunCancellation;
import com.cmagent.core.runtime.WorkspaceContextException;
import com.cmagent.core.runtime.WorkspaceImportStorage;
import com.cmagent.core.security.OperationAuthorizationMode;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.WorkspaceContextProperties;
import com.cmagent.server.security.SensitiveDataRedactor;
import com.cmagent.server.store.InMemoryConversationStore;
import com.cmagent.server.store.InMemoryRuntimeCheckpointRepository;
import com.cmagent.server.store.InMemoryWorkspaceImportRepository;
import com.cmagent.server.store.InMemoryWorkspaceSelectionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 覆盖第三期（D1）项目会话项目外额外参考资料全链路合同：
 * AgentRunRequest 兼容、WorkspaceSelectionService 协议保持与默认 NONE、
 * WorkspaceContextService#prepareForProject 冻结/恢复/降级阻断及 WorkspacePreviewService 项目预览。
 */
class ProjectConversationExtraWorkspaceTest {
    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000041");
    private static final Instant NOW = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

    private Path root;
    private Path importRoot;
    private UUID agentId;
    private UUID otherAgentId;
    private UUID catalogId;
    private PrincipalRef owner;
    private PrincipalRef otherUser;
    private WorkspaceContextProperties policy;
    private InMemoryWorkspaceSelectionRepository selectionRows;
    private InMemoryWorkspaceImportRepository importRows;
    private InMemoryConversationStore conversations;
    private InMemoryRuntimeCheckpointRepository checkpoints;
    private RunRepository runs;
    private AgentDefinitionRepository agents;
    private AuditAppender audit;
    private ModelCredentialCipher cipher;
    private ObjectMapper mapper;
    private WorkspaceSelectionService selections;
    private WorkspaceContextService contextService;
    private WorkspaceImportStorage importStorage;
    private WorkspacePreviewService previewService;

    @BeforeEach
    void setUp() throws Exception {
        Path cwd = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path p = cwd; p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                cwd = p;
                break;
            }
        }
        root = Files.createTempDirectory(cwd.getParent(), "cm-agent-project-extra-ws-");
        importRoot = Files.createTempDirectory(cwd.getParent(), "cm-agent-project-extra-imp-");
        WorkspaceContextServiceTest.privateDirectory(root);
        WorkspaceContextServiceTest.privateDirectory(importRoot);
        Files.createDirectories(root.resolve("extra"));
        Files.writeString(root.resolve("extra/guide.md"), "项目外架构规范正文 Bearer secret-token-888");
        Files.createDirectories(root.resolve("legacy-default"));
        Files.writeString(root.resolve("legacy-default/default.md"), "旧默认映射正文_不应被项目会话隐式继承");

        agentId = UUID.randomUUID();
        otherAgentId = UUID.randomUUID();
        catalogId = UUID.randomUUID();
        owner = new PrincipalRef(TENANT, "proj-owner", "项目拥有者", Set.of("agent:read", "agent:run", "project:read"));
        otherUser = new PrincipalRef(TENANT, "proj-other", "同租户他人", Set.of("agent:read", "agent:run"));

        policy = new WorkspaceContextProperties();
        policy.setEnabled(true);
        policy.setRootDirectory(root.toString());
        policy.getImports().setEnabled(true);
        policy.getImports().setRootDirectory(importRoot.toString());
        policy.getImports().setEncryptionKey(java.util.Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32)));
        policy.setBindings(List.of(new WorkspaceContextProperties.Binding(
                TENANT, agentId, "legacy-default", List.of("default.md"))));
        policy.setCatalog(List.of(new WorkspaceContextProperties.Entry(
                catalogId, "架构规范", TENANT, List.of(agentId), "extra", List.of("guide.md"), true)));

        selectionRows = new InMemoryWorkspaceSelectionRepository();
        importRows = new InMemoryWorkspaceImportRepository();
        conversations = new InMemoryConversationStore(selectionRows);
        checkpoints = new InMemoryRuntimeCheckpointRepository();
        runs = mock(RunRepository.class);
        when(runs.supportsWorkspaceProtocol()).thenReturn(true);
        agents = mock(AgentDefinitionRepository.class);
        when(agents.findByTenantAndId(TENANT, agentId)).thenReturn(Optional.of(agentDef(agentId)));
        when(agents.findByTenantAndId(TENANT, otherAgentId)).thenReturn(Optional.of(agentDef(otherAgentId)));
        audit = mock(AuditAppender.class);
        cipher = new ModelCredentialCipher(new SecretKeySpec(new SecureRandom().generateSeed(32), "AES"));
        mapper = new ObjectMapper().findAndRegisterModules();

        importStorage = mock(WorkspaceImportStorage.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkspaceImportStorage> storageProvider = mock(ObjectProvider.class);
        when(storageProvider.getIfAvailable()).thenReturn(importStorage);

        selections = new WorkspaceSelectionService(policy, selectionRows, conversations, conversations, audit, agents);
        selections.configureRuns(runs);
        var importRuntime = new WorkspaceImportRuntime(policy, importRows, storageProvider, Clock.fixed(NOW, ZoneOffset.UTC));
        @SuppressWarnings("unchecked")
        ObjectProvider<org.springframework.transaction.support.TransactionTemplate> txProvider = mock(ObjectProvider.class);
        var importService = new WorkspaceImportService(policy, importRows, agents, storageProvider,
                new com.cmagent.core.security.DefaultPermissionEvaluator(), audit, txProvider,
                new WorkspaceImportBodyReader(), mapper, mock(jakarta.validation.Validator.class));
        importService.configureRuntimeRepositories(runs, conversations);
        selections.configureImports(importService);

        contextService = new WorkspaceContextService(policy, checkpoints, cipher, mapper, audit,
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(15), new WorkspaceContextFiles(List.of()));
        contextService.configureSelections(selections);
        contextService.configureImported(importRuntime);

        previewService = new WorkspacePreviewService(policy, selectionRows, importRows, storageProvider,
                agents, conversations, selections, new SensitiveDataRedactor(), audit,
                Clock.fixed(NOW, ZoneOffset.UTC), new WorkspaceContextFiles(List.of()));
    }

    @AfterEach
    void tearDown() throws Exception {
        for (Path dir : List.of(root, importRoot)) {
            if (dir != null && Files.exists(dir)) {
                try (var walk = Files.walk(dir)) {
                    walk.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) {}
                    });
                }
            }
        }
    }

    @Test
    void AgentRunRequest允许固定Agent项目运行叠加只读参考快照但仍拒绝无Agent项目运行叠加() {
        UUID runId = UUID.randomUUID();
        UUID convId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        AgentDefinition def = agentDef(agentId);
        ModelConfig model = new ModelConfig(def.modelProviderId(), TENANT, ModelProviderType.OPENAI_COMPATIBLE,
                "模型", "http://127.0.0.1:1/v1", "fake", true);
        var binding = new LocalProjectBinding(TENANT, owner.principalId(), projectId, agentId, convId, runId,
                UUID.randomUUID(), "a".repeat(64), "node-1", 1L, NOW);
        var projectContext = new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
        var resource = new WorkspaceContextResource("guide.md", "正文",
                "正文".getBytes(StandardCharsets.UTF_8).length, WorkspaceContextResource.digest("正文"));
        var snapshot = new WorkspaceContextSnapshot(TENANT, agentId, runId, owner.principalId(),
                "b".repeat(64), List.of(resource), WorkspaceContextSnapshot.version(List.of(resource)), NOW);

        // 固定 Agent 项目运行允许同时携带 projectContext 和 workspaceContext。
        var combined = new AgentRunRequest(runId, TENANT, def, model, owner, "输入", List.of(), convId,
                List.of(), Map.of(), new RunCancellation(), snapshot, projectContext, null, null, null, null);
        assertThat(combined.projectContext()).isEqualTo(projectContext);
        assertThat(combined.workspaceContext()).isEqualTo(snapshot);

        // 无 Agent 原生项目运行仍禁止携带 workspaceContext。
        var nativeBinding = new LocalProjectBinding(TENANT, owner.principalId(), projectId, null, convId, runId,
                UUID.randomUUID(), "a".repeat(64), "node-1", 1L, NOW);
        var nativeProjectContext = new ProjectRuntimeContext(nativeBinding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
        assertThatThrownBy(() -> new AgentRunRequest(runId, TENANT, null, model, owner, "输入", List.of(), convId,
                List.of(), Map.of(), new RunCancellation(), snapshot, nativeProjectContext, null, null,
                new com.cmagent.core.domain.RuntimeExecutionProfile(model.id(), "原生项目", "", "fake", 0.2, 4), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 项目会话默认NONE且改绑保留协议4并在首发后锁定禁止中途更换() {
        var conv = saveProjectConversation(agentId, LocalProjectBinding.PROTOCOL);

        // 1. 未显式绑定时默认返回 NONE（不沿用 Agent 旧 DEFAULT），且预览返回空清单不暴露 legacy-default。
        var initial = selections.describe(owner, conv);
        assertThat(initial.selection().mode()).isEqualTo(WorkspaceSelection.Mode.NONE);
        assertThat(initial.displayName()).isEqualTo("不使用额外参考资料");
        assertThat(initial.editable()).isTrue();
        assertThat(selections.forProjectConversation(owner, conv, agentId, UUID.randomUUID())).isNull();
        assertThat(previewService.listConversationFiles(owner, conv, "", 100).items()).isEmpty();

        // 2. 项目会话明确拒绝改绑为 DEFAULT。
        assertThatThrownBy(() -> selections.update(owner, conv, WorkspaceSelection.defaults(), 0))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_INVALID));

        // 3. 空会话可显式绑定 SELECTED，协议见证严格保持 4 不被改写，且可只读预览脱敏正文。
        var updated = selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0);
        assertThat(updated.selection().mode()).isEqualTo(WorkspaceSelection.Mode.SELECTED);
        assertThat(updated.version()).isEqualTo(1L);
        assertThat(conversations.workspaceProtocol(TENANT, agentId, conv.id())).isEqualTo(LocalProjectBinding.PROTOCOL);

        var tree = previewService.listConversationFiles(owner, conv, "", 100);
        assertThat(tree.items()).extracting(WorkspacePreviewService.Item::path).containsExactly("guide.md");
        var text = previewService.readConversationFile(owner, conv, "guide.md", 0, 1024);
        assertThat(text.redacted()).isTrue();
        assertThat(text.content()).contains("项目外架构规范正文").doesNotContain("secret-token-888");

        // 4. 跨未授权 Agent 发起运行必须拒绝，不能把原 Agent 目录带入其他 Agent。
        assertThatThrownBy(() -> selections.forProjectConversation(owner, conv, otherAgentId, UUID.randomUUID()))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_NOT_FOUND));

        // 5. 写入首条消息后立即锁定，拒绝中途更换。
        conversations.append(TENANT, new ConversationMessageDraft(UUID.randomUUID(), TENANT, conv.id(),
                MessageRole.USER, owner.displayName(), List.of(MessageContentBlock.text("首条项目消息")),
                UUID.randomUUID(), NOW));
        assertThat(selections.describe(owner, conv).editable()).isFalse();
        assertThat(selections.describe(owner, conv, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED).editable()).isFalse();
        assertThatThrownBy(() -> selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null), 1,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_CONFLICT));
    }

    @Test
    void 已有消息且未绑定的项目会话支持首次延迟补绑一次并立即锁定且普通会话不受放宽影响() throws Exception {
        // 1. 项目会话发完首条消息仍为 NONE：不同准入态下 describe 与 update 均返回精确语义。
        var conv = saveProjectConversation(agentId, LocalProjectBinding.PROTOCOL);
        conversations.append(TENANT, new ConversationMessageDraft(UUID.randomUUID(), TENANT, conv.id(),
                MessageRole.USER, owner.displayName(), List.of(MessageContentBlock.text("首条未附带额外资料的消息")),
                UUID.randomUUID(), NOW));

        var allowedView = selections.describe(owner, conv, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED);
        assertThat(allowedView.selection().mode()).isEqualTo(WorkspaceSelection.Mode.NONE);
        assertThat(allowedView.editable()).isTrue();
        assertThat(allowedView.deferredBindOnly()).isTrue();

        assertThat(selections.describe(owner, conv, () -> WorkspaceSelectionService.DeferredBindState.BLOCKED_ACTIVE_RUN).editable()).isFalse();
        assertThat(selections.describe(owner, conv, () -> WorkspaceSelectionService.DeferredBindState.BLOCKED_PROJECT_INACTIVE).editable()).isFalse();
        assertThat(selections.describe(otherUser, conv, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED).editable()).isFalse();

        // 运行中与项目归档分别返回可行动冲突原因；延迟补绑拒绝无意义的 NONE 覆盖。
        assertThatThrownBy(() -> selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0,
                () -> WorkspaceSelectionService.DeferredBindState.BLOCKED_ACTIVE_RUN))
                .isInstanceOfSatisfying(WorkspaceContextException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_CONFLICT);
                    assertThat(ex.getMessage()).contains("进行中或待审批");
                });
        assertThatThrownBy(() -> selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0,
                () -> WorkspaceSelectionService.DeferredBindState.BLOCKED_PROJECT_INACTIVE))
                .isInstanceOfSatisfying(WorkspaceContextException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_CONFLICT);
                    assertThat(ex.getMessage()).contains("归档或状态不可用");
                });
        assertThatThrownBy(() -> selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null), 0,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED))
                .isInstanceOfSatisfying(WorkspaceContextException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_INVALID);
                    assertThat(ex.getMessage()).contains("首次补充绑定");
                });

        // 2. 首次补绑 SELECTED 成功：协议见证保持 4、审计带 deferred=true、立刻锁定且可预览。
        var bound = selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED);
        assertThat(bound.selection().mode()).isEqualTo(WorkspaceSelection.Mode.SELECTED);
        assertThat(bound.version()).isEqualTo(1L);
        assertThat(bound.editable()).isFalse();
        assertThat(bound.deferredBindOnly()).isFalse();
        assertThat(conversations.workspaceProtocol(TENANT, agentId, conv.id())).isEqualTo(LocalProjectBinding.PROTOCOL);
        org.mockito.Mockito.verify(audit).append(eq(TENANT), eq(owner.principalId()), eq("WORKSPACE_SELECT"),
                eq("CONVERSATION"), eq(conv.id().toString()), eq("SUCCEEDED"),
                org.mockito.ArgumentMatchers.contains("deferred=true"));
        assertThat(previewService.listConversationFiles(owner, conv, "", 100).items())
                .extracting(WorkspacePreviewService.Item::path).containsExactly("guide.md");

        // 补绑后立即永久锁定，即使再次传入 ALLOWED 也拒绝改绑或清除。
        var afterBind = selections.describe(owner, conv, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED);
        assertThat(afterBind.editable()).isFalse();
        assertThat(afterBind.deferredBindOnly()).isFalse();
        assertThatThrownBy(() -> selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null), 1,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_CONFLICT));

        // 3. 空会话曾绑定后清空回 NONE（version=2）再发首条消息，依然允许中途首次补绑 IMPORTED 且保持协议 4。
        var convImport = saveProjectConversation(agentId, LocalProjectBinding.PROTOCOL);
        selections.update(owner, convImport, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0);
        var cleared = selections.update(owner, convImport, new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null), 1);
        assertThat(cleared.version()).isEqualTo(2L);
        conversations.append(TENANT, new ConversationMessageDraft(UUID.randomUUID(), TENANT, convImport.id(),
                MessageRole.USER, owner.displayName(), List.of(MessageContentBlock.text("首条消息")),
                UUID.randomUUID(), NOW));

        byte[] payload = "延迟补绑本机导入资料".getBytes(StandardCharsets.UTF_8);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        UUID batchId = UUID.randomUUID();
        var scope = new WorkspaceImportScope(TENANT, owner.principalId(), agentId);
        var file = new WorkspaceImportFile(UUID.randomUUID(), "single-note.md", payload.length, sha);
        var draft = WorkspaceImport.draft(batchId, scope, "single-note.md", List.of(file), NOW, NOW.plus(Duration.ofMinutes(30)));
        var limits = WorkspaceImportLimits.defaults();
        assertThat(importRows.reserve(draft, limits, NOW)).isTrue();
        var lease = importRows.acquire(scope, batchId, WorkspaceImportLease.Kind.UPLOAD, Duration.ofMinutes(1), NOW).orElseThrow();
        assertThat(importRows.stored(scope, batchId, file.id(), 1, lease.token(), NOW)).isPresent();
        assertThat(importRows.complete(scope, batchId, 2, lease.token(), limits, NOW)).isPresent();
        importRows.release(scope, batchId, lease.token());

        var deferredImportView = selections.describe(owner, convImport, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED);
        assertThat(deferredImportView.editable()).isTrue();
        assertThat(deferredImportView.deferredBindOnly()).isTrue();
        assertThat(deferredImportView.version()).isEqualTo(2L);

        var boundImport = selections.update(owner, convImport, new WorkspaceSelection(WorkspaceSelection.Mode.IMPORTED, batchId), 2,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED);
        assertThat(boundImport.selection().mode()).isEqualTo(WorkspaceSelection.Mode.IMPORTED);
        assertThat(boundImport.version()).isEqualTo(3L);
        assertThat(boundImport.editable()).isFalse();
        assertThat(conversations.workspaceProtocol(TENANT, agentId, convImport.id())).isEqualTo(LocalProjectBinding.PROTOCOL);

        // 4. 普通会话（协议 0）发消息后即使为 NONE 也严格锁定，不能借延迟补绑机制放宽。
        var ordinary = new Conversation(UUID.randomUUID(), TENANT, agentId, "普通会话", owner.principalId(), NOW, NOW);
        conversations.save(TENANT, ordinary);
        selections.update(owner, ordinary, new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null), 0);
        conversations.append(TENANT, new ConversationMessageDraft(UUID.randomUUID(), TENANT, ordinary.id(),
                MessageRole.USER, owner.displayName(), List.of(MessageContentBlock.text("普通首条消息")),
                UUID.randomUUID(), NOW));
        assertThat(selections.describe(owner, ordinary, () -> WorkspaceSelectionService.DeferredBindState.ALLOWED).editable()).isFalse();
        assertThatThrownBy(() -> selections.update(owner, ordinary, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 1,
                () -> WorkspaceSelectionService.DeferredBindState.ALLOWED))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_CONFLICT));
    }

    @Test
    void prepareForProject支持SELECTED与IMPORTED冻结恢复及清理且拒绝头降级运行() throws Exception {
        var conv = saveProjectConversation(agentId, LocalProjectBinding.PROTOCOL);
        var projectContext = projectContextFor(conv.id(), UUID.randomUUID());

        // 1. 项目 Run 无显式绑定返回 null，绝不回退 Agent 默认绑定。
        var plainRun = RunRecord.create(projectContext.binding().runId(), TENANT, agentId, owner.principalId(), "输入", NOW);
        when(runs.workspaceProtocol(TENANT, agentId, plainRun.id())).thenReturn(LocalProjectBinding.PROTOCOL);
        assertThat(contextService.prepareForProject(owner, plainRun, projectContext, false)).isNull();
        assertThat(checkpoints.hasAnyCheckpoints()).isFalse();

        // 2. 显式绑定 SELECTED：支持冻结、修改源文件后恢复原快照、审批续期及清理。
        selections.update(owner, conv, new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, catalogId), 0);
        UUID selectedRunId = UUID.randomUUID();
        var selectedProjectCtx = projectContextFor(conv.id(), selectedRunId);
        var selectedRun = RunRecord.create(selectedRunId, TENANT, agentId, owner.principalId(), "输入", NOW);
        when(runs.workspaceProtocol(TENANT, agentId, selectedRunId)).thenReturn(LocalProjectBinding.PROTOCOL);
        var runBinding = selections.forProjectConversation(owner, conv, agentId, selectedRunId);
        selections.saveRun(runBinding);

        var frozen = contextService.prepareForProject(owner, selectedRun, selectedProjectCtx, false);
        assertThat(frozen).isNotNull();
        assertThat(frozen.resources()).extracting(WorkspaceContextResource::path).containsExactly("guide.md");
        Files.writeString(root.resolve("extra/guide.md"), "改写后的正文");
        contextService.retainForProject(selectedRun, selectedProjectCtx, frozen);
        var restored = contextService.prepareForProject(owner, selectedRun, selectedProjectCtx, true);
        assertThat(restored).isEqualTo(frozen);
        contextService.cleanup(owner, selectedRun);
        assertThat(checkpoints.hasAnyCheckpoints()).isFalse();

        // 3. 显式绑定 IMPORTED（保持项目协议 4 不变）：冻结、续期、恢复与跨主体预览拒绝全部生效。
        var convImport = saveProjectConversation(agentId, LocalProjectBinding.PROTOCOL);
        byte[] payload = "本机导入项目外资料 api_key=import-secret".getBytes(StandardCharsets.UTF_8);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        UUID batchId = UUID.randomUUID();
        var scope = new WorkspaceImportScope(TENANT, owner.principalId(), agentId);
        var file = new WorkspaceImportFile(UUID.randomUUID(), "design/notes.md", payload.length, sha);
        var draft = WorkspaceImport.draft(batchId, scope, "设计笔记", List.of(file), NOW, NOW.plus(Duration.ofMinutes(30)));
        var limits = WorkspaceImportLimits.defaults();
        assertThat(importRows.reserve(draft, limits, NOW)).isTrue();
        var lease = importRows.acquire(scope, batchId, WorkspaceImportLease.Kind.UPLOAD, Duration.ofMinutes(1), NOW).orElseThrow();
        assertThat(importRows.stored(scope, batchId, file.id(), 1, lease.token(), NOW)).isPresent();
        var ready = importRows.complete(scope, batchId, 2, lease.token(), limits, NOW).orElseThrow();
        importRows.release(scope, batchId, lease.token());
        when(importStorage.readVerified(any(WorkspaceImport.class), eq(file))).thenAnswer(inv -> payload.clone());

        selections.update(owner, convImport, new WorkspaceSelection(WorkspaceSelection.Mode.IMPORTED, batchId), 0);
        assertThat(conversations.workspaceProtocol(TENANT, agentId, convImport.id())).isEqualTo(LocalProjectBinding.PROTOCOL);
        assertThat(previewService.readConversationFile(owner, convImport, "design/notes.md", 0, 1024).content())
                .contains("本机导入项目外资料").doesNotContain("import-secret");
        assertThatThrownBy(() -> previewService.readConversationFile(otherUser, convImport, "design/notes.md", 0, 1024))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.FORBIDDEN));

        UUID importRunId = UUID.randomUUID();
        var importProjectCtx = projectContextFor(convImport.id(), importRunId);
        var importRun = RunRecord.create(importRunId, TENANT, agentId, owner.principalId(), "输入", NOW);
        when(runs.workspaceProtocol(TENANT, agentId, importRunId)).thenReturn(LocalProjectBinding.PROTOCOL);
        var importRunBinding = selections.forProjectConversation(owner, convImport, agentId, importRunId);
        selections.saveRun(importRunBinding);

        var frozenImport = contextService.prepareForProject(owner, importRun, importProjectCtx, false);
        assertThat(frozenImport).isNotNull();
        assertThat(frozenImport.resources()).extracting(WorkspaceContextResource::path).containsExactly("design/notes.md");
        contextService.retainForProject(importRun, importProjectCtx, frozenImport);
        assertThat(contextService.prepareForProject(owner, importRun, importProjectCtx, true)).isEqualTo(frozenImport);
        contextService.cleanup(owner, importRun);

        // 4. 头字段降级（protocol=0 或 3）的项目 Run 必须被 prepareForProject 严格拒绝且不触碰检查点。
        UUID downgradedRunId = UUID.randomUUID();
        var downgradedCtx = projectContextFor(conv.id(), downgradedRunId);
        var downgradedRun = RunRecord.create(downgradedRunId, TENANT, agentId, owner.principalId(), "输入", NOW);
        var mockCheckpoints = mock(com.cmagent.core.repository.RuntimeCheckpointRepository.class);
        var strictService = new WorkspaceContextService(policy, mockCheckpoints, cipher, mapper, audit,
                Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(15), new WorkspaceContextFiles(List.of()));
        strictService.configureSelections(selections);
        when(runs.workspaceProtocol(TENANT, agentId, downgradedRunId)).thenReturn(0);
        assertThatThrownBy(() -> strictService.prepareForProject(owner, downgradedRun, downgradedCtx, false))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_CONTEXT_SNAPSHOT_UNAVAILABLE));
        verifyNoInteractions(mockCheckpoints);
    }

    private Conversation saveProjectConversation(UUID boundAgentId, int protocol) {
        var conv = new Conversation(UUID.randomUUID(), TENANT, boundAgentId, "项目会话", owner.principalId(), NOW, NOW);
        conversations.saveWithWorkspaceProtocol(TENANT, conv, protocol);
        return conv;
    }

    private ProjectRuntimeContext projectContextFor(UUID conversationId, UUID runId) {
        var binding = new LocalProjectBinding(TENANT, owner.principalId(), UUID.randomUUID(), agentId, conversationId, runId,
                UUID.randomUUID(), "a".repeat(64), "node-1", 1L, NOW);
        return new ProjectRuntimeContext(binding, Set.of(), OperationAuthorizationMode.ASK_ON_RISK);
    }

    private AgentDefinition agentDef(UUID id) {
        return new AgentDefinition(id, TENANT, "测试 Agent", "", "", UUID.randomUUID(), "fake",
                0.1, 4, true, List.of(), owner.principalId(), owner.principalId());
    }
}
