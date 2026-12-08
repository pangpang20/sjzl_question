package com.sjzl.platform.ingest;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.audit.entity.AuditLog;
import com.sjzl.platform.audit.mapper.AuditLogMapper;
import com.sjzl.platform.auth.DemoAccountStore;
import com.sjzl.platform.client.AlgoClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 导入审计操作人必须取自认证令牌主体，忽略客户端自报的 X-Operator 请求头。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class IngestAuditOperatorTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AuditLogMapper auditLogMapper;

    @MockBean
    AlgoClient algoClient;

    @Test
    void auditOperatorComesFromTokenSubjectNotRequestHeader() throws Exception {
        // 每次调用使用唯一作业引用：同一 JVM 内重跑时，上一次成功写入的审计行不会让
        // 「本次是否真的写入」的断言空过（固定引用会被 like 查询一并命中）。
        String jobRef = "ingest-audit-" + UUID.randomUUID();
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", jobRef,
                "source_sys", "customs_declaration",
                "mode", "full",
                "total_rows", 1,
                "accepted_rows", 1,
                "rejected_rows", 0,
                "blocked", false,
                "mapping_version", "1",
                "mapping_signature", "sig-audit",
                "errors", List.of())));

        String token = login("customs01");
        mockMvc.perform(post("/api/v1/ingest/jobs")
                        .header("Authorization", "Bearer " + token)
                        .header("X-Operator", "spoofed-user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "source_sys", "customs_declaration", "content", "报关单号\nCUS1\n"))))
                .andExpect(status().isCreated());

        // 仅核验本次 run 的审计行：测试 profile 的 H2 内存库跨 Spring 上下文共享，
        // 其它测试类写入的同 op/target 审计行不应参与本断言（否则用例顺序相关）。
        List<AuditLog> audit = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getOp, "INGEST_RUN")
                .eq(AuditLog::getTarget, "source_sys=customs_declaration")
                .like(AuditLog::getDetail, jobRef));
        assertThat(audit).isNotEmpty();
        assertThat(audit).allMatch(log -> "customs01".equals(log.getOperator()));
        assertThat(audit).noneMatch(log -> "spoofed-user".equals(log.getOperator()));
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