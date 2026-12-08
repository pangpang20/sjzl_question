package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配置契约：环境变量 {@code APP_CORS_ALLOWED_ORIGINS}（逗号分隔）必须能按 Spring Boot
 * 宽松绑定解析到 {@code app.cors.allowed-origins} 列表。
 */
class CorsPropertiesBindingTest {

    @Test
    void envVarAppCorsAllowedOriginsBindsToCommaSeparatedList() {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME + "-cors-test",
                Map.of("APP_CORS_ALLOWED_ORIGINS",
                        "http://139.159.242.153:5173,http://localhost:*")));

        List<String> origins = Binder.get(environment)
                .bind("app.cors.allowed-origins", Bindable.listOf(String.class))
                .orElse(List.of());

        assertThat(origins).containsExactly("http://139.159.242.153:5173", "http://localhost:*");
    }
}