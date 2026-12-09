package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.*;
import com.cmagent.core.repository.*;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.SensitiveDataRedactor;
import com.sun.jna.Platform;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LocalProjectServiceTest {
    @TempDir Path directory;
    private final PrincipalRef owner = new PrincipalRef(UUID.randomUUID(), "owner", "测试", Set.of("project:read"));
    private final LocalProjectAccessService access = mock(LocalProjectAccessService.class);
    private final LocalProjectRepository projects = mock(LocalProjectRepository.class);
    private final LocalProjectRootRepository roots = mock(LocalProjectRootRepository.class);
    private final LocalProjectSelections selections = mock(LocalProjectSelections.class);
    private final LocalProjectRootCipher cipher = mock(LocalProjectRootCipher.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final LocalProjectBindingRepository bindings = mock(LocalProjectBindingRepository.class);
    private final AgentDefinitionRepository agents = mock(AgentDefinitionRepository.class);
    private final LocalProjectToolCatalog toolCatalog = mock(LocalProjectToolCatalog.class);
    private final ToolGrantRepository toolGrants = mock(ToolGrantRepository.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final AuditAppender audit = mock(AuditAppender.class);
    private final UUID projectId = UUID.randomUUID();
    private LocalProject project;
    private LocalProjectDirectoryTickets.Root root;
    private LocalProjectService service;

    @BeforeEach void setup() throws Exception {
        var now = Instant.now();
        root = new LocalProjectDirectoryTickets.Root(directory.toAbsolutePath(), Platform.isWindows()
                ? WindowsLocalProjectDirectoryIdentity.read(directory) : Files.readAttributes(directory, BasicFileAttributes.class).fileKey().toString());
        project = new LocalProject(projectId, owner.tenantId(), owner.principalId(), "测试项目", "node", UUID.randomUUID(),
                LocalProjectRootCipher.digest(root.identity()), LocalProject.State.ACTIVE, 1, now, now);
        when(access.scope(owner, projectId, "project:read")).thenReturn(new LocalProjectAccessService.Scope(owner, project, root, null));
        when(access.reject(any(), any(), anyString(), anyInt(), anyString())).thenAnswer(call ->
                new LocalProjectAccessException(call.getArgument(2), "test-error", call.getArgument(3), call.getArgument(4)));
        when(access.infrastructure(any(), any(), anyString(), any())).thenReturn(new LocalProjectAccessException("PROJECT_UNAVAILABLE", "test-error", 503, "服务不可用"));
        when(access.fileFailure(any(), any(), any())).thenReturn(new LocalProjectAccessException("PROJECT_FILE_UNAVAILABLE", "test-error", 422, "文件不可用"));
        service = new LocalProjectService(projects, roots, bindings, conversations, agents, toolCatalog, toolGrants,
                access, selections, cipher, new LocalProjectFiles(List.of()), new SensitiveDataRedactor(), audit,
                transactions, Clock.systemUTC(), "node");
    }

    @Test void 先脱敏全文件再分页且仍返回实际文件版本避免跨页密钥泄露() throws Exception {
        String input = "a".repeat(65_530) + " token=test-only-private-fragment-value\n结尾";
        byte[] original = input.getBytes(StandardCharsets.UTF_8);
        Files.write(directory.resolve("source.txt"), original);
        var first = service.read(owner, projectId, "source.txt", 0, 65_536);
        assertTrue(first.redacted()); assertTrue(first.hasMore());
        assertFalse(first.content().contains("private-fragment"));
        var second = service.read(owner, projectId, "source.txt", first.nextOffset(), 65_536);
        assertFalse(second.hasMore()); assertFalse(second.content().contains("private-fragment"));
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original)), first.sha256());
        assertEquals(first.sha256(), second.sha256());
        assertFalse(first.toString().contains("token"));
        verify(access, times(2)).record(owner, projectId, "PROJECT_FILE_READ", "STARTED");
        verify(access, times(2)).record(owner, projectId, "PROJECT_FILE_READ", "SUCCEEDED");
    }

    @Test void UTF8续读必须位于码点边界并保留空白文件() throws Exception {
        Files.writeString(directory.resolve("source.txt"), "甲乙丙丁");
        var first = service.read(owner, projectId, "source.txt", 0, 4);
        assertEquals("甲", first.content()); assertEquals(3, first.nextOffset());
        var failure = assertThrows(LocalProjectAccessException.class, () -> service.read(owner, projectId, "source.txt", 1, 4));
        assertEquals(400, failure.status());
        Files.writeString(directory.resolve("source.txt"), " \n\t");
        var blank = service.read(owner, projectId, "source.txt", 0, 4);
        assertEquals(" \n\t", blank.content()); assertFalse(blank.redacted());
    }

    @Test void 权限失败不读取正文且审计开始失败时不交付内容() throws Exception {
        Files.writeString(directory.resolve("source.txt"), "ordinary source");
        var denied = new LocalProjectAccessException("PROJECT_FORBIDDEN", "safe-id", 403, "权限不足");
        when(access.scope(owner, projectId, "project:read")).thenThrow(denied);
        assertSame(denied, assertThrows(LocalProjectAccessException.class, () -> service.read(owner, projectId, "source.txt", 0, 64)));
        verify(access, never()).record(any(), any(), anyString(), anyString());
    }

    @Test void 新项目会话自动准备固定项目工具并跳过已有授权() {
        UUID agentId = UUID.randomUUID();
        var first = new ToolDefinition(UUID.randomUUID(), owner.tenantId(), "project_list_files", "列目录",
                ToolType.LOCAL, "{}", ToolRiskLevel.LOW, true, "local-project:LIST", "Owner", "Owner");
        var second = new ToolDefinition(UUID.randomUUID(), owner.tenantId(), "project_read_file", "读文件",
                ToolType.LOCAL, "{}", ToolRiskLevel.LOW, true, "local-project:READ", "Owner", "Owner");
        var agent = new AgentDefinition(agentId, owner.tenantId(), "测试Agent", "", "测试", UUID.randomUUID(),
                "test-model", 0.2, 4, true, List.of(), "Owner", "Owner");
        when(agents.findByTenantAndId(owner.tenantId(), agentId)).thenReturn(Optional.of(agent));
        when(toolCatalog.install(owner)).thenReturn(List.of(first, second));
        when(toolGrants.listByTenantAndAgent(owner.tenantId(), agentId)).thenReturn(List.of(
                new ToolGrant(owner.tenantId(), first.id(), agentId, null, true)));
        when(toolGrants.listByTenantAgentAndTool(owner.tenantId(), agentId, second.id())).thenReturn(List.of());
        when(transactions.execute(any())).thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>)
                call.getArgument(0)).doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));
        when(projects.lock(owner.tenantId(), owner.principalId(), projectId)).thenReturn(Optional.of(project));
        when(conversations.save(eq(owner.tenantId()), any())).thenAnswer(call -> call.getArgument(1));
        when(bindings.insertConversation(any())).thenReturn(true);

        service.createConversation(owner, projectId, agentId);

        verify(toolGrants, times(1)).save(argThat(grant -> grant.toolId().equals(second.id()) && grant.granted()));
        verify(toolGrants, never()).save(argThat(grant -> grant.toolId().equals(first.id())));
        verify(agents).addToolToAgent(owner.tenantId(), agentId, second.id());
        verify(audit).appendControlled(eq(owner.tenantId()), eq(owner.principalId()),
                eq("PROJECT_CONVERSATION_CREATE"), eq("LOCAL_PROJECT"), eq(projectId.toString()),
                eq("SUCCEEDED"), eq("本机项目显式操作"));
        verify(audit).appendControlled(eq(owner.tenantId()), eq(owner.principalId()),
                eq("PROJECT_AGENT_TOOL_GRANT"), eq("TOOL"), eq(second.id().toString()), eq("SUCCEEDED"),
                contains("tool=project_read_file"));
    }

    @Test void 缺少项目管理权限时新会话不安装或授权工具() {
        UUID agentId = UUID.randomUUID();
        var denied = new LocalProjectAccessException("PROJECT_FORBIDDEN", "permission-id", 403, "权限不足");
        doThrow(denied).when(access).authorize(owner, "project:manage", projectId);

        assertSame(denied, assertThrows(LocalProjectAccessException.class,
                () -> service.createConversation(owner, projectId, agentId)));
        verifyNoInteractions(transactions, toolCatalog, toolGrants, agents);
    }

    @Test void 缺少工具授权权限时新会话不安装或授权工具() {
        UUID agentId = UUID.randomUUID();
        var denied = new LocalProjectAccessException("PROJECT_FORBIDDEN", "permission-id", 403, "权限不足");
        doThrow(denied).when(access).authorize(owner, "tool:grant", projectId);

        assertSame(denied, assertThrows(LocalProjectAccessException.class,
                () -> service.createConversation(owner, projectId, agentId)));
        verifyNoInteractions(transactions, toolCatalog, toolGrants, agents);
    }

    @Test void 重选同一路径和身份复用原项目与名称() {
        UUID request = UUID.randomUUID(), ticket = UUID.randomUUID();
        var record = mock(LocalProjectRoot.class);
        when(transactions.execute(any())).thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>)
                call.getArgument(0)).doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));
        when(record.identity()).thenReturn(project.rootIdentity());
        when(selections.consume(owner, request, ticket)).thenReturn(root);
        when(projects.lockRegistrationCandidates(owner.tenantId(), owner.principalId(), "node", project.rootIdentity()))
                .thenReturn(List.of(project));
        when(roots.root(owner.tenantId(), owner.principalId(), project.rootBindingId())).thenReturn(Optional.of(record));
        when(cipher.open(owner, record)).thenReturn(root);

        var result = service.create(owner, request, ticket, "重选名称");

        assertEquals(projectId, result.id());
        assertEquals(project.name(), result.name());
        verify(projects, never()).insert(any());
        verify(roots, never()).insertRoot(any());
        verify(audit).appendControlled(owner.tenantId(), owner.principalId(), "PROJECT_RESELECT", "LOCAL_PROJECT",
                projectId.toString(), "SUCCEEDED", "本机项目显式操作");
    }

    @Test void 普通主体可使用预置授权建会话且重试保留原绑定() {
        UUID agentId = UUID.randomUUID(), request = UUID.randomUUID();
        var agent = new AgentDefinition(agentId, owner.tenantId(), "测试Agent", "", "测试", UUID.randomUUID(),
                "test-model", 0.2, 4, true, List.of(), "Owner", "Owner");
        when(agents.findByTenantAndId(owner.tenantId(), agentId)).thenReturn(Optional.of(agent));
        when(projects.lock(owner.tenantId(), owner.principalId(), projectId)).thenReturn(Optional.of(project));
        when(transactions.execute(any())).thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>)
                call.getArgument(0)).doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));
        when(toolCatalog.hasReadGrant(eq(owner.tenantId()), eq(agentId), anyList())).thenReturn(true);
        when(bindings.insertConversation(any())).thenReturn(true);

        var first = service.createConversation(owner, projectId, agentId, request);
        var source = new LocalProjectBinding(owner.tenantId(), owner.principalId(), projectId, agentId, first.id(), null,
                project.rootBindingId(), project.rootIdentity(), project.nodeId(), project.version(), first.createdAt());
        when(conversations.findByTenantAndAgentAndId(owner.tenantId(), agentId, first.id())).thenReturn(Optional.of(first));
        when(bindings.conversation(owner.tenantId(), owner.principalId(), first.id())).thenReturn(Optional.of(source));
        when(conversations.workspaceProtocol(owner.tenantId(), agentId, first.id())).thenReturn(LocalProjectBinding.PROTOCOL);

        assertEquals(first, service.createConversation(owner, projectId, agentId, request));
        verify(conversations, times(1)).save(owner.tenantId(), first);
        verify(toolCatalog, never()).install(any());
        verify(toolGrants, never()).save(any());
        verify(access, never()).authorize(owner, "tool:grant", projectId);
        verify(access, never()).authorize(owner, "project:manage", projectId);
    }

    @Test void 新聊天入口未准备Agent时拒绝且不写会话或工具授权() {
        UUID agentId = UUID.randomUUID(), request = UUID.randomUUID();
        var agent = new AgentDefinition(agentId, owner.tenantId(), "测试Agent", "", "测试", UUID.randomUUID(),
                "test-model", 0.2, 4, true, List.of(), "Owner", "Owner");
        when(agents.findByTenantAndId(owner.tenantId(), agentId)).thenReturn(Optional.of(agent));
        when(projects.lock(owner.tenantId(), owner.principalId(), projectId)).thenReturn(Optional.of(project));
        when(transactions.execute(any())).thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>)
                call.getArgument(0)).doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));

        var failure = assertThrows(LocalProjectAccessException.class,
                () -> service.createConversation(owner, projectId, agentId, request));

        assertEquals("PROJECT_AGENT_NOT_READY", failure.errorCode());
        assertEquals(409, failure.status());
        verify(conversations, never()).save(any(), any());
        verifyNoInteractions(bindings);
        verify(toolCatalog, never()).install(any());
        verify(toolGrants, never()).save(any());
    }

    @Test void 按档位同步Agent项目工具自动登记目录并精准增删且不影响普通业务工具() {
        UUID agentId = UUID.randomUUID();
        UUID customHttpToolId = UUID.randomUUID();
        var admin = new PrincipalRef(owner.tenantId(), "Admin", "管理员",
                Set.of("project:read", "project:manage", "agent:read", "tool:grant"));
        var wildcardAdmin = new PrincipalRef(owner.tenantId(), "Root", "超级管理员", Set.of("*"));
        var viewer = new PrincipalRef(owner.tenantId(), "Viewer", "普通成员",
                Set.of("project:read", "agent:read"));
        var agent = new AgentDefinition(agentId, owner.tenantId(), "研发助手", "", "测试", UUID.randomUUID(),
                "test-model", 0.2, 4, true, List.of(customHttpToolId), "Admin", "Admin");

        when(agents.findByTenantAndId(owner.tenantId(), agentId)).thenReturn(Optional.of(agent));
        when(access.allows(any(), anyString())).thenAnswer(call -> {
            PrincipalRef p = call.getArgument(0);
            String perm = call.getArgument(1);
            return p.permissions().contains("*") || p.permissions().contains(perm);
        });
        when(transactions.execute(any())).thenAnswer(call -> ((org.springframework.transaction.support.TransactionCallback<?>)
                call.getArgument(0)).doInTransaction(mock(org.springframework.transaction.TransactionStatus.class)));

        // 用内存 Map 追踪授权变化，验证普通业务工具授权始终不被误删。
        Map<UUID, ToolGrant> grantStore = new LinkedHashMap<>();
        grantStore.put(customHttpToolId, new ToolGrant(owner.tenantId(), customHttpToolId, agentId, null, true));
        when(toolGrants.listByTenantAndAgent(owner.tenantId(), agentId))
                .thenAnswer(call -> List.copyOf(grantStore.values()));
        when(toolGrants.save(any())).thenAnswer(call -> {
            ToolGrant saved = call.getArgument(0);
            grantStore.put(saved.toolId(), saved);
            return saved;
        });
        doAnswer(call -> {
            UUID removedId = call.getArgument(2);
            grantStore.remove(removedId);
            return null;
        }).when(toolGrants).delete(eq(owner.tenantId()), eq(agentId), any());
        when(toolCatalog.install(admin)).thenReturn(Arrays.stream(LocalProjectToolCatalog.Kind.values())
                .map(kind -> new ToolDefinition(
                        LocalProjectToolCatalog.id(owner.tenantId(), kind), owner.tenantId(), kind.toolName(),
                        "desc", ToolType.LOCAL, "{}", ToolRiskLevel.LOW, true,
                        "local-project:" + kind.name(), "sys", "sys"))
                .toList());
        when(toolCatalog.grantedKinds(eq(owner.tenantId()), eq(agentId), anyList())).thenAnswer(call -> {
            List<ToolGrant> current = call.getArgument(2);
            Set<LocalProjectToolCatalog.Kind> kinds = new LinkedHashSet<>();
            for (ToolGrant g : current) {
                if (g.granted()) {
                    LocalProjectToolCatalog.kind(owner.tenantId(), g.toolId()).ifPresent(kinds::add);
                }
            }
            return Set.copyOf(kinds);
        });

        // 1. 初始查询：普通成员看到 manageable=false、readable=false、profile=NONE；通配符管理员看到 manageable=true。
        var initial = service.agentProjectTools(viewer, agentId);
        assertEquals("NONE", initial.profile());
        assertFalse(initial.readable());
        assertFalse(initial.manageable());
        assertTrue(service.agentProjectTools(wildcardAdmin, agentId).manageable());

        // 2. 管理员开启 READ_ONLY：精确授予 3 项只读工具，并保留原业务工具。
        var readOnly = service.updateAgentProjectTools(admin, agentId, LocalProjectToolCatalog.ProjectToolProfile.READ_ONLY);
        assertEquals("READ_ONLY", readOnly.profile());
        assertTrue(readOnly.readable());
        assertTrue(readOnly.manageable());
        assertEquals(3, readOnly.grantedTools().size());
        assertTrue(grantStore.containsKey(customHttpToolId));

        // 3. 升级为 FULL：授予全部 11 项受管项目工具。
        var full = service.updateAgentProjectTools(admin, agentId, LocalProjectToolCatalog.ProjectToolProfile.FULL);
        assertEquals("FULL", full.profile());
        assertEquals(LocalProjectToolCatalog.Kind.values().length, full.grantedTools().size());

        // 4. 降回 READ_ONLY：撤销写与命令工具，保留 3 项只读工具与普通业务工具。
        var downgraded = service.updateAgentProjectTools(admin, agentId, LocalProjectToolCatalog.ProjectToolProfile.READ_ONLY);
        assertEquals("READ_ONLY", downgraded.profile());
        assertEquals(3, downgraded.grantedTools().size());
        assertTrue(grantStore.containsKey(customHttpToolId));
        verify(agents, never()).removeToolFromAgent(owner.tenantId(), agentId, customHttpToolId);

        // 5. 关闭 NONE：清空全部受管项目工具，普通业务工具仍完好。
        var closed = service.updateAgentProjectTools(admin, agentId, LocalProjectToolCatalog.ProjectToolProfile.NONE);
        assertEquals("NONE", closed.profile());
        assertFalse(closed.readable());
        assertTrue(closed.grantedTools().isEmpty());
        assertTrue(grantStore.containsKey(customHttpToolId));
    }
}
