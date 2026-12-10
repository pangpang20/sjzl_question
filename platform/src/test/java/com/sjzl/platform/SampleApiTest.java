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
    void followingStepSkipsModulesWithoutReadPermission() throws Exception {
        // customs01 具备 A/D/E 读权限、但没有 b:read/c:read：跑完 A 后不得被引导到 B/C
        String customs = login("customs01");
        String chainId = CHAIN + "-customs-next";
        JsonNode customsRun = runStep(customs, "a", "classification", chainId);
        JsonNode nextModule = customsRun.get("next_module");
        assertThat(nextModule.isNull() || !List.of("b", "c").contains(nextModule.asText()))
                .as("无 b/c 读权限的主体从 A 推进时不应跳到无权模块")
                .isTrue();
        if (!nextModule.isNull()) {
            assertThat(List.of("a", "d", "e")).contains(nextModule.asText());
        }

        // analyst01 具备全部读权限：A 跑完仍推进到 B
        String analyst = login("analyst01");
        JsonNode analystRun = runStep(analyst, "a", "classification", CHAIN + "-analyst-next");
        assertThat(analystRun.get("next_module").asText()).isEqualTo("b");
    }

    @Test
    void sampleStepRunIsAudited() throws Exception {
        String token = login("analyst01");
        String chainId = CHAIN + "-audit";
        runStep(token, "d", "suspects", chainId);

        List<AuditLog> audit = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getOp, "SAMPLE_STEP_RUN")
                .eq(AuditLog::getTarget, "sample=d/suspects"));
        assertThat(audit)
                .as("本次调用必须新增一条带唯一 chain_id 的审计记录，而不是复用历史行")
                .anySatisfy(entry -> {
                    assertThat(entry.getOperator()).isEqualTo("analyst01");
                    assertThat(entry.getDetail()).contains(chainId);
                });
    }

    @Test
    void stepWithoutUpstreamChainFallsBackToSampleSeed() throws Exception {
        String token = login("analyst01");
        JsonNode run = runStep(token, "e", "risk-profile", CHAIN + "-fresh");
        assertThat(run.get("actual").get("entity_id").asLong()).isEqualTo(5L);
        assertThat(run.get("actual").get("chain_fallback").asBoolean()).isTrue();
    }

    @Test
    void chainContextIsIsolatedPerPrincipal() throws Exception {
        // 主体 A（分析师）在共享 chain_id 上写入自己的 handoff
        String analystToken = login("analyst01");
        String chainId = CHAIN + "-shared";
        JsonNode analystRun = runStep(analystToken, "a", "quality-report", chainId);
        assertThat(analystRun.get("chain").has("ingest_batch_ref")).isTrue();

        // 主体 B（海关）复用同一 chain_id：不得读到他方 handoff，也不回显他方记录 ID
        String customsToken = login("customs01");
        JsonNode customsRun = runStep(customsToken, "d", "price-anomalies", chainId);
        assertThat(customsRun.get("chain").has("ingest_batch_ref"))
                .as("不同主体复用 chain_id 不得继承对方链路上下文")
                .isFalse();
        assertThat(customsRun.get("chain").has("price_anomaly_id")).isTrue();

        // 主体 A 再读同一 chain_id，仍只看到自己的上下文（未被主体 B 覆盖）
        JsonNode analystAgain = runStep(analystToken, "a", "classification", chainId);
        assertThat(analystAgain.get("chain").get("ingest_batch_ref").asText()).isEqualTo("ingest-2026-0412");
        assertThat(analystAgain.get("chain").has("price_anomaly_id")).isFalse();
    }

    @Test
    void restrictedAlgorithmSubjectRunsSampleStepsWithoutServerError() throws Exception {
        // algo01：算法工程师 / 深圳辖区 / 分级上限 2，属辖区与分级双重受限主体
        String token = login("algo01");
        String chainId = CHAIN + "-algo";

        // A：深圳范围内无 customs_declaration 质检报告，应回退到可见批次并标注，而不是 500
        JsonNode a = runStep(token, "a", "quality-report", chainId);
        assertThat(a.get("actual").get("chain_fallback").asBoolean())
                .as("辖区受限主体无对应源系统报告时应回退到可见批次")
                .isTrue();
        assertThat(a.get("actual").get("source_sys").asText()).isNotBlank();
        assertThat(a.get("actual").get("batch_ref").asText()).isNotBlank();

        // B/C：仍能继续读取批次与候选对
        JsonNode b = runStep(token, "b", "batch-params", chainId);
        assertThat(b.get("actual").get("batch_id").asLong()).isEqualTo(701L);
        JsonNode c = runStep(token, "c", "candidate-pairs", chainId);
        assertThat(c.get("actual").get("total").asInt()).isGreaterThan(0);

        // D：algo01 在可见数据范围内没有价格异常记录，应返回语义化 422，而不是 500
        mockMvc.perform(post("/api/v1/samples/d/steps/price-anomalies/run")
                        .param("chain_id", chainId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("SAMPLE_DATA_UNAVAILABLE"));

        // E：上游实体不可见时回退到 algo01 可见的深圳企业，不得 403/500
        JsonNode e = runStep(token, "e", "risk-profile", chainId);
        assertThat(e.get("actual").get("chain_fallback").asBoolean()).isTrue();
        assertThat(e.get("actual").get("entity_id").asLong()).isIn(8L, 12L);
    }

    @Test
    void restrictedCustomsSubjectRunsFullChainWithDeclaredFallbacks() throws Exception {
        // customs01：海关业务人员 / 宁波辖区 / 分级上限 3，A/D/E 可用但看不到深圳上游实体
        String token = login("customs01");
        String chainId = CHAIN + "-customs";

        JsonNode a = runStep(token, "a", "quality-report", chainId);
        assertThat(a.get("actual").get("chain_fallback").asBoolean()).isFalse();

        JsonNode price = runStep(token, "d", "price-anomalies", chainId);
        assertThat(price.get("actual").get("chain_fallback").asBoolean())
                .as("跨辖区上游实体不可见时应回退到可见记录并标注")
                .isTrue();

        JsonNode suspects = runStep(token, "d", "suspects", chainId);
        assertThat(suspects.get("actual").get("entity_id").asLong())
                .as("嫌疑步骤应沿用价格异常步骤实际使用的（回退）实体")
                .isEqualTo(price.get("actual").get("entity_id").asLong());
        assertThat(suspects.get("actual").get("total").asInt()).isGreaterThan(0);

        JsonNode profile = runStep(token, "e", "risk-profile", chainId);
        assertThat(profile.get("actual").get("entity_id").asLong()).isGreaterThan(0L);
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