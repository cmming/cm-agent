package com.cmagent.server.runtime;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.domain.AgentDefinition;
import com.cmagent.core.domain.AgentRunResult;
import com.cmagent.core.domain.Conversation;
import com.cmagent.core.domain.ConversationMessageDraft;
import com.cmagent.core.domain.ConversationPageRequest;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessageRole;
import com.cmagent.core.domain.RunPageRequest;
import com.cmagent.core.domain.RunQueryFilter;
import com.cmagent.core.domain.RunRecord;
import com.cmagent.core.domain.RunStatus;
import com.cmagent.core.repository.AgentDefinitionRepository;
import com.cmagent.core.security.AuthorizationDecision;
import com.cmagent.core.security.PermissionEvaluator;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.security.JwtService;
import com.cmagent.server.security.SensitiveDataRedactor;
import com.cmagent.server.service.SkillLoadQueryService;
import com.cmagent.server.store.InMemoryConversationStore;
import com.cmagent.server.store.InMemoryPlatformStore;
import com.cmagent.server.store.InMemoryWorkspaceSelectionRepository;
import com.cmagent.server.web.AuditController;
import com.cmagent.server.web.RunController;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class P1ConversationAuditRunTest {

    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final UUID TENANT_B = UUID.fromString("00000000-0000-0000-0000-000000000022");
    private static final UUID AGENT_A = UUID.fromString("00000000-0000-0000-0000-000000000111");

    @Test
    void 会话重命名软删除与服务端关键字搜索遵循归属隔离与活动运行保护() {
        InMemoryWorkspaceSelectionRepository selections = new InMemoryWorkspaceSelectionRepository();
        InMemoryPlatformStore[] storeRef = new InMemoryPlatformStore[1];
        InMemoryConversationStore conversationStore = new InMemoryConversationStore(selections, () -> storeRef[0]);
        InMemoryPlatformStore platformStore = new InMemoryPlatformStore(selections, conversationStore);
        storeRef[0] = platformStore;

        AgentDefinitionRepository agentRepo = mock(AgentDefinitionRepository.class);
        AgentDefinition agent = new AgentDefinition(AGENT_A, TENANT_A, "运维助手", "", "sys",
                UUID.randomUUID(), "qwen-plus", 0.2, 6, true, List.of(), "alice", "alice");
        when(agentRepo.findByTenantAndId(TENANT_A, AGENT_A)).thenReturn(Optional.of(agent));

        RunExecutionService executionService = mock(RunExecutionService.class);
        when(executionService.controls()).thenReturn(new RunControlRegistry());
        ToolApprovalService approvalService = mock(ToolApprovalService.class);
        doNothing().when(approvalService).requireNoPending(any(), any(), any());

        SensitiveDataRedactor redactor = new SensitiveDataRedactor();
        AuditAppender auditAppender = new AuditAppender(platformStore, redactor);
        RunPersistenceService runPersistenceService = new RunPersistenceService(
                platformStore, platformStore, auditAppender, redactor, null);
        ConversationService service = new ConversationService(
                conversationStore, conversationStore, agentRepo, platformStore,
                runPersistenceService, executionService, approvalService,
                new ConversationPromptComposer(), redactor, null);

        PrincipalRef alice = new PrincipalRef(TENANT_A, "alice", "Alice", Set.of("agent:read", "agent:run"));
        PrincipalRef bob = new PrincipalRef(TENANT_A, "bob", "Bob", Set.of("agent:read", "agent:run"));
        PrincipalRef manager = new PrincipalRef(TENANT_A, "mgr", "Manager", Set.of("agent:read", "agent:run", "agent:write"));
        PrincipalRef otherTenant = new PrincipalRef(TENANT_B, "alice", "AliceB", Set.of("agent:read", "agent:run", "agent:write"));

        Conversation c1 = service.create(alice, AGENT_A);
        Conversation c2 = service.create(alice, AGENT_A);
        conversationStore.append(TENANT_A, new ConversationMessageDraft(
                UUID.randomUUID(), TENANT_A, c1.id(), MessageRole.USER, "Alice",
                List.of(MessageContentBlock.text("排查 PostgreSQL 连接池超时问题")), null, Instant.now()));
        conversationStore.append(TENANT_A, new ConversationMessageDraft(
                UUID.randomUUID(), TENANT_A, c2.id(), MessageRole.USER, "Alice",
                List.of(MessageContentBlock.text("整理发布检查单")), null, Instant.now()));

        // 1. 重命名：创建者与管理员允许，非创建者无 agent:write 被拒绝，跨租户 404
        Conversation renamed = service.rename(alice, c1.id(), "数据库连接排障记录");
        assertThat(renamed.title()).isEqualTo("数据库连接排障记录");
        assertThatThrownBy(() -> service.rename(bob, c1.id(), "越权改名"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.rename(otherTenant, c1.id(), "跨租户改名"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(service.rename(manager, c1.id(), "管理员修正标题").title()).isEqualTo("管理员修正标题");

        // 2. 服务端关键字搜索：同时匹配标题与历史消息正文，跨租户不可见
        assertThat(service.searchStandalone(alice, "PostgreSQL", 20))
                .extracting(Conversation::id)
                .containsExactly(c1.id());
        assertThat(service.searchStandalone(alice, "管理员修正", 20))
                .extracting(Conversation::id)
                .containsExactly(c1.id());
        assertThat(service.searchStandalone(otherTenant, "PostgreSQL", 20)).isEmpty();

        // 3. 活动运行保护：会话存在 RUNNING Run 时拒绝软删除（RUN_CONTROL_CONFLICT）
        UUID activeRunId = UUID.randomUUID();
        platformStore.save(TENANT_A, RunRecord.create(activeRunId, TENANT_A, AGENT_A, "alice", "执行任务", Instant.now()));
        conversationStore.append(TENANT_A, new ConversationMessageDraft(
                UUID.randomUUID(), TENANT_A, c1.id(), MessageRole.USER, "Alice",
                List.of(MessageContentBlock.text("执行任务")), activeRunId, Instant.now()));
        assertThatThrownBy(() -> service.delete(alice, c1.id()))
                .isInstanceOf(RunControlException.class)
                .satisfies(e -> assertThat(((RunControlException) e).errorCode()).isEqualTo(ApiErrorCode.RUN_CONTROL_CONFLICT));

        // 4. 结束运行后可正常软删除，且删除后列表、详情、搜索均不可见
        platformStore.complete(TENANT_A, activeRunId, RunStatus.SUCCEEDED, "完成", "", Instant.now().plusSeconds(1), 50, 20, 70);
        service.delete(alice, c1.id());
        assertThat(conversationStore.findByTenantAndId(TENANT_A, c1.id())).isEmpty();
        assertThat(service.listStandalone(alice, new ConversationPageRequest(20, null, null)))
                .extracting(Conversation::id)
                .containsExactly(c2.id());
        assertThat(service.searchStandalone(alice, "PostgreSQL", 20)).isEmpty();

        // 5. 待审批保护：存在 PENDING 审批时拒绝删除
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "当前会话有待审批操作"))
                .when(approvalService).requireNoPending(eq(alice), eq(AGENT_A), eq(c2.id()));
        assertThatThrownBy(() -> service.delete(alice, c2.id()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void 审计日志与运行记录支持组合筛选分页并持久化Token与耗时() {
        InMemoryPlatformStore store = new InMemoryPlatformStore();
        SensitiveDataRedactor redactor = new SensitiveDataRedactor();
        AuditAppender auditAppender = new AuditAppender(store, redactor);
        PermissionEvaluator allowAll = (principal, permission) -> AuthorizationDecision.allow();

        Instant t1 = Instant.parse("2026-11-25T08:00:00Z");
        Instant t2 = Instant.parse("2026-11-25T08:05:00Z");
        Instant t3 = Instant.parse("2026-11-25T08:10:00Z");

        store.append(new AuditEvent(UUID.randomUUID(), TENANT_A, "admin", "AGENT_RUN", "RUN", "run-1", "SUCCEEDED", "成功", t1));
        store.append(new AuditEvent(UUID.randomUUID(), TENANT_A, "admin", "MODEL_CONFIG_TEST_CONNECTION", "MODEL_CONFIG", "cfg-1", "FAILED", "认证失败 err-target", t2));
        store.append(new AuditEvent(UUID.randomUUID(), TENANT_A, "ops", "MODEL_CONFIG_TEST_CONNECTION", "MODEL_CONFIG", "cfg-2", "FAILED", "超时 err-target", t3));
        store.append(new AuditEvent(UUID.randomUUID(), TENANT_B, "admin", "MODEL_CONFIG_TEST_CONNECTION", "MODEL_CONFIG", "cfg-b", "FAILED", "跨租户 err-target", t3));

        Authentication authA = authentication(TENANT_A, "admin", Set.of("audit:read", "agent:read"));
        AuditController auditController = new AuditController(store, allowAll, auditAppender, redactor);

        AuditController.AuditPage page1 = auditController.list(
                authA, 1, null, "FAILED", "MODEL_CONFIG_TEST_CONNECTION", null, "err-target",
                "2026-11-25T08:00:00Z", "2026-11-25T08:15:00Z");
        assertThat(page1.items()).hasSize(1);
        assertThat(page1.items().getFirst().resourceId()).isEqualTo("cfg-2");
        assertThat(page1.nextCursor()).isNotBlank();

        AuditController.AuditPage page2 = auditController.list(
                authA, 1, page1.nextCursor(), "FAILED", "MODEL_CONFIG_TEST_CONNECTION", null, "err-target",
                "2026-11-25T08:00:00Z", "2026-11-25T08:15:00Z");
        assertThat(page2.items()).hasSize(1);
        assertThat(page2.items().getFirst().resourceId()).isEqualTo("cfg-1");
        assertThat(page2.nextCursor()).isNull();

        assertThatThrownBy(() -> auditController.list(authA, 10, null, null, null, null, null, "not-a-date", null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));

        // 运行记录：Token 用量持久化 + 组合筛选 + 游标分页
        RunPersistenceService runPersistence = new RunPersistenceService(store, store, auditAppender, redactor, null);
        PrincipalRef principalA = new PrincipalRef(TENANT_A, "admin", "Admin", Set.of("agent:read", "agent:run"));

        RunRecord r1 = runPersistence.start(principalA, AGENT_A, "排查超时 A");
        RunRecord r1Done = runPersistence.complete(principalA, r1, new AgentRunResult(
                r1.id(), RunStatus.SUCCEEDED, "已处理", List.of(), r1.startedAt(), r1.startedAt().plusMillis(1500), "",
                320, 180, 500), List.of());
        assertThat(r1Done.promptTokens()).isEqualTo(320);
        assertThat(r1Done.completionTokens()).isEqualTo(180);
        assertThat(r1Done.totalTokens()).isEqualTo(500);
        assertThat(r1Done.getDurationMillis()).isEqualTo(1500L);

        RunRecord r2 = runPersistence.start(principalA, AGENT_A, "排查超时 B");
        runPersistence.complete(principalA, r2, new AgentRunResult(
                r2.id(), RunStatus.FAILED, "", List.of(), r2.startedAt(), r2.startedAt().plusMillis(800),
                "上游连接超时", 100, 0, 100), List.of());

        RunController runController = new RunController(
                mock(RunExecutionService.class), runPersistence, allowAll, auditAppender,
                new SyncTaskExecutor(), mock(com.cmagent.server.diagnostic.ErrorDiagnosticLogger.class),
                mock(SkillLoadQueryService.class));

        RunController.RunPageResponse failedRuns = runController.list(
                AGENT_A, 20, null, "FAILED", "连接超时", null, null, authA);
        assertThat(failedRuns.items()).hasSize(1);
        assertThat(failedRuns.items().getFirst().id()).isEqualTo(r2.id());
        assertThat(failedRuns.items().getFirst().totalTokens()).isEqualTo(100);

        RunController.RunDetailResponse detail = runController.get(AGENT_A, r1.id(), authA);
        assertThat(detail.run().promptTokens()).isEqualTo(320);
        assertThat(detail.run().completionTokens()).isEqualTo(180);
        assertThat(detail.run().totalTokens()).isEqualTo(500);
        assertThat(detail.run().getDurationMillis()).isEqualTo(1500L);

        assertThatThrownBy(() -> runController.list(AGENT_A, 20, null, "INVALID_STATUS", null, null, null, authA))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThat(runPersistence.list(TENANT_A, AGENT_A, new RunPageRequest(10, null, null),
                new RunQueryFilter(RunStatus.SUCCEEDED, "排查超时 A", null, null))).hasSize(1);
    }

    private static Authentication authentication(UUID tenantId, String principalId, Set<String> permissions) {
        JwtService.JwtSession session = new JwtService.JwtSession(
                tenantId, principalId, principalId, List.copyOf(permissions));
        return new UsernamePasswordAuthenticationToken(session, null, List.of());
    }
}
