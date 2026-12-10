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
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 样例使用（A–E 端到端引导）接口测试：权限语义、未知模块/步骤、同 chain_id 全链路衔接、只读幂等。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "sjzl.security.enabled=true")
class SampleApiTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AuditLogMapper auditLogMapper;

    private static final String CHAIN = "it-chain-sample-1";
    private static final List<String> MODULES = List.of("a", "b", "c", "d", "e");

    @Test
    void modulesRequireLogin() throws Exception {
        mockMvc.perform(get("/api/v1/samples"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    void modulesAreFilteredByReadPermission() throws Exception {
        // 分析师具备 A–E 全部读权限
        JsonNode analyst = listModules(login("analyst01"));
        List<String> codes = new ArrayList<>();
        analyst.forEach(node -> codes.add(node.get("module").asText()));
        assertThat(codes).containsExactlyElementsOf(MODULES);
        analyst.forEach(node -> assertThat(node.get("steps").asInt()).isGreaterThan(0));

        // 海关业务人员只有 A/D/E 读权限，不应看到 B/C 样例
        JsonNode customs = listModules(login("customs01"));
        List<String> customsCodes = new ArrayList<>();
        customs.forEach(node -> customsCodes.add(node.get("module").asText()));
        assertThat(customsCodes).contains("a", "d", "e").doesNotContain("b", "c");
    }

    @Test
    void moduleWithoutReadPermissionIsForbidden() throws Exception {
        String token = login("customs01");
        mockMvc.perform(get("/api/v1/samples/b").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void unknownModuleAndStepAreNotFound() throws Exception {
        String token = login("analyst01");
        mockMvc.perform(get("/api/v1/samples/zzz").header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mockMvc.perform(post("/api/v1/samples/a/steps/no-such-step/run")
                        .param("chain_id", CHAIN)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void chainRunsFromAToEAndLinksUpstreamOutputs() throws Exception {
        String token = login("analyst01");
        String chainId = CHAIN + "-e2e";
        JsonNode lastChain = objectMapper.createObjectNode();

        for (String module : MODULES) {
            JsonNode detail = moduleDetail(token, module);
            JsonNode steps = detail.get("steps");
            assertThat(steps.size()).isGreaterThan(0);
            for (JsonNode step : steps) {
                String stepKey = step.get("key").asText();
                JsonNode run = runStep(token, module, stepKey, chainId);

                assertThat(run.get("chain_id").asText()).isEqualTo(chainId);
                assertThat(run.get("module").asText()).isEqualTo(module);
                assertThat(run.get("step").asText()).isEqualTo(stepKey);
                assertThat(run.get("expected").size()).isGreaterThan(0);
                assertThat(run.get("matched").asBoolean())
                        .as("expected 快照应与 analyst01 视角的真实结果一致: %s/%s", module, stepKey)
                        .isTrue();
                assertThat(run.get("actual").size()).isGreaterThan(0);
                assertThat(run.get("executed_at").asText()).isNotBlank();
                lastChain = run.get("chain");
            }
        }

        // 链路：A 产出批次引用 → B 产出 PPRL 批次 → C 产出候选对 → D 产出嫌疑实体 → E 用该实体出画像
        assertThat(lastChain.get("ingest_batch_ref").asText()).isEqualTo("ingest-2026-0412");
        assertThat(lastChain.get("pprl_batch_id").asLong()).isEqualTo(701L);
        assertThat(lastChain.get("candidate_pair_id").asLong()).isEqualTo(804L);
        assertThat(lastChain.get("suspect_entity_id").asLong()).isEqualTo(5L);
        assertThat(lastChain.get("suspect_id").asLong()).isEqualTo(105L);

        JsonNode profile = runStep(token, "e", "risk-profile", chainId);
        assertThat(profile.get("actual").get("entity_id").asLong()).isEqualTo(5L);
        assertThat(profile.get("actual").get("risk").get("score").asInt()).isEqualTo(71);
        assertThat(profile.get("actual").get("risk").get("level").asText()).isEqualTo("高");
        assertThat(profile.get("actual").get("chain_fallback").asBoolean()).isFalse();
    }

    @Test
    void overlongChainIdIsRejected() throws Exception {
        String token = login("analyst01");
        mockMvc.perform(post("/api/v1/samples/a/steps/quality-report/run")
                        .param("chain_id", "x".repeat(129))
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void repeatedStepRunOnSameChainIsStable() throws Exception {
        String token = login("analyst01");
        String chainId = CHAIN + "-idem";
        JsonNode first = runStep(token, "a", "quality-report", chainId);
        JsonNode second = runStep(token, "a", "quality-report", chainId);
        assertThat(second.get("actual")).isEqualTo(first.get("actual"));
        assertThat(second.get("expected")).isEqualTo(first.get("expected"));
    }

    @Test
    void sampleStepRunIsAudited() throws Exception {
        String token = login("analyst01");
        String chainId = CHAIN + "-audit";
        runStep(token, "d", "suspects", chainId);

        List<AuditLog> audit = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getOp, "SAMPLE_STEP_RUN")
                .eq(AuditLog::getTarget, "sample=d/suspects"));
        assertThat(audit).isNotEmpty();
        assertThat(audit.get(audit.size() - 1).getOperator()).isEqualTo("analyst01");
    }

    @Test
    void stepWithoutUpstreamChainFallsBackToSampleSeed() throws Exception {
        String token = login("analyst01");
        JsonNode run = runStep(token, "e", "risk-profile", CHAIN + "-fresh");
        assertThat(run.get("actual").get("entity_id").asLong()).isEqualTo(5L);
        assertThat(run.get("actual").get("chain_fallback").asBoolean()).isTrue();
    }

    private JsonNode listModules(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/samples").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode moduleDetail(String token, String module) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/samples/" + module)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode runStep(String token, String module, String step, String chainId) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/samples/" + module + "/steps/" + step + "/run")
                        .param("chain_id", chainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("username", username, "password", DemoAccountStore.DEMO_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("token").asText();
    }
}