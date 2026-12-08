package com.sjzl.platform.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.auth.DemoAccountStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 统一权限中间件：未登录 401、资源级越权 403、有权放行 200，以及 ABAC 分级/辖区 403。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class PermissionInterceptorTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Test
    void anonymousRequestIsRejectedWith401() throws Exception {
        mockMvc.perform(get("/api/v1/d/suspects"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void roleWithoutResourcePermissionIsRejectedWith403() throws Exception {
        String token = login("analyst01");
        // 数据分析师只有 d:read，无 d:review
        mockMvc.perform(post("/api/v1/d/suspects/101/review")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "已确认", "note", "越权尝试"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void permittedRequestPasses() throws Exception {
        String token = login("customs01");
        mockMvc.perform(get("/api/v1/d/suspects").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void moduleAAccessIsGatedByResourcePermission() throws Exception {
        String customs = login("customs01");
        mockMvc.perform(get("/api/v1/a/quality-reports").header("Authorization", "Bearer " + customs))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/a/classification-rules")
                        .header("Authorization", "Bearer " + customs)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "field", "new_field", "category", "测试", "level", 2))))
                .andExpect(status().isForbidden());
    }

    @Test
    void abacClassificationCeilingRejectsDetailAccess() throws Exception {
        // 海关业务人员分级上限 3，企业 3 为分级 4（核心）
        String token = login("customs01");
        mockMvc.perform(get("/api/v1/entities/3/profile").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void abacJurisdictionRejectsOutOfScopeDetail() throws Exception {
        // 海关业务人员辖区宁波，企业 4 在上海
        String token = login("customs01");
        mockMvc.perform(get("/api/v1/entities/4/profile").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }
}