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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 模块 A 质量报告「一键阻断 / 解除 / 原因查询」接口测试（开启真实 401/403 语义）。
 *
 * <p>覆盖复审要求的状态转换约束：阻断只能走专用接口、解除只对「已阻断且失败维度已修正」生效、
 * 状态与维度结论必须自洽、六维度不得提交子集、原因先脱敏再落库/审计、读取留痕。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class QualityReportBlockApiTest {

    private static final List<String> DIMENSION_NAMES = List.of(
            "completeness", "validity", "accuracy", "uniqueness", "consistency", "timeliness");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AuditLogMapper auditLogMapper;

    @Test
    void blockPersistsReasonAndAuditThenUnblockReleases() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("reason", "uscc 空值率超阈值，修正后重导"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("阻断"))
                .andExpect(jsonPath("$.block_reason").value("uscc 空值率超阈值，修正后重导"))
                .andExpect(jsonPath("$.blocked_by").value("dataadmin01"))
                .andExpect(jsonPath("$.blocked_at").isNotEmpty());

        mockMvc.perform(get("/api/v1/a/quality-reports/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.block_reason").value("uscc 空值率超阈值，修正后重导"));

        assertThat(auditTargets("QUALITY_BLOCK")).contains("quality_report=" + id);

        // 失败维度未修正前不得解除
        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "已修正并复核"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("失败维度未修正")));

        // 修正维度（保持阻断状态）后解除
        mockMvc.perform(put("/api/v1/a/quality-reports/" + id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("dimensions", dimensions(true)))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("阻断"));

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "已修正并复核"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("通过"))
                .andExpect(jsonPath("$.block_reason").doesNotExist())
                .andExpect(jsonPath("$.blocked_by").doesNotExist());

        assertThat(auditTargets("QUALITY_UNBLOCK")).contains("quality_report=" + id);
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
                .andExpect(jsonPath("$.message").value(containsString("解除阻断")));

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

    @Test
    void unblockRequiresBlockedStatus() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensions(true));

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "误操作"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("未处于阻断状态")));
    }

    @Test
    void unblockRejectsUncorrectedDimensions() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "完整性不达标"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/unblock")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "复核"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("失败维度未修正")));

        mockMvc.perform(get("/api/v1/a/quality-reports/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("阻断"));
    }

    @Test
    void createRejectsDirectBlockStatus() throws Exception {
        String token = login("dataadmin01");

        mockMvc.perform(post("/api/v1/a/quality-reports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload("阻断", dimensions(true)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("一键阻断")));
    }

    @Test
    void updateRejectsDirectBlockStatus() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "通过", dimensions(true));

        mockMvc.perform(put("/api/v1/a/quality-reports/" + id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "阻断"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("一键阻断")));
    }

    @Test
    void createRejectsPassingStatusWithFailingDimension() throws Exception {
        String token = login("dataadmin01");

        mockMvc.perform(post("/api/v1/a/quality-reports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload("通过", dimensionsWithFailingCompleteness()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("不一致")));
    }

    @Test
    void updateRejectsPassingStatusWithFailingDimension() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());

        mockMvc.perform(put("/api/v1/a/quality-reports/" + id)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("status", "通过"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("不一致")));
    }

    @Test
    void rejectsPartialDimensionList() throws Exception {
        String token = login("dataadmin01");
        List<Map<String, Object>> partial = new ArrayList<>(dimensions(true).subList(0, 3));

        mockMvc.perform(post("/api/v1/a/quality-reports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload("通过", partial))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("六个维度")))
                .andExpect(jsonPath("$.message").value(containsString("timeliness")));
    }

    @Test
    void acceptsObjectMetricAndEchoesItBack() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "通过", dimensions(true));

        mockMvc.perform(get("/api/v1/a/quality-reports/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dimensions[0].metric.null_rate").value(0.01))
                .andExpect(jsonPath("$.dimensions[0].metric.required_violations").value(0));
    }

    @Test
    void readIsAuditedWithReportIdAndOperator() throws Exception {
        String token = login("dataadmin01");

        mockMvc.perform(get("/api/v1/a/quality-reports/503").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        List<AuditLog> reads = auditLogMapper.selectList(
                new LambdaQueryWrapper<AuditLog>().eq(AuditLog::getOp, "QUALITY_REPORT_READ"));
        assertThat(reads).anySatisfy(entry -> {
            assertThat(entry.getTarget()).isEqualTo("quality_report=503");
            assertThat(entry.getOperator()).isEqualTo("dataadmin01");
        });
    }

    @Test
    void blockRedactsSensitiveValuesInReportAndAudit() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "reason", "uscc 91310000MA1K35Q123 空值超标，联系电话 13800138000"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.block_reason").value(containsString("***")))
                .andExpect(jsonPath("$.block_reason").value(org.hamcrest.Matchers.not(containsString("91310000MA1K35Q123"))))
                .andExpect(jsonPath("$.block_reason").value(org.hamcrest.Matchers.not(containsString("13800138000"))));

        String detail = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                        .eq(AuditLog::getOp, "QUALITY_BLOCK")
                        .eq(AuditLog::getTarget, "quality_report=" + id))
                .stream().map(AuditLog::getDetail).findFirst().orElseThrow();
        assertThat(detail).doesNotContain("91310000MA1K35Q123").doesNotContain("13800138000").contains("***");
    }

    @Test
    void repeatedBlockWithSameReasonIsIdempotent() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());
        Map<String, Object> body = Map.of("reason", "空值率超阈值");

        MvcResult first = mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode firstJson = objectMapper.readTree(first.getResponse().getContentAsString(StandardCharsets.UTF_8));

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.blocked_at").value(firstJson.get("blocked_at").asText()));

        long audited = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                        .eq(AuditLog::getOp, "QUALITY_BLOCK")
                        .eq(AuditLog::getTarget, "quality_report=" + id))
                .size();
        assertThat(audited).isEqualTo(1);
    }

    @Test
    void repeatedBlockWithDifferentReasonIsRejected() throws Exception {
        String token = login("dataadmin01");
        long id = createReport(token, "警告", dimensionsWithFailingCompleteness());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "首次原因"))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/a/quality-reports/" + id + "/block")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reason", "覆盖原证据"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("先解除阻断")));

        mockMvc.perform(get("/api/v1/a/quality-reports/" + id).header("Authorization", "Bearer " + token))
                .andExpect(jsonPath("$.block_reason").value("首次原因"));
    }

    // ------------------------------------------------------------------ #
    private long createReport(String token, String status, List<Map<String, Object>> dimensions) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/a/quality-reports")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload(status, dimensions))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .get("id").asLong();
    }

    private Map<String, Object> payload(String status, List<Map<String, Object>> dimensions) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source_sys", "customs_declaration");
        body.put("batch_ref", "ingest-test-" + System.nanoTime());
        body.put("null_rate", 0.01);
        body.put("duplicate_rate", 0.0);
        body.put("total_rows", 1000);
        body.put("status", status);
        body.put("jurisdiction", "宁波");
        body.put("dimensions", dimensions);
        return body;
    }

    /** 六维度全通过（metric 一律用 JSON 对象，与算法层 report.dimensions 同构）。 */
    private List<Map<String, Object>> dimensions(boolean allPassed) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String name : DIMENSION_NAMES) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", name);
            item.put("label", name);
            item.put("passed", true);
            item.put("metric", name.equals("completeness")
                    ? Map.of("null_rate", 0.01, "required_violations", 0)
                    : Map.of("rate", 0.0));
            item.put("failure_reason", "");
            items.add(item);
        }
        if (!allPassed) {
            items.get(0).put("passed", false);
        }
        return items;
    }

    private List<Map<String, Object>> dimensionsWithFailingCompleteness() {
        List<Map<String, Object>> items = dimensions(true);
        items.get(0).put("passed", false);
        items.get(0).put("failure_reason", "uscc 空值率超阈值");
        return items;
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

    private List<String> auditTargets(String op) {
        return auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>().eq(AuditLog::getOp, op))
                .stream().map(AuditLog::getTarget).toList();
    }
}