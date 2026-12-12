package com.sjzl.platform;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.audit.entity.AuditLog;
import com.sjzl.platform.audit.mapper.AuditLogMapper;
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

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 模块 A 质量报告「一键阻断 / 解除 / 原因查询」接口测试（开启真实 401/403 语义）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class QualityReportBlockApiTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AuditLogMapper auditLogMapper;

    @Test
    void blockPersistsReasonAndAuditThenUnblockReleases() throws Exception {
        String token = login("dataadmin01");

        mockMvc.perform(post("/api/v1/a/quality-reports/502/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("reason", "uscc 空值率超阈值，修正后重导"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("阻断"))
                .andExpect(jsonPath("$.block_reason").value("uscc 空值率超阈值，修正后重导"))
                .andExpect(jsonPath("$.blocked_by").value("dataadmin01"))
                .andExpect(jsonPath("$.blocked_at").isNotEmpty());

        mockMvc.perform(get("/api/v1/a/quality-reports/502").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.block_reason").value("uscc 空值率超阈值，修正后重导"));

        assertThat(auditOps("QUALITY_BLOCK")).contains("quality_report=502");

        mockMvc.perform(post("/api/v1/a/quality-reports/502/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "已修正并复核"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("通过"))
                .andExpect(jsonPath("$.block_reason").doesNotExist())
                .andExpect(jsonPath("$.blocked_by").doesNotExist());

        assertThat(auditOps("QUALITY_UNBLOCK")).contains("quality_report=502");
    }

    @Test
    void blockRequiresReason() throws Exception {
        String token = login("dataadmin01");

        mockMvc.perform(post("/api/v1/a/quality-reports/504/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void blockedReportCannotBeSilentlyUnblockedByUpdate() throws Exception {
        String token = login("dataadmin01");
        mockMvc.perform(post("/api/v1/a/quality-reports/501/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "测试阻断"))))
                .andExpect(status().isOk());

        mockMvc.perform(put("/api/v1/a/quality-reports/501")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "通过"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("解除阻断")));

        mockMvc.perform(post("/api/v1/a/quality-reports/501/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "清理测试状态"))))
                .andExpect(status().isOk());
    }

    @Test
    void roleWithoutUpdatePermissionIsForbidden() throws Exception {
        String token = login("analyst01");

        mockMvc.perform(post("/api/v1/a/quality-reports/504/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "越权尝试"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("token").asText();
    }

    private java.util.List<String> auditOps(String op) {
        return auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>().eq(AuditLog::getOp, op))
                .stream().map(AuditLog::getTarget).toList();
    }
}