package com.cmagent.server.service;

import com.cmagent.api.ApiErrorCode;
import com.cmagent.api.PrincipalRef;
import com.cmagent.core.audit.AuditEvent;
import com.cmagent.core.audit.AuditEventRepository;
import com.cmagent.core.domain.SkillDefinition;
import com.cmagent.core.runtime.SkillAccessException;
import com.cmagent.server.audit.AuditAppender;
import com.cmagent.server.config.SkillProperties;
import com.cmagent.server.diagnostic.ErrorDiagnosticLogger;
import com.cmagent.server.security.SensitiveDataRedactor;
import com.cmagent.server.security.ToolOutputSanitizer;
import com.cmagent.server.store.InMemorySkillStore;
import com.cmagent.server.web.SkillRequests;
import com.cmagent.server.web.SkillResponses;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 验证本机 Codex 技能源的扫描、三态预检、安全边界、TOCTOU 摘要校验与逐条导入行为。 */
class CodexSkillSourceServiceTest {

    private static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000011");
    private static final PrincipalRef PRINCIPAL = new PrincipalRef(
            TENANT_A, "admin", "管理员", Set.of("skill:read", "skill:write"));

    @TempDir
    Path tempDir;

    @Test
    void 优先使用CodexHome并区分三态分类与忽略影响等级() throws Exception {
        Path codexHome = tempDir.resolve("custom-codex-home");
        Path skillsRoot = codexHome.resolve("skills");
        // 在根目录之外放置敏感文件，验证绝不会被扫描到。
        Files.createDirectories(codexHome);
        Files.writeString(codexHome.resolve("auth.json"), "{\"token\":\"should-never-be-read\"}");

        writeSkill(skillsRoot.resolve("clean-skill"), "clean-skill", "可直接导入的纯文本技能",
                Map.of("references/guide.md", "# 指南"));
        writeSkill(skillsRoot.resolve("mixed-skill"), "mixed-skill", "含图标与脚本的技能",
                Map.of(
                        "references/note.md", "# 说明",
                        "assets/logo.png", "binary-png",
                        "scripts/helper.ts", "export const x = 1;",
                        ".codex-router-managed", "marker"
                ));
        writeSkill(skillsRoot.resolve(".system").resolve("sys-review"), "sys-review", "系统内置技能",
                Map.of("agents/openai.yaml", "interface:\n  display_name: Review\n"));
        // 超过 32KB 的 SKILL.md 应标记为 BLOCKED。
        Files.createDirectories(skillsRoot.resolve("huge-skill"));
        Files.writeString(skillsRoot.resolve("huge-skill").resolve("SKILL.md"),
                "---\nname: huge-skill\ndescription: 超大技能\n---\n" + "a".repeat(40_000));

        Fixture fixture = createFixture(List.of(), codexHome.toString(), tempDir.resolve("unused-home").toString());

        SkillResponses.CodexImportCapabilities caps = fixture.service.capabilities();
        assertThat(caps.available()).isTrue();
        assertThat(caps.sourceLabel()).isEqualTo("$CODEX_HOME/skills");
        assertThat(caps.sourceLabel()).doesNotContain(tempDir.toString());

        SkillResponses.CodexSkillList list = fixture.service.list(PRINCIPAL);
        assertThat(list.sourceLabel()).isEqualTo("$CODEX_HOME/skills");
        assertThat(list.truncated()).isFalse();
        assertThat(list.items()).hasSize(4);

        SkillResponses.CodexSkillItem clean = findItem(list, "clean-skill");
        assertThat(clean.group()).isEqualTo(SkillResponses.CodexSkillGroup.USER);
        assertThat(clean.status()).isEqualTo(SkillResponses.CodexImportStatus.IMPORTABLE);
        assertThat(clean.ignoredFiles()).isEmpty();
        assertThat(clean.previewDigest()).isNotBlank();

        SkillResponses.CodexSkillItem mixed = findItem(list, "mixed-skill");
        assertThat(mixed.status()).isEqualTo(SkillResponses.CodexImportStatus.NEEDS_CONFIRMATION);
        assertThat(mixed.ignoredFiles()).extracting(SkillResponses.CodexIgnoredFile::path)
                .containsExactlyInAnyOrder(".codex-router-managed", "assets/logo.png", "scripts/helper.ts");
        assertThat(mixed.ignoredFiles().stream()
                .filter(f -> f.path().equals("scripts/helper.ts")).findFirst().orElseThrow().impact())
                .isEqualTo(SkillResponses.CodexIgnoredImpact.HIGH);
        assertThat(mixed.ignoredFiles().stream()
                .filter(f -> f.path().equals("assets/logo.png")).findFirst().orElseThrow().impact())
                .isEqualTo(SkillResponses.CodexIgnoredImpact.LOW);

        SkillResponses.CodexSkillItem systemSkill = findItem(list, ".system/sys-review");
        assertThat(systemSkill.group()).isEqualTo(SkillResponses.CodexSkillGroup.SYSTEM);
        assertThat(systemSkill.status()).isEqualTo(SkillResponses.CodexImportStatus.IMPORTABLE);

        SkillResponses.CodexSkillItem huge = findItem(list, "huge-skill");
        assertThat(huge.status()).isEqualTo(SkillResponses.CodexImportStatus.BLOCKED);
        assertThat(huge.blockReasons()).anyMatch(reason -> reason.contains("超过大小上限"));
        assertThat(huge.previewDigest()).isEmpty();
    }

