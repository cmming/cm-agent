package com.cmagent.server.runtime;

import com.cmagent.api.PrincipalRef;
import com.cmagent.core.domain.ConversationMessage;
import com.cmagent.core.domain.MessageContentBlock;
import com.cmagent.core.domain.MessageRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 覆盖项目文件引用校验器的安全边界、脱敏日志以及提示词非权威只读定位注入。 */
@ExtendWith(OutputCaptureExtension.class)
class ProjectFileReferenceValidatorTest {
    private static final UUID TENANT = UUID.fromString("00000000-0000-0000-0000-000000000031");
    private static final UUID CONVERSATION = UUID.fromString("00000000-0000-0000-0000-000000000032");
    private static final PrincipalRef OWNER = new PrincipalRef(TENANT, "owner-ref", "测试主体", Set.of("agent:run"));

    @Test
    void 合法相对路径去重保序并生成受控只读路径提示不预读正文() {
        List<String> normalized = ProjectFileReferenceValidator.validate(
                List.of("docs/README.md", " src/Main.java ", "docs/README.md"),
                true, false, OWNER, CONVERSATION, "err-ok-1");
        assertThat(normalized).containsExactly("docs/README.md", "src/Main.java");

        ConversationPromptComposer composer = new ConversationPromptComposer();
        // 空引用且无历史保持原始输入不变。
        assertThat(composer.compose(List.of(), "请总结结构", Set.of(), Set.of(), List.of()))
                .isEqualTo("请总结结构");

        // 首轮消息带引用时生成受控只读定位块，不授予权限且不带任何磁盘正文。
        String firstTurn = composer.compose(List.of(), "请核对启动步骤", Set.of(), Set.of(), normalized);
        assertThat(firstTurn)
                .contains("<referenced-project-files>", "- docs/README.md", "- src/Main.java")
                .contains("服务端未预读文件内容，也不授予任何额外权限")
                .contains("<current-user-message>", "请核对启动步骤")
                .doesNotContain("<conversation-history>");

        // 多轮续聊带引用时同时包含历史窗口、引用路径清单与当前消息。
        var prior = new ConversationMessage(UUID.randomUUID(), TENANT, CONVERSATION, 1L,
                MessageRole.USER, "测试主体", List.of(MessageContentBlock.text("上一轮问题")), UUID.randomUUID(), Instant.now());
        String followUp = composer.compose(List.of(prior), "继续分析", Set.of(), Set.of(), List.of("docs/README.md"));
        assertThat(followUp)
                .contains("<conversation-history>", "上一轮问题")
                .contains("<referenced-project-files>", "- docs/README.md")
                .contains("<current-user-message>", "继续分析");
    }

    @Test
    void 拒绝普通会话与配对设备传参且日志同号脱敏不记录非法原始路径(CapturedOutput output) {
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of("docs/README.md"), false, false, OWNER, CONVERSATION, "err-ordinary"),
                "仅项目会话");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of("docs/README.md"), true, true, OWNER, CONVERSATION, "err-paired"),
                "配对设备");

        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of("../secret-canary-path.txt"), true, false, OWNER, CONVERSATION, "err-traversal"),
                "目录遍历");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of("/etc/passwd-canary"), true, false, OWNER, CONVERSATION, "err-abs"),
                "格式无效");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of(".env.canary"), true, false, OWNER, CONVERSATION, "err-env"),
                "受保护或排除目录");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of(".git/config"), true, false, OWNER, CONVERSATION, "err-git"),
                "受保护或排除目录");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(List.of("certs/private-canary.pem"), true, false, OWNER, CONVERSATION, "err-pem"),
                "受保护或排除目录");

        List<String> tooMany = List.of("a/1.md", "a/2.md", "a/3.md", "a/4.md", "a/5.md", "a/6.md", "a/7.md", "a/8.md", "a/9.md");
        assertBadRequest(
                () -> ProjectFileReferenceValidator.validate(tooMany, true, false, OWNER, CONVERSATION, "err-limit"),
                "最多引用 8 个");

        assertThat(output.getAll())
                .contains("errorId=err-ordinary", "errorId=err-traversal", "errorId=err-env", "errorId=err-limit",
                        "VALIDATION_FAILED", TENANT.toString())
                .doesNotContain("secret-canary-path", "passwd-canary", ".env.canary", "private-canary.pem");
    }

    private static void assertBadRequest(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, String expectedSnippet) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(ex.getReason()).contains(expectedSnippet);
        });
    }
}
