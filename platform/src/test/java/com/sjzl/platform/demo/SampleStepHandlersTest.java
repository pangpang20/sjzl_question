package com.sjzl.platform.demo;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 样例链路 B/C 段血缘：批次参数按 A 的接入批次引用选取、结果按链路 PPRL 批次读取、
 * 候选对按 B 链路批次过滤，避免「就近选取最新批次」造成上下游脱节。
 */
@SpringBootTest
@ActiveProfiles("test")
class SampleStepHandlersTest {

    @Autowired
    SampleStepHandlers handlers;

    @Test
    void batchParamsFollowsUpstreamIngestReference() {
        Map<String, Object> chain = new HashMap<>();
        chain.put("ingest_batch_ref", "ingest-2026-0412");
        SampleStepHandlers.Execution matched = handlers.execute(step("b", "batch-params"), chain, null);
        assertThat(matched.actual().get("batch_id")).isEqualTo(701L);
        assertThat(matched.handoff().get("pprl_batch_id")).isEqualTo(701L);

        // ingest-2026-0402 对应较旧的 702，而不是最近的 701
        Map<String, Object> older = new HashMap<>();
        older.put("ingest_batch_ref", "ingest-2026-0402");
        SampleStepHandlers.Execution olderRun = handlers.execute(step("b", "batch-params"), older, null);
        assertThat(olderRun.actual().get("batch_id")).isEqualTo(702L);

        Map<String, Object> unknown = new HashMap<>();
        unknown.put("ingest_batch_ref", "ingest-none");
        SampleStepHandlers.Execution fallback = handlers.execute(step("b", "batch-params"), unknown, null);
        assertThat(fallback.actual().get("batch_id")).isEqualTo(701L);
        assertThat(fallback.actual().get("chain_fallback")).isEqualTo(true);
    }

    @Test
    void batchResultFollowsChainBatchInsteadOfLatest() {
        Map<String, Object> chain = new HashMap<>();
        chain.put("pprl_batch_id", 702L);
        SampleStepHandlers.Execution executed = handlers.execute(step("b", "batch-result"), chain, null);
        assertThat(executed.actual().get("batch_id")).isEqualTo(702L);
        assertThat(executed.actual().get("candidate_pairs")).isEqualTo(2240);
    }

    @Test
    void candidatePairsFollowChainBatch() {
        Map<String, Object> chain701 = new HashMap<>();
        chain701.put("pprl_batch_id", 701L);
        SampleStepHandlers.Execution run701 = handlers.execute(step("c", "candidate-pairs"), chain701, null);
        assertThat(run701.actual().get("top_pair_id")).isEqualTo(804L);
        assertThat(run701.actual().get("top_pprl_batch_id")).isEqualTo(701L);

        // 702 批次没有 MATCH≥0.85 的候选对 → 回退到该批次候选对池，不应串到 701 的匹配对
        Map<String, Object> chain702 = new HashMap<>();
        chain702.put("pprl_batch_id", 702L);
        SampleStepHandlers.Execution run702 = handlers.execute(step("c", "candidate-pairs"), chain702, null);
        assertThat(run702.actual().get("top_pprl_batch_id")).isEqualTo(702L);
        assertThat((Integer) run702.actual().get("total")).isGreaterThan(0);
        assertThat(run702.actual().get("chain_fallback")).isEqualTo(true);
    }

    private static SampleCatalog.Step step(String module, String key) {
        return SampleCatalog.step(module, key).orElseThrow();
    }
}