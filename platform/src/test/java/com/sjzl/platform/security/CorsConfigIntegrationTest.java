package com.sjzl.platform.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CORS 策略：允许来源由 {@code app.cors.allowed-origins}（环境变量
 * {@code APP_CORS_ALLOWED_ORIGINS}，逗号分隔 origin pattern）注入。
 *
 * <p>覆盖部署缺陷 #6：浏览器对同源 POST 仍携带 Origin，平台原先把允许来源硬编码为
 * localhost/127.0.0.1，导致部署来源 http://139.159.242.153:5173 被判定
 * {@code Invalid CORS request}（403），登录逻辑未执行。契约：允许的来源预检返回 2xx 且带
 * {@code Access-Control-Allow-Origin}，实际请求不再 403；未注入的来源继续 403（不放开为 *）。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "sjzl.security.enabled=false",
        "app.cors.allowed-origins=http://localhost:*,http://127.0.0.1:*,http://139.159.242.153:5173"
})
class CorsConfigIntegrationTest {

    private static final String DEPLOY_ORIGIN = "http://139.159.242.153:5173";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void preflightFromConfiguredOriginReturns2xxWithAllowOriginHeader() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, DEPLOY_ORIGIN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, DEPLOY_ORIGIN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS,
                        org.hamcrest.Matchers.containsString("POST")));
    }

    @Test
    void loginPostFromConfiguredOriginSucceeds() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, DEPLOY_ORIGIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("username", "customs01",
                                "password", com.sjzl.platform.auth.DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, DEPLOY_ORIGIN))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void preflightFromUnknownOriginIsStillRejected() throws Exception {
        mockMvc.perform(options("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://evil.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void loginPostFromUnknownOriginIsStillRejected() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://evil.example.com")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("username", "customs01",
                                "password", com.sjzl.platform.auth.DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    private String json(Map<String, Object> payload) throws Exception {
        return objectMapper.writeValueAsString(payload);
    }
}