    @Test
    void 显式确认忽略后创建停用候选并拦截未确认与内容变更及路径穿越() throws Exception {
        Path root = tempDir.resolve("skills");
        writeSkill(root.resolve("mixed-skill"), "mixed-skill", "含图标的技能",
                Map.of("assets/icon.svg", "<svg/>", "references/doc.md", "文档"));
        writeSkill(root.resolve("changing-skill"), "changing-skill", "即将变化的技能", Map.of());

        Fixture fixture = createFixture(List.of(root.toString()), "", tempDir.toString());
        SkillResponses.CodexSkillList list = fixture.service.list(PRINCIPAL);
        SkillResponses.CodexSkillItem mixed = findItem(list, "mixed-skill");
        SkillResponses.CodexSkillItem changing = findItem(list, "changing-skill");

        // 预览后修改源文件，验证 TOCTOU 摘要保护生效。
        Files.writeString(root.resolve("changing-skill").resolve("SKILL.md"),
                "---\nname: changing-skill\ndescription: 预览后被篡改\n---\n新正文");

        // 1. 未勾选确认忽略应拒绝；2. 已修改条目报 SKILL_CODEX_SOURCE_CHANGED；3. 路径穿越应被拒绝。
        SkillResponses.CodexImportBatchResult rejectedBatch = fixture.service.importSkills(PRINCIPAL, List.of(
                new SkillRequests.CodexImportItem(mixed.sourceId(), mixed.previewDigest(), false),
                new SkillRequests.CodexImportItem(changing.sourceId(), changing.previewDigest(), false),
                new SkillRequests.CodexImportItem("../auth.json", "digest", true)
        ));
        assertThat(rejectedBatch.createdCount()).isZero();
        assertThat(rejectedBatch.failedCount()).isEqualTo(3);
        assertThat(rejectedBatch.items().get(0).errorCode()).isEqualTo(ApiErrorCode.SKILL_RESOURCE_UNSUPPORTED);
        assertThat(rejectedBatch.items().get(1).errorCode()).isEqualTo(ApiErrorCode.SKILL_CODEX_SOURCE_CHANGED);
        assertThat(rejectedBatch.items().get(2).errorCode()).isEqualTo(ApiErrorCode.SKILL_PACKAGE_INVALID);
        assertThat(rejectedBatch.items()).allSatisfy(result -> {
            assertThat(result.errorId()).isNotBlank();
            assertThat(result.message()).doesNotContain(tempDir.toString());
        });

        // 勾选确认忽略后应成功创建默认停用候选，且忽略文件不入库，同时写入无绝对路径的来源审计。
        SkillResponses.CodexImportBatchResult createdBatch = fixture.service.importSkills(PRINCIPAL, List.of(
                new SkillRequests.CodexImportItem(mixed.sourceId(), mixed.previewDigest(), true),
                new SkillRequests.CodexImportItem(changing.sourceId(), changing.previewDigest(), true)
        ));
        assertThat(createdBatch.createdCount()).isEqualTo(1);
        assertThat(createdBatch.failedCount()).isEqualTo(1);
        SkillResponses.CodexImportItemResult created = createdBatch.items().get(0);
        assertThat(created.status()).isEqualTo("CREATED");
        assertThat(created.ignoredCount()).isEqualTo(1);

        SkillDefinition saved = fixture.store.definitions().findByName(TENANT_A, "mixed-skill").orElseThrow();
        assertThat(saved.enabled()).isFalse();
        assertThat(saved.candidateVersionId()).isNotNull();
        assertThat(saved.publishedVersionId()).isNull();
        assertThat(fixture.store.resources().list(TENANT_A, saved.id(), saved.candidateVersionId()))
                .extracting(resource -> resource.path())
                .containsExactly("references/doc.md");

        List<AuditEvent> audits = fixture.auditRepository.listByTenant(TENANT_A, 50);
        assertThat(audits).anySatisfy(event -> {
            assertThat(event.eventType()).isEqualTo("SKILL_CODEX_IMPORT");
            assertThat(event.message()).contains("sourceId=mixed-skill").doesNotContain(tempDir.toString());
        });

        // 再次扫描列表时同名技能应自动标记 alreadyExists 与 BLOCKED。
        SkillResponses.CodexSkillItem afterImport = findItem(fixture.service.list(PRINCIPAL), "mixed-skill");
        assertThat(afterImport.alreadyExists()).isTrue();
        assertThat(afterImport.status()).isEqualTo(SkillResponses.CodexImportStatus.BLOCKED);
    }

