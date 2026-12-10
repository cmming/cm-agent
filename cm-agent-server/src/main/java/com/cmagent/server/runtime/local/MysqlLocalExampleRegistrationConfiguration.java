package com.cmagent.server.runtime.local;

import com.cmagent.core.tool.ToolRegistry;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * 在非生产环境显式启用 {@code cm-agent.local-examples.enabled=true} 时注册固定 LOCAL 示例执行器。
 *
 * <p>同时保留 {@code @Profile("!prod & !production & !supabase")} 生产排除门禁与默认关闭的开关，
 * 避免示例工具与具体数据库方言耦合，同时防止生产 profile 误配开关导致演示执行器注册。</p>
 */
@Configuration(proxyBeanMethods = false)
@Profile("!prod & !production & !supabase")
@ConditionalOnProperty(prefix = "cm-agent.local-examples", name = "enabled", havingValue = "true")
public class MysqlLocalExampleRegistrationConfiguration {

    @Bean
    /**
     * 向运行时注册非生产环境使用的内置 LOCAL 示例执行器。
     *
     * @param registry 本地工具执行器注册表
     * @param catalog 本地示例工具目录
     */
    InitializingBean registerMysqlLocalExamples(ToolRegistry registry, MysqlLocalExampleCatalog catalog) {
        return () -> catalog.list().forEach(example ->
                registry.register(example.definition(), example.executor())
        );
    }
}
