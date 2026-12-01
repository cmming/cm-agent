package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.ChatSourceKind;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.WorkspaceBinding;
import com.cmagent.core.domain.WorkspaceContextResource;
import com.cmagent.core.domain.WorkspaceImport;
import com.cmagent.core.domain.WorkspaceImportFile;
import com.cmagent.core.domain.WorkspaceImportLease;
import com.cmagent.core.domain.WorkspaceImportLimits;
import com.cmagent.core.domain.WorkspaceImportScope;
import com.cmagent.core.domain.WorkspaceSelection;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.runtime.WorkspaceContextException;
import com.cmagent.core.runtime.WorkspaceImportStorage;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.WorkspaceContextProperties;
import com.cmagent.server.security.SensitiveDataRedactor;
import com.cmagent.server.store.InMemoryConversationStore;
import com.cmagent.server.store.InMemoryWorkspaceImportRepository;
import com.cmagent.server.store.InMemoryWorkspaceSelectionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 覆盖普通会话参考资料只读列表、搜索、脱敏分页预览与安全边界的核心服务单测。 */
class WorkspacePreviewServiceTest {
    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");

    private Path root;
    private WorkspaceContextProperties policy;
    private InMemoryWorkspaceSelectionRepository selectionRows;
    private InMemoryWorkspaceImportRepository importRows;
    private AgentDefinitionRepository agents;
    private InMemoryConversationStore conversations;
    private WorkspaceSelectionService selections;
    private AuditAppender audit;
    private WorkspaceImportStorage storage;
    private WorkspacePreviewService service;
    private PrincipalRef owner;
    private PrincipalRef otherUser;
    private UUID agentId;