    @Test
    void 技能内含符号链接或Windows联接点会被阻断且不泄露目标路径() throws Exception {
        Path root = tempDir.resolve("skills");
        Path outside = tempDir.resolve("outside-secret");
        Files.createDirectories(outside);
        Path secretFile = outside.resolve("secret.md");
        Files.writeString(secretFile, "top-secret-data");

        Path skillDir = root.resolve("link-skill");
        writeSkill(skillDir, "link-skill", "含符号链接测试", Map.of());

        boolean linkCreated = false;
        try {
            Files.createSymbolicLink(skillDir.resolve("leak.md"), secretFile);
            linkCreated = true;
        } catch (IOException | UnsupportedOperationException ignored) {
            // Windows 非开发者模式创建符号链接可能无权限，此时退回测试目录联接点（mklink /J）。
            if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
                Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                        skillDir.resolve("junction-dir").toString(), outside.toString())
                        .redirectErrorStream(true).start();
                linkCreated = process.waitFor() == 0;
            }
        }
        Assumptions.assumeTrue(linkCreated, "当前运行环境不允许创建符号链接或 Windows 目录联接点，跳过本用例");

        Fixture fixture = createFixture(List.of(root.toString()), "", tempDir.toString());
        SkillResponses.CodexSkillList list = fixture.service.list(PRINCIPAL);
        SkillResponses.CodexSkillItem item = findItem(list, "link-skill");
        assertThat(item.status()).isEqualTo(SkillResponses.CodexImportStatus.BLOCKED);
        assertThat(item.blockReasons()).anyMatch(reason -> reason.contains("符号链接或重解析点"));
        assertThat(item.blockReasons()).allSatisfy(reason -> assertThat(reason).doesNotContain(outside.toString()));
    }

    @Test
    void 功能关闭时拒绝列出与导入且能力接口返回不可用() {
        SkillProperties properties = new SkillProperties();
        properties.setEnabled(true);
        properties.getCodexImport().setEnabled(false);
        InMemorySkillStore store = new InMemorySkillStore();
        RecordingAuditRepository auditRepo = new RecordingAuditRepository();
        AuditAppender audit = new AuditAppender(auditRepo, new SensitiveDataRedactor());
        SkillPackageParser parser = new SkillPackageParser(properties::getAllowedResourceTypes);
        SkillCandidateService candidateService = new SkillCandidateService(
                store.definitions(), store.versions(), store.resources(), store.dependencies(),
                store, audit, properties);
        CodexSkillSourceService service = new CodexSkillSourceService(
                properties, parser, store.definitions(), candidateService, audit,
                new ErrorDiagnosticLogger(new SensitiveDataRedactor(), new ToolOutputSanitizer(new ObjectMapper())),
                () -> "", () -> tempDir.toString());

        assertThat(service.capabilities().available()).isFalse();
        assertThatThrownBy(() -> service.list(PRINCIPAL))
                .isInstanceOf(SkillAccessException.class)
                .extracting(ex -> ((SkillAccessException) ex).code())
                .isEqualTo(ApiErrorCode.SKILL_FEATURE_DISABLED);
    }

    private Fixture createFixture(List<String> configuredRoots, String codexHome, String userHome) {
        SkillProperties properties = new SkillProperties();
        properties.setEnabled(true);
        properties.getCodexImport().setEnabled(true);
        properties.getCodexImport().setRoots(configuredRoots);
        InMemorySkillStore store = new InMemorySkillStore();
        RecordingAuditRepository auditRepo = new RecordingAuditRepository();
        AuditAppender audit = new AuditAppender(auditRepo, new SensitiveDataRedactor());
        SkillPackageParser parser = new SkillPackageParser(properties::getAllowedResourceTypes);
        SkillCandidateService candidateService = new SkillCandidateService(
                store.definitions(), store.versions(), store.resources(), store.dependencies(),
                store, audit, properties);
        CodexSkillSourceService service = new CodexSkillSourceService(
                properties, parser, store.definitions(), candidateService, audit,
                new ErrorDiagnosticLogger(new SensitiveDataRedactor(), new ToolOutputSanitizer(new ObjectMapper())),
                () -> codexHome, () -> userHome);
        return new Fixture(service, store, auditRepo);
    }

    private static SkillResponses.CodexSkillItem findItem(SkillResponses.CodexSkillList list, String sourceId) {
        return list.items().stream()
                .filter(item -> item.sourceId().equals(sourceId))
                .findFirst()
                .orElseThrow();
    }

    private static void writeSkill(Path dir, String name, String description, Map<String, String> extras) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("SKILL.md"),
                "---\nname: " + name + "\ndescription: " + description + "\n---\n# " + name + "\n使用说明",
                StandardCharsets.UTF_8);
        for (Map.Entry<String, String> entry : extras.entrySet()) {
            Path file = dir.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8);
        }
    }

    private record Fixture(CodexSkillSourceService service, InMemorySkillStore store, RecordingAuditRepository auditRepository) {
    }

    private static final class RecordingAuditRepository implements AuditEventRepository {
        private final List<AuditEvent> events = new ArrayList<>();

        @Override
        public void append(AuditEvent event) {
            events.add(event);
        }

        @Override
        public List<AuditEvent> listByTenant(UUID tenantId, int limit) {
            return events.stream()
                    .filter(event -> event.tenantId().equals(tenantId))
                    .limit(limit)
                    .toList();
        }
    }
}
