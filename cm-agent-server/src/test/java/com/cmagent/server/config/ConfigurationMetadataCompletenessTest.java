package com.cmagent.server.config;

import com.cmagent.server.CmAgentServerApplication;
import com.cmagent.server.security.BootstrapAdminProperties;
import com.cmagent.server.security.JwtSecurityConfiguration;
import com.cmagent.server.security.ProfileSafetyValidator;
import com.cmagent.server.security.SecurityConfig;
import com.cmagent.starter.CmAgentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationMetadataCompletenessTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Test
    void generatesAccurateServerConfigurationMetadataWithoutRegressionGaps() throws Exception {
        JsonNode serverMeta = readModuleMetadata(CmAgentServerApplication.class);
        Map<String, JsonNode> groupsByName = indexByName(serverMeta.path("groups"));
        Map<String, JsonNode> propertiesByName = indexByName(serverMeta.path("properties"));
        Set<String> ignoredNames = indexByName(serverMeta.path("ignored").path("properties")).keySet();

        // 1. WorkspaceContextProperties.imports 必须经 @NestedConfigurationProperty 展开独立顶层类。
        assertThat(groupsByName).containsKey("cm-agent.workspace-context.imports");
        assertThat(propertiesByName.keySet()).contains(
                "cm-agent.workspace-context.imports.enabled",
                "cm-agent.workspace-context.imports.root-directory",
                "cm-agent.workspace-context.imports.encryption-key",
                "cm-agent.workspace-context.imports.max-imports-per-owner",
                "cm-agent.workspace-context.imports.max-imports-per-tenant",
                "cm-agent.workspace-context.imports.max-bytes-per-owner",
                "cm-agent.workspace-context.imports.max-bytes-per-tenant",
                "cm-agent.workspace-context.imports.draft-ttl",
                "cm-agent.workspace-context.imports.ready-ttl",
                "cm-agent.workspace-context.imports.cleanup-interval"
        );
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.max-bytes-per-owner").path("type").asText())
                .isEqualTo("org.springframework.util.unit.DataSize");
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.max-bytes-per-owner").path("defaultValue").asText())
                .isEqualTo("256KB");
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.max-bytes-per-tenant").path("defaultValue").asText())
                .isEqualTo("2MB");
        assertThat(propertiesByName.get("cm-agent.workspace-context.max-file-bytes").path("defaultValue").asText())
                .isEqualTo("16KB");
        assertThat(propertiesByName.get("cm-agent.workspace-context.max-total-bytes").path("defaultValue").asText())
                .isEqualTo("32KB");
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.draft-ttl").path("defaultValue").asText())
                .isEqualTo("1h");
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.ready-ttl").path("defaultValue").asText())
                .isEqualTo("30d");
        assertThat(propertiesByName.get("cm-agent.workspace-context.imports.cleanup-interval").path("defaultValue").asText())
                .isEqualTo("5m");

        // 2. BootstrapAdminProperties 必须走 JavaBean 模式，不能误判为单构造器绑定而生成 cm-agent.security.environment。
        assertThat(propertiesByName).doesNotContainKey("cm-agent.security.environment");
        for (String key : List.of(
                "cm-agent.security.bootstrap-admin-enabled",
                "cm-agent.security.bootstrap-admin-username",
                "cm-agent.security.bootstrap-admin-password",
                "cm-agent.security.bootstrap-admin-display-name",
                "cm-agent.security.bootstrap-admin-settings-permissions"
        )) {
            assertThat(propertiesByName).containsKey(key);
            assertThat(propertiesByName.get(key).path("sourceType").asText())
                    .isEqualTo(BootstrapAdminProperties.class.getName());
        }

        // 3. 仅由 @Value 读取的安全配置通过 additional-spring-configuration-metadata.json 补齐。
        assertThat(propertiesByName.get("cm-agent.security.jwt-secret").path("sourceType").asText())
                .isEqualTo(JwtSecurityConfiguration.class.getName());
        assertThat(propertiesByName.get("cm-agent.security.public-api-docs-enabled").path("sourceType").asText())
                .isEqualTo(SecurityConfig.class.getName());
        assertThat(propertiesByName.get("cm-agent.security.allow-dev-jwt-fallback").path("sourceType").asText())
                .isEqualTo(ProfileSafetyValidator.class.getName());
        assertThat(propertiesByName.get("cm-agent.local-examples.enabled").path("defaultValue").asBoolean())
                .isFalse();
        assertThat(propertiesByName.get("cm-agent.local-projects.expose-tool-trace-payload").path("defaultValue").asBoolean())
                .isTrue();
        assertThat(propertiesByName.get("cm-agent.client-projects.expose-tool-trace-payload").path("defaultValue").asBoolean())
                .isTrue();

        // 4. Skill 大小(DataSize)与 Duration 默认值均按带单位字符串提取，且内部只读方法不暴露为可配置属性。
        assertThat(propertiesByName.get("cm-agent.http-tools.max-response-bytes").path("defaultValue").asText()).isEqualTo("256KB");
        assertThat(propertiesByName.get("cm-agent.model-catalog-discovery.max-response-bytes").path("defaultValue").asText()).isEqualTo("128KB");
        assertThat(propertiesByName.get("cm-agent.skills.max-zip-bytes").path("type").asText())
                .isEqualTo("org.springframework.util.unit.DataSize");
        assertThat(propertiesByName.get("cm-agent.skills.max-zip-bytes").path("defaultValue").asText()).isEqualTo("4MB");
        assertThat(propertiesByName.get("cm-agent.skills.max-expanded-bytes").path("defaultValue").asText()).isEqualTo("4MB");
        assertThat(propertiesByName.get("cm-agent.skills.max-instruction-bytes").path("defaultValue").asText()).isEqualTo("32KB");
        assertThat(propertiesByName.get("cm-agent.skills.max-resource-bytes").path("defaultValue").asText()).isEqualTo("256KB");
        assertThat(propertiesByName.get("cm-agent.skills.max-run-bytes").path("defaultValue").asText()).isEqualTo("8MB");
        assertThat(propertiesByName.get("cm-agent.skills.max-loaded-bytes").path("defaultValue").asText()).isEqualTo("16MB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.max-input-bytes").path("defaultValue").asText()).isEqualTo("32KB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.max-output-bytes").path("defaultValue").asText()).isEqualTo("32KB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.max-file-bytes").path("defaultValue").asText()).isEqualTo("4MB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.max-total-bytes-per-call").path("defaultValue").asText()).isEqualTo("8MB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.max-total-bytes-per-run").path("defaultValue").asText()).isEqualTo("32MB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.max-stored-bytes-per-tenant").path("defaultValue").asText()).isEqualTo("256MB");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.retention").path("defaultValue").asText()).isEqualTo("7d");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.cleanup-interval").path("defaultValue").asText()).isEqualTo("5m");
        assertThat(propertiesByName.get("cm-agent.skills.sandbox.artifacts.collection-timeout").path("defaultValue").asText()).isEqualTo("5s");
        assertThat(propertiesByName).doesNotContainKey("cm-agent.skills.configured-allowed-resource-types");
        assertThat(ignoredNames).contains("cm-agent.skills.configured-allowed-resource-types");
        assertThat(groupsByName).containsKey("cm-agent.skills.codex-import");
        assertThat(propertiesByName.keySet()).contains(
                "cm-agent.skills.codex-import.enabled",
                "cm-agent.skills.codex-import.roots",
                "cm-agent.skills.codex-import.max-listed-skills"
        );
        assertThat(propertiesByName.get("cm-agent.skills.codex-import.enabled").path("defaultValue").asBoolean())
                .isFalse();
        assertThat(propertiesByName.get("cm-agent.skills.codex-import.max-listed-skills").path("defaultValue").asInt())
                .isEqualTo(100);

        // 5. 全部服务端配置属性都应带有非空中文说明，便于 IDE 悬停提示。
        assertThat(propertiesByName.values()).allSatisfy(node ->
                assertThat(node.path("description").asText())
                        .as("配置项 %s 缺少描述", node.path("name").asText())
                        .isNotBlank());
    }

    @Test
    void coversAllCmAgentKeysUsedInApplicationYamlFiles() throws Exception {
        Map<String, JsonNode> allMetadata = new LinkedHashMap<>();
        allMetadata.putAll(indexByName(readModuleMetadata(CmAgentProperties.class).path("properties")));
        allMetadata.putAll(indexByName(readModuleMetadata(CmAgentServerApplication.class).path("properties")));

        Set<String> yamlKeys = new LinkedHashSet<>();
        for (String resource : List.of(
                "/application.yml",
                "/application-local.yml",
                "/application-production.yml",
                "/application-test.yml")) {
            collectCmAgentYamlKeys(resource, allMetadata, yamlKeys);
        }

        assertThat(yamlKeys).isNotEmpty();
        // 已彻底移除历史 cm-agent.config.* 桥接变量，所有内置 YAML 必须使用受元数据覆盖的规范键。
        assertThat(yamlKeys).noneMatch(key -> key.equals("cm-agent.config") || key.startsWith("cm-agent.config."));
        assertThat(allMetadata.keySet()).containsAll(yamlKeys);
    }

    private static JsonNode readModuleMetadata(Class<?> anchorClass) throws Exception {
        Path location = Path.of(anchorClass.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (Files.isDirectory(location)) {
            Path metadataFile = location.resolve("META-INF/spring-configuration-metadata.json");
            assertThat(metadataFile).isRegularFile();
            return OBJECT_MAPPER.readTree(Files.readString(metadataFile, StandardCharsets.UTF_8));
        }
        try (JarFile jarFile = new JarFile(location.toFile())) {
            JarEntry entry = jarFile.getJarEntry("META-INF/spring-configuration-metadata.json");
            assertThat(entry).isNotNull();
            try (InputStream stream = jarFile.getInputStream(entry)) {
                return OBJECT_MAPPER.readTree(stream);
            }
        }
    }

    private static Map<String, JsonNode> indexByName(JsonNode arrayNode) {
        Map<String, JsonNode> indexed = new LinkedHashMap<>();
        for (JsonNode item : arrayNode) {
            indexed.put(item.path("name").asText(), item);
        }
        return indexed;
    }

    @SuppressWarnings("unchecked")
    private static void collectCmAgentYamlKeys(String resourcePath,
                                               Map<String, JsonNode> metadata,
                                               Set<String> out) throws Exception {
        try (InputStream stream = ConfigurationMetadataCompletenessTest.class.getResourceAsStream(resourcePath)) {
            assertThat(stream).as("缺少配置资源 %s", resourcePath).isNotNull();
            Object loaded = new Yaml().load(stream);
            if (loaded instanceof Map<?, ?> root) {
                Object cmAgent = root.get("cm-agent");
                if (cmAgent instanceof Map<?, ?> cmAgentMap) {
                    flattenKeys("cm-agent", (Map<String, Object>) cmAgentMap, metadata, out);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void flattenKeys(String prefix,
                                    Map<String, Object> node,
                                    Map<String, JsonNode> metadata,
                                    Set<String> out) {
        for (Map.Entry<String, Object> entry : node.entrySet()) {
            String key = prefix + "." + entry.getKey();
            Object value = entry.getValue();
            // Map 类型的配置属性（例如 tools、secrets）在元数据中记录到 Map 字段本身，不再展开动态键名。
            if (metadata.containsKey(key) && metadata.get(key).path("type").asText().startsWith("java.util.Map<")) {
                out.add(key);
                continue;
            }
            if (value instanceof Map<?, ?> nested) {
                flattenKeys(key, (Map<String, Object>) nested, metadata, out);
            } else {
                out.add(key);
            }
        }
    }
}
