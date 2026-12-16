package com.cmagent.server.runtime;
import com.cmagent.api.ApiErrorCode;
import com.cmagent.core.runtime.SkillAccessException;
import com.cmagent.server.config.SkillArtifactProperties;
import org.junit.jupiter.api.Test;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;
class SkillArtifactProtocolTest {
    private final SkillArtifactProperties policy=new SkillArtifactProperties();
    private String read(String frames)throws Exception{
        return new SkillArtifactProtocol().read(new ByteArrayInputStream(frames.getBytes(StandardCharsets.UTF_8)),DockerSkillSandboxIntegrationTest.request(),policy,1024,(n,s,in)->assertThat(in.readAllBytes()).hasSize((int)s));
    }
    @Test void 文本和二进制有界流保留边界()throws Exception{
        assertThat(read("CMA1\n{\"kind\":\"text\",\"size\":2}\nok{\"kind\":\"file\",\"name\":\"结果.txt\",\"size\":3}\nabc{\"kind\":\"end\"}\n")).isEqualTo("ok");
    }
    @Test void 非法名称截断尾随数据和重复帧拒绝(){
        String head="CMA1\n{\"kind\":\"text\",\"size\":0}\n";
        for(String bad:new String[]{"wrong",head+"{\"kind\":\"file\",\"name\":\"../x.txt\",\"size\":1}\nx",head+"{\"kind\":\"file\",\"name\":\"x.txt\",\"size\":3}\nx",head+"{\"kind\":\"end\"}\nextra",head+"{\"kind\":\"text\",\"size\":0}\n"})
            assertThatThrownBy(()->read(bad)).isInstanceOfSatisfying(SkillAccessException.class,e->assertThat(e.code()).isEqualTo(ApiErrorCode.SKILL_ARTIFACT_INVALID));
    }
    @Test void 巨大长度在读取和分配前拒绝(){
        assertThatThrownBy(()->read("CMA1\n{\"kind\":\"text\",\"size\":0}\n{\"kind\":\"file\",\"name\":\"x.txt\",\"size\":9223372036854775807}\n"))
            .isInstanceOfSatisfying(SkillAccessException.class,e->assertThat(e.code()).isEqualTo(ApiErrorCode.SKILL_ARTIFACT_LIMIT_EXCEEDED));
    }

    @Test
    void 脚本失败帧只使用服务端定义的提示() {
        assertThatThrownBy(() -> read("CMA1\n{\"kind\":\"error\",\"code\":\"DOCX_WRITE_FAILED\"}\n"))
                .isInstanceOfSatisfying(SkillAccessException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(ApiErrorCode.SKILL_SANDBOX_FAILED);
                    assertThat(failure.safeMessage()).contains("DOCX 文件写入失败");
                });
        assertThatThrownBy(() -> read("CMA1\n{\"kind\":\"error\",\"code\":\"private-secret-attempt\"}\n"))
                .isInstanceOfSatisfying(SkillAccessException.class, failure -> {
                    assertThat(failure.code()).isEqualTo(ApiErrorCode.SKILL_SANDBOX_FAILED);
                    assertThat(failure.safeMessage()).isEqualTo(SkillArtifactProtocol.SCRIPT_FAILED_MESSAGE);
                });
    }

    @Test
    void 失败帧不接受原始消息或和成功帧混用() {
        String error = "{\"kind\":\"error\",\"code\":\"DOCX_INPUT_INVALID\"}\n";
        for (String frames : new String[]{
                "{\"kind\":\"error\",\"code\":\"DOCX_INPUT_INVALID\",\"message\":\"原始输出\"}\n",
                "{\"kind\":\"text\",\"size\":0}\n" + error,
                error + "{\"kind\":\"end\"}\n"}) {
            assertThatThrownBy(() -> read("CMA1\n" + frames))
                    .isInstanceOfSatisfying(SkillAccessException.class, failure ->
                            assertThat(failure.code()).isEqualTo(ApiErrorCode.SKILL_ARTIFACT_INVALID));
        }
    }
}
