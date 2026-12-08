package com.sjzl.platform.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 未注入 {@code APP_CORS_ALLOWED_ORIGINS} 时默认值仍为本地开发来源
 * （localhost / 127.0.0.1 任意端口），避免为了修复部署而放开为 *。
 *
 * <p>默认允许列表在此显式钉住：{@code application.yml} 的值取自环境变量
 * {@code APP_CORS_ALLOWED_ORIGINS}，若测试进程恰好注入了含部署来源的值，
 * 「部署来源仍被拒绝」的断言会失效。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "sjzl.security.enabled=false",
        "app.cors.allowed-origins=http://localhost:*,http://127.0.0.1:*"
})
class CorsDefaultConfigTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    void localDevOriginAllowedByDefault() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"));
    }

    @Test
    void deployOriginNotAllowedByDefault() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://139.159.242.153:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }
}