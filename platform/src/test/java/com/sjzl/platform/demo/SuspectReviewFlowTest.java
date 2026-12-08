package com.sjzl.platform.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * D5 核查反馈闭环：核查回写嫌疑状态 + 追加反馈 + 审计留痕（端到端，经 HTTP + 鉴权）。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class SuspectReviewFlowTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AuditLogMapper auditLogMapper;

    @Test
    void reviewWritesBackStatusAndAudits() throws Exception {
        String token = login("customs01");

        mockMvc.perform(post("/api/v1/d/suspects/101/review")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "decision", "已确认", "note", "核查确认存在出口后退运异常"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已确认"))
                .andExpect(jsonPath("$.reviewed_by").value("customs01"))
                .andExpect(jsonPath("$.review_note").value("核查确认存在出口后退运异常"));

        mockMvc.perform(get("/api/v1/d/suspects/101/reviews").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].decision").value("已确认"));

        List<AuditLog> audit = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getOp, "SUSPECT_REVIEW")
                .eq(AuditLog::getTarget, "suspect=101"));
        assertThat(audit).isNotEmpty();
        assertThat(audit.get(0).getOperator()).isEqualTo("customs01");
    }

    @Test
    void confirmWithoutNoteIsRejected() throws Exception {
        String token = login("customs01");
        mockMvc.perform(post("/api/v1/d/suspects/102/review")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("decision", "已确认", "note", ""))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createSuspectRejectsClassificationAboveCeiling() throws Exception {
        String token = login("customs01");
        // 海关业务人员分级上限为 3，请求体声明分类 4（核心）应 403，不得越权造高敏记录。
        mockMvc.perform(post("/api/v1/d/suspects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entity_id", 1, "risk_score", 70, "jurisdiction", "宁波", "classification", 4))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void createSuspectRejectsCrossJurisdiction() throws Exception {
        String token = login("customs01");
        // 海关业务人员辖区为宁波，请求体声明上海辖区应 403。
        mockMvc.perform(post("/api/v1/d/suspects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entity_id", 1, "risk_score", 70, "jurisdiction", "上海", "classification", 3))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void createSuspectWithinScopeSucceedsAndAuditsTokenSubject() throws Exception {
        String token = login("customs01");
        mockMvc.perform(post("/api/v1/d/suspects")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "entity_id", 1, "risk_score", 70, "risk_factors", List.of("测试新增")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.jurisdiction").value("宁波"))
                .andExpect(jsonPath("$.classification").value(3));

        List<AuditLog> audit = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getOp, "SUSPECT_CREATE")
                .eq(AuditLog::getOperator, "customs01"));
        assertThat(audit).isNotEmpty();
    }

    @Test
    void detectionRunsAreFilteredBySubject() throws Exception {
        String customs = login("customs01");
        // 海关业务人员可见本人在种子数据中的检测运行
        mockMvc.perform(get("/api/v1/d/detection-runs").header("Authorization", "Bearer " + customs))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").exists());

        // 算法工程师非全辖区，且未发起过检测运行，应看不到他人运行
        String algo = login("algo01");
        mockMvc.perform(get("/api/v1/d/detection-runs").header("Authorization", "Bearer " + algo))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").doesNotExist());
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