    @BeforeEach
    void setUp() throws Exception {
        root = Files.createTempDirectory("cm-agent-preview-unit-");
        WorkspaceContextServiceTest.privateDirectory(root);
        Path corpus = root.resolve("tenant-a/guide");
        Files.createDirectories(corpus.resolve("docs"));
        Files.writeString(corpus.resolve("README.md"),
                "第一行说明\nBearer secret-jwt-token-123\napi_key=super-secret-value\n访问 https://internal.example.invalid/secret\n中文多字节尾巴");
        Files.writeString(corpus.resolve("docs/spec.md"), "规范正文内容");
        // 故意写入未声明文件，验证列表、搜索与预览均绝不会暴露未声明对象。
        Files.writeString(corpus.resolve("undeclared.txt"), "不能暴露的未声明正文");

        owner = new PrincipalRef(TENANT, "owner-a", "拥有者", Set.of("agent:read", "agent:run"));
        otherUser = new PrincipalRef(TENANT, "other-b", "同租户他人", Set.of("agent:read", "agent:run"));
        agentId = UUID.randomUUID();

        policy = new WorkspaceContextProperties();
        policy.setEnabled(true);
        policy.setRootDirectory(root.toString());
        policy.setBindings(List.of(new WorkspaceContextProperties.Binding(
                TENANT, agentId, "tenant-a/guide", List.of("README.md", "docs/spec.md"))));

        selectionRows = new InMemoryWorkspaceSelectionRepository();
        importRows = new InMemoryWorkspaceImportRepository();
        agents = mock(AgentDefinitionRepository.class);
        var agentDef = new AgentDefinition(agentId, TENANT, "预览测试 Agent", "", "",
                UUID.randomUUID(), "fake", 0, 4, true, List.of(), owner.principalId(), owner.principalId());
        when(agents.findByTenantAndId(TENANT, agentId)).thenReturn(Optional.of(agentDef));
        conversations = new InMemoryConversationStore(selectionRows);
        audit = mock(AuditAppender.class);
        selections = new WorkspaceSelectionService(policy, selectionRows, conversations, conversations, audit, agents);
        storage = mock(WorkspaceImportStorage.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<WorkspaceImportStorage> storageProvider = mock(ObjectProvider.class);
        when(storageProvider.getIfAvailable()).thenReturn(storage);

        service = new WorkspacePreviewService(
                policy, selectionRows, importRows, storageProvider, agents, conversations,
                selections, new SensitiveDataRedactor(), audit,
                Clock.fixed(NOW, ZoneOffset.UTC), new WorkspaceContextFiles(List.of()));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (root != null && Files.exists(root)) {
            try (var walk = Files.walk(root)) {
                walk.sorted((a, b) -> b.compareTo(a)).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception ignored) {}
                });
            }
        }
    }

    @Test
    void 默认映射支持虚拟子目录浏览文件名搜索脱敏与多字节分页且不暴露未声明文件() {
        var conversation = saveConversation(owner.principalId(), ChatSourceKind.AGENT);

        var rootTree = service.listConversationFiles(owner, conversation, "", 100);
        assertThat(rootTree.items()).extracting(WorkspacePreviewService.Item::kind, WorkspacePreviewService.Item::path)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("DIRECTORY", "docs"),
                        org.assertj.core.groups.Tuple.tuple("FILE", "README.md"));
        assertThat(rootTree.items()).noneMatch(item -> item.path().contains("undeclared"));

        var subTree = service.listConversationFiles(owner, conversation, "docs", 100);
        assertThat(subTree.items()).extracting(WorkspacePreviewService.Item::name, WorkspacePreviewService.Item::path)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("spec.md", "docs/spec.md"));

        var search = service.searchConversationFiles(owner, conversation, "SPEC");
        assertThat(search.matches()).extracting(WorkspacePreviewService.Match::path).containsExactly("docs/spec.md");
        assertThat(search.matches().getFirst().toString()).doesNotContain("docs/spec.md");

        // 以极小分页窗口循环读取完整内容，验证中文 UTF-8 码点不被切断、敏感片段已脱敏且摘要稳定。
        var combined = new StringBuilder();
        int offset = 0;
        String sha = null;
        boolean redacted = false;
        while (true) {
            var chunk = service.readConversationFile(owner, conversation, "README.md", offset, 18);
            assertThat(chunk.toString()).doesNotContain("第一行说明").doesNotContain("secret-jwt-token");
            if (sha == null) sha = chunk.sha256();
            else assertThat(chunk.sha256()).isEqualTo(sha);
            redacted |= chunk.redacted();
            combined.append(chunk.content());
            if (!chunk.hasMore()) {
                assertThat(chunk.nextOffset()).isEqualTo(chunk.totalBytes());
                break;
            }
            assertThat(chunk.nextOffset()).isGreaterThan(offset);
            offset = chunk.nextOffset();
        }
        assertThat(redacted).isTrue();
        assertThat(combined.toString())
                .contains("第一行说明", "中文多字节尾巴", "<已脱敏>")
                .doesNotContain("secret-jwt-token-123", "super-secret-value", "internal.example.invalid");

        assertThatThrownBy(() -> service.readConversationFile(owner, conversation, "undeclared.txt", 0, 1024))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_NOT_FOUND));
        assertThatThrownBy(() -> service.readConversationFile(owner, conversation, "../README.md", 0, 1024))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_INVALID));
    }

    @Test
    void 登记目录在绑定后变更或停用时拒绝读取且NONE模式返回空清单() {
        UUID entryId = UUID.randomUUID();
        var entry = new WorkspaceContextProperties.Entry(
                entryId, "产品规范", TENANT, List.of(agentId), "tenant-a/guide", List.of("docs/spec.md"), true);
        policy.setCatalog(List.of(entry));

        // 草稿态预览登记目录正常可用。
        var draftTree = service.listDraftFiles(owner, agentId, "SELECTED", entryId.toString(), "", 100);
        assertThat(draftTree.items()).extracting(WorkspacePreviewService.Item::path).containsExactly("docs");
        assertThat(service.readDraftFile(owner, agentId, "SELECTED", entryId.toString(), "docs/spec.md", 0, 1024).content())
                .isEqualTo("规范正文内容");
        // 草稿态拒绝 IMPORTED。
        assertThatThrownBy(() -> service.listDraftFiles(owner, agentId, "IMPORTED", entryId.toString(), "", 100))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_SELECTION_INVALID));

        // 会话绑定 SELECTED 后，管理员改动声明文件集合导致摘要变化 -> 必须拒绝而非静默读新集合。
        var conv = saveConversation(owner.principalId(), ChatSourceKind.AGENT);
        String digest = selections.digest(entry.binding(agentId));
        selectionRows.saveConversation(new WorkspaceBinding(
                TENANT, agentId, conv.id(), new WorkspaceSelection(WorkspaceSelection.Mode.SELECTED, entryId),
                digest, "产品规范", "tenant-a/guide", 1, owner.principalId(), NOW, NOW), 0);
        assertThat(service.readConversationFile(owner, conv, "docs/spec.md", 0, 1024).content()).isEqualTo("规范正文内容");

        policy.setCatalog(List.of(new WorkspaceContextProperties.Entry(
                entryId, "产品规范", TENANT, List.of(agentId), "tenant-a/guide", List.of("README.md"), true)));
        assertThatThrownBy(() -> service.listConversationFiles(owner, conv, "", 100))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_UNAVAILABLE));

        // NONE 模式返回空列表，读取文本返回 404。
        var noneConv = saveConversation(owner.principalId(), ChatSourceKind.AGENT);
        selectionRows.saveConversation(new WorkspaceBinding(
                TENANT, agentId, noneConv.id(), new WorkspaceSelection(WorkspaceSelection.Mode.NONE, null),
                "", "不使用工作区", "", 1, owner.principalId(), NOW, NOW), 0);
        assertThat(service.listConversationFiles(owner, noneConv, "", 100).items()).isEmpty();
        assertThatThrownBy(() -> service.readConversationFile(owner, noneConv, "README.md", 0, 1024))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_NOT_FOUND));
    }

    @Test
    void 导入快照仅原主体可预览使用短期租约并在撤销或项目会话时拒绝() throws Exception {
        byte[] payload = "导入文档正文 password=top-secret-pw".getBytes(StandardCharsets.UTF_8);
        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
        UUID batchId = UUID.randomUUID();
        var scope = new WorkspaceImportScope(TENANT, owner.principalId(), agentId);
        var file = new WorkspaceImportFile(UUID.randomUUID(), "notes/plan.md", payload.length, sha);
        var draft = WorkspaceImport.draft(batchId, scope, "本机笔记", List.of(file), NOW, NOW.plus(Duration.ofHours(1)));
        var limits = WorkspaceImportLimits.defaults();
        assertThat(importRows.reserve(draft, limits, NOW)).isTrue();
        var uploadLease = importRows.acquire(scope, batchId, WorkspaceImportLease.Kind.UPLOAD, Duration.ofMinutes(1), NOW).orElseThrow();
        assertThat(importRows.stored(scope, batchId, file.id(), 1, uploadLease.token(), NOW)).isPresent();
        var ready = importRows.complete(scope, batchId, 2, uploadLease.token(), limits, NOW).orElseThrow();
        importRows.release(scope, batchId, uploadLease.token());

        var conv = saveConversation(owner.principalId(), ChatSourceKind.AGENT);
        conversations.updateWorkspaceProtocol(TENANT, agentId, conv.id(), 3);
        selectionRows.saveConversation(new WorkspaceBinding(
                TENANT, agentId, conv.id(), new WorkspaceSelection(WorkspaceSelection.Mode.IMPORTED, batchId),
                ready.manifestDigest(), "本机笔记", "", 1, owner.principalId(), NOW, NOW), 0);
        when(storage.readVerified(any(WorkspaceImport.class), eq(file))).thenAnswer(inv -> payload.clone());

        // 原主体可列表、搜索与脱敏预览。
        var tree = service.listConversationFiles(owner, conv, "notes", 100);
        assertThat(tree.items()).extracting(WorkspacePreviewService.Item::path, WorkspacePreviewService.Item::sizeBytes)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("notes/plan.md", (long) payload.length));
        var text = service.readConversationFile(owner, conv, "notes/plan.md", 0, 1024);
        assertThat(text.redacted()).isTrue();
        assertThat(text.content()).contains("导入文档正文", "password=<已脱敏>").doesNotContain("top-secret-pw");

        // 同租户非原主体必须被拒绝并记录严格审计。
        assertThatThrownBy(() -> service.readConversationFile(otherUser, conv, "notes/plan.md", 0, 1024))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.FORBIDDEN));
        verify(audit).appendControlled(eq(TENANT), eq(otherUser.principalId()), eq("WORKSPACE_PREVIEW_READ_DENIED"),
                eq("CONVERSATION"), eq(conv.id().toString()), eq("DENIED"), contains("FORBIDDEN"));

        // 撤销批次后立即拒绝预览，且此前读租约已释放使 GC 租约可正常获取。
        importRows.revoke(scope, batchId, ready.version(), NOW);
        var gcLease = importRows.acquire(scope, batchId, WorkspaceImportLease.Kind.GC, Duration.ofMinutes(1), NOW);
        assertThat(gcLease).isPresent();
        importRows.release(scope, batchId, gcLease.get().token());
        assertThatThrownBy(() -> service.listConversationFiles(owner, conv, "", 100))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_CONTEXT_REVOKED));

        // 项目会话不能借道普通参考资料预览接口。
        var projectConv = saveConversation(owner.principalId(), ChatSourceKind.LOCAL_PROJECT);
        assertThatThrownBy(() -> service.listConversationFiles(owner, projectConv, "", 100))
                .isInstanceOfSatisfying(WorkspaceContextException.class,
                        ex -> assertThat(ex.code()).isEqualTo(ApiErrorCode.WORKSPACE_UNAVAILABLE));
    }

    private Conversation saveConversation(String creator, ChatSourceKind sourceKind) {
        UUID boundAgent = sourceKind == ChatSourceKind.AGENT ? agentId : null;
        UUID projectId = sourceKind == ChatSourceKind.AGENT ? null : UUID.randomUUID();
        var conversation = new Conversation(UUID.randomUUID(), TENANT, boundAgent, "测试会话", creator, NOW, NOW, sourceKind, projectId);
        conversations.save(TENANT, conversation);
        return conversation;
    }
}
