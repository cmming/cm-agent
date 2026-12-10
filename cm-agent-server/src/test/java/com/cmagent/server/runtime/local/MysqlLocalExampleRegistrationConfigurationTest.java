package com.cmagent.server.runtime.local;

import com.cmagent.core.repository.ToolDefinitionRepository;
import com.cmagent.core.tool.InMemoryToolRegistry;
import com.cmagent.core.tool.ToolRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MysqlLocalExampleRegistrationConfigurationTest {

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    void 非生产Profile显式启用开关时注册两个执行器但不触碰Repository(String profile) {
        try (AnnotationConfigApplicationContext context = context(true, profile)) {
            ToolRegistry registry = context.getBean(ToolRegistry.class);

            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ECHO_TOOL_ID)).isPresent();
            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ADD_TOOL_ID)).isPresent();
            assertThat(context.getBeansOfType(ToolDefinitionRepository.class)).isEmpty();
        }
    }

    @Test
    void 默认未启用开关时不注册内置执行器() {
        try (AnnotationConfigApplicationContext context = context(false, "local")) {
            ToolRegistry registry = context.getBean(ToolRegistry.class);

            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ECHO_TOOL_ID)).isEmpty();
            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ADD_TOOL_ID)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production", "supabase", "local,prod", "local,production", "local,supabase"})
    void 生产或混合生产Profile即使开启开关也不注册内置执行器(String profiles) {
        try (AnnotationConfigApplicationContext context = context(true, profiles.split(","))) {
            ToolRegistry registry = context.getBean(ToolRegistry.class);

            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ECHO_TOOL_ID)).isEmpty();
            assertThat(registry.snapshot(MysqlLocalExampleCatalog.ADD_TOOL_ID)).isEmpty();
        }
    }

    private AnnotationConfigApplicationContext context(boolean enabled, String... profiles) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        if (enabled) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("test", Map.of("cm-agent.local-examples.enabled", "true")));
        }
        context.registerBean(ObjectMapper.class);
        context.registerBean(ToolRegistry.class, InMemoryToolRegistry::new);
        context.register(MysqlLocalExampleCatalog.class, MysqlLocalExampleRegistrationConfiguration.class);
        context.refresh();
        return context;
    }
}
