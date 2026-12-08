package com.sjzl.platform.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/** 注册统一权限中间件与 CORS（vite 直连/预检）；允许来源由 {@link CorsProperties} 注入。 */
@Configuration
public class SecurityConfig implements WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    private final PermissionInterceptor permissionInterceptor;
    private final CorsProperties corsProperties;

    public SecurityConfig(PermissionInterceptor permissionInterceptor, CorsProperties corsProperties) {
        this.permissionInterceptor = permissionInterceptor;
        this.corsProperties = corsProperties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(permissionInterceptor).addPathPatterns("/api/**");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        List<String> allowedOrigins = corsProperties.allowedOrigins();
        // 跟踪日志：运维需能核验当前生效的允许来源，便于定位部署来源为何被拒（403 Invalid CORS request）
        log.info("CORS 生效允许来源（app.cors.allowed-origins）：{}", allowedOrigins);
        registry.addMapping("/api/**")
                .allowedOriginPatterns(allowedOrigins.toArray(String[]::new))
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("Authorization", "Content-Type")
                .maxAge(3600);
    }
}