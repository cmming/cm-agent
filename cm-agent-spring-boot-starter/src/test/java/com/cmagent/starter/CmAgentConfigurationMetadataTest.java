package com.cmagent.starter;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;

class CmAgentConfigurationMetadataTest {

    @Test
    void generatesCompleteStarterConfigurationMetadata() throws Exception {
        // 按编译产物路径（目录或打包 JAR）定位本模块生成的元数据，避免误命中 spring-boot-autoconfigure 自带的同名文件。
        String json = readMetadataJson(CmAgentProperties.class);

        DocumentContext document = JsonPath.parse(json);
        List<Map<String, Object>> groups = document.read("$.groups");
        List<Map<String, Object>> properties = document.read("$.properties");

        assertThat(groups)
                .extracting(group -> group.get("name"))
                .contains("cm-agent");

        assertThat(properties)
                .extracting(property -> property.get("name"))
                .containsExactlyInAnyOrder("cm-agent.default-tenant-code", "cm-agent.fake-runtime-enabled");

        assertThat(properties).allSatisfy(property -> {
            assertThat(property.get("sourceType")).isEqualTo(CmAgentProperties.class.getName());
            assertThat((String) property.get("description")).isNotBlank();
        });
    }

    private static String readMetadataJson(Class<?> anchorClass) throws Exception {
        Path location = Path.of(anchorClass.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (Files.isDirectory(location)) {
            Path metadataFile = location.resolve("META-INF/spring-configuration-metadata.json");
            assertThat(metadataFile).isRegularFile();
            return Files.readString(metadataFile, StandardCharsets.UTF_8);
        }
        try (JarFile jarFile = new JarFile(location.toFile())) {
            JarEntry entry = jarFile.getJarEntry("META-INF/spring-configuration-metadata.json");
            assertThat(entry).isNotNull();
            try (InputStream stream = jarFile.getInputStream(entry)) {
                return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }
}
