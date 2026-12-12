package com.sjzl.platform.demo;

import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.exception.SampleDataUnavailableException;
import com.sjzl.platform.security.ForbiddenException;
import com.sjzl.platform.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 样例步骤执行器：把「每一步取哪些真实数据、写入哪些链路 handoff」收敛在一处，
 * 与 {@link SampleService} 的权限判定、链路存储、响应组装分离。
 *
 * <p>所有步骤只读：只调用 ModuleA–E Service 的查询方法，不写业务存储。</p>
 */
@Component
public class SampleStepHandlers {

    private static final Logger log = LoggerFactory.getLogger(SampleStepHandlers.class);

    /** 链路缺少上游上下文时的样例种子实体（深圳前海速达贸易有限公司）。 */
    static final long DEFAULT_ENTITY_ID = 5L;

    private final ModuleAService moduleA;
    private final ModuleBService moduleB;
    private final ModuleCService moduleC;
    private final ModuleDService moduleD;
    private final ModuleEService moduleE;

    public SampleStepHandlers(ModuleAService moduleA, ModuleBService moduleB, ModuleCService moduleC,
                              ModuleDService moduleD, ModuleEService moduleE) {
        this.moduleA = moduleA;
        this.moduleB = moduleB;
        this.moduleC = moduleC;
        this.moduleD = moduleD;
        this.moduleE = moduleE;
    }

    /** 一步的执行结果：actual 为后端真实结果，handoff 为写入链路上下文的值。 */
    public record Execution(Map<String, Object> actual, Map<String, Object> handoff) {
    }

    public Execution execute(SampleCatalog.Step step, Map<String, Object> chain, UserPrincipal user) {
        return switch (step.module() + "/" + step.key()) {
            case "a/quality-report" -> qualityReport(step, user);
            case "a/classification" -> classification(step, user);
            case "b/batch-params" -> batchParams(chain);
            case "b/batch-result" -> batchResult(chain);
            case "c/candidate-pairs" -> candidatePairs(step, chain);
            case "c/weak-labels" -> weakLabels();
            case "d/price-anomalies" -> priceAnomalies(step, chain, user);
            case "d/suspects" -> suspects(step, chain, user);
            case "e/risk-profile" -> riskProfile(chain, user);
            case "e/timeline" -> timeline(chain, user);
            default -> throw new NotFoundException("样例步骤不存在: " + step.module() + "/" + step.key());
        };
    }

    // ------------------------------------------------------------------ A 数据接入

    private Execution qualityReport(SampleCatalog.Step step, UserPrincipal user) {
        String sourceSys = String.valueOf(step.input().getOrDefault("source_sys", "customs_declaration"));
        String batchRef = text(step.input().get("batch_ref"));
        String expectedStatus = text(step.input().get("status"));

        Fallback fallback = Fallback.NONE;
        Views.QualityReportView report = pickReport(moduleA.qualityReports(user, null, sourceSys), batchRef,
                expectedStatus);
        if (report == null) {
            // 当前主体在该源系统范围内无可见记录（如辖区/分级受限）：回退到任意可见批次，避免兜底成 500
            report = pickReport(moduleA.qualityReports(user, null, null), batchRef, expectedStatus);
            if (report == null) {
                throw new SampleDataUnavailableException("当前主体的数据范围内没有可用的质量报告样例");
            }
            fallback = new Fallback(true,
                    "当前主体在 " + sourceSys + " 范围内没有样例质量报告，回退到可见批次 " + report.batchRef());
        }
        Map<String, Object> actual = data(
                "report_id", report.id(),
                "source_sys", report.sourceSys(),
                "batch_ref", report.batchRef(),
                "status", report.status(),
                "total_rows", report.totalRows(),
                "null_rate", report.nullRate(),
                "duplicate_rate", report.duplicateRate(),
                "jurisdiction", report.jurisdiction(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        Map<String, Object> handoff = data("ingest_batch_ref", report.batchRef(),
                "ingest_source_sys", report.sourceSys());
        return new Execution(actual, handoff);
    }

    /** 按样例的 batch_ref / status 优先选取质检报告，均不匹配时退回通过结论或首条可见记录。 */
    private static Views.QualityReportView pickReport(List<Views.QualityReportView> candidates,
                                                      String batchRef, String expectedStatus) {
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.stream()
                .filter(report -> batchRef == null || batchRef.equals(report.batchRef()))
                .filter(report -> expectedStatus == null || expectedStatus.equals(report.status()))
                .findFirst()
                .orElseGet(() -> candidates.stream()
                        .filter(report -> batchRef == null || batchRef.equals(report.batchRef()))
                        .findFirst()
                        .orElseGet(() -> candidates.stream()
                                .filter(report -> "通过".equals(report.status()))
                                .findFirst()
                                .orElse(candidates.get(0))));
    }

    private Execution classification(SampleCatalog.Step step, UserPrincipal user) {
        List<String> fields = stringList(step.input().get("fields"));
        List<Views.ClassificationRuleView> rules = moduleA.rules(user).stream()
                .filter(rule -> fields.isEmpty() || fields.contains(rule.field()))
                .toList();
        List<String> maskedFields = rules.stream()
                .filter(rule -> rule.level() > 1)
                .map(Views.ClassificationRuleView::field)
                .toList();
        List<Map<String, Object>> detail = rules.stream()
                .map(rule -> data("field", rule.field(), "level", rule.level(), "strategy", rule.strategy()))
                .toList();
        Map<String, Object> actual = data(
                "fields_count", rules.size(),
                "masked_fields", maskedFields,
                "rules", detail,
                "chain_fallback", false);
        return new Execution(actual, data("masked_fields", maskedFields, "classification_fields_count", rules.size()));
    }

    // ------------------------------------------------------------------ B PPRL

    private Execution batchParams(Map<String, Object> chain) {
        String ingestBatchRef = text(chain.get("ingest_batch_ref"));
        Fallback fallback = Fallback.NONE;
        // 优先按 A 写入的接入批次引用选取对应 PPRL 批次，避免与上游链路脱节
        Views.PprlBatchView batch = batchForIngestRef(ingestBatchRef);
        if (batch == null) {
            batch = selectedBatch();
            if (ingestBatchRef != null) {
                fallback = new Fallback(true, "上游接入批次 " + ingestBatchRef + " 没有对应 PPRL 批次，回退到最近成功批次");
            }
        }
        String activeBlockKeys = activeBlockKeys(batch.blockKeys(), stringList(chain.get("masked_fields")));
        Map<String, Object> actual = data(
                "batch_id", batch.id(),
                "name", batch.name(),
                "ingest_batch_ref", batch.ingestBatchRef(),
                "status", batch.status(),
                "block_keys", batch.blockKeys(),
                "active_block_keys", activeBlockKeys,
                "bf_qgram", batch.bfQgram(),
                "bf_hash_count", batch.bfHashCount(),
                "epsilon", batch.epsilon(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        return new Execution(actual, data("pprl_batch_id", batch.id(), "pprl_block_keys", activeBlockKeys,
                "pprl_source_block_keys", batch.blockKeys()));
    }

    /** 按 A 的接入批次引用选择 PPRL 批次：优先成功批次，其次任意状态，无匹配返回 null。 */
    private Views.PprlBatchView batchForIngestRef(String ingestBatchRef) {
        if (ingestBatchRef == null) {
            return null;
        }
        List<Views.PprlBatchView> matches = moduleB.batches().stream()
                .filter(batch -> ingestBatchRef.equals(batch.ingestBatchRef()))
                .toList();
        return matches.stream()
                .filter(batch -> "SUCCEEDED".equals(batch.status()))
                .findFirst()
                .orElse(matches.isEmpty() ? null : matches.get(0));
    }

    private Execution batchResult(Map<String, Object> chain) {
        long chainedBatchId = asLong(chain.get("pprl_batch_id"), -1L);
        Fallback fallback = Fallback.NONE;
        // 按链路记录的批次读取结果，避免参数步骤与结果步骤各自选取「最新批次」而不一致
        Views.PprlBatchView batch = batchById(chainedBatchId);
        if (batch == null) {
            batch = selectedBatch();
            if (chainedBatchId > 0) {
                fallback = new Fallback(true, "链路批次 " + chainedBatchId + " 不存在，回退到最近成功批次");
            }
        }
        Map<String, Object> actual = data(
                "batch_id", batch.id(),
                "status", batch.status(),
                "candidate_pairs", batch.candidatePairs(),
                "matched_pairs", batch.matchedPairs(),
                "match_rate", batch.matchRate(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        return new Execution(actual, data("pprl_matched_pairs", batch.matchedPairs(),
                "pprl_candidate_pairs", batch.candidatePairs(), "pprl_match_rate", batch.matchRate()));
    }

    private Views.PprlBatchView batchById(long id) {
        if (id <= 0) {
            return null;
        }
        return moduleB.batches().stream().filter(batch -> batch.id() == id).findFirst().orElse(null);
    }

    /** 样例批次：最近一次成功运行的 PPRL 批次（无成功批次时取最新批次）。 */
    private Views.PprlBatchView selectedBatch() {
        List<Views.PprlBatchView> batches = moduleB.batches();
        if (batches.isEmpty()) {
            throw new SampleDataUnavailableException("演示存储中没有 PPRL 样例批次");
        }
        return batches.stream()
                .filter(batch -> "SUCCEEDED".equals(batch.status()))
                .findFirst()
                .orElse(batches.get(0));
    }

    /**
     * 可用分块键：分块键必须是可共享前缀，脱敏字段（分级 > 1）不得进入。
     * 该口径承接 A 的分级样例，保证 PPRL 只用非敏感前缀参与比对。
     */
    static String activeBlockKeys(String blockKeys, List<String> maskedFields) {
        List<String> keys = new ArrayList<>();
        for (String key : blockKeys.split(",")) {
            String candidate = key.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            boolean masked = maskedFields.stream()
                    .anyMatch(field -> candidate.equals(field) || candidate.startsWith(field + "_"));
            if (!masked) {
                keys.add(candidate);
            }
        }
        return keys.isEmpty() ? "name_prefix" : String.join(",", keys);
    }

    // ------------------------------------------------------------------ C 实体解析

    private Execution candidatePairs(SampleCatalog.Step step, Map<String, Object> chain) {
        String decision = String.valueOf(step.input().getOrDefault("decision", "MATCH"));
        BigDecimal minSimilarity = decimal(step.input().get("min_similarity"));
        long pprlBatchId = asLong(chain.get("pprl_batch_id"), -1L);
        Fallback fallback = Fallback.NONE;
        List<Views.CandidatePairView> pairs = moduleC.pairs(decision, minSimilarity);
        if (pprlBatchId > 0) {
            // 优先取 B 链路批次下的候选对，保持 C 与上游 PPRL 批次一致
            List<Views.CandidatePairView> batchPairs = pairs.stream()
                    .filter(pair -> pair.pprlBatchId() == pprlBatchId)
                    .toList();
            if (!batchPairs.isEmpty()) {
                pairs = batchPairs;
            } else {
                List<Views.CandidatePairView> batchPool = moduleC.pairs(null, null).stream()
                        .filter(pair -> pair.pprlBatchId() == pprlBatchId)
                        .toList();
                if (!batchPool.isEmpty()) {
                    pairs = batchPool;
                    fallback = new Fallback(true,
                            "当前判定/相似度条件下 PPRL 批次 " + pprlBatchId + " 无候选对，回退到该批次候选对池");
                }
            }
        }
        if (pairs.isEmpty()) {
            // 当前判定/相似度条件下没有候选对：回退到候选对池并显式标注，避免兜底成 500
            pairs = moduleC.pairs(null, null);
            if (pairs.isEmpty()) {
                throw new SampleDataUnavailableException("演示存储中没有候选对样例记录");
            }
            fallback = new Fallback(true, "当前判定/相似度条件下没有候选对，回退到可见候选对池");
        }
        Views.CandidatePairView top = pairs.get(0);
        long matchCount = pairs.stream().filter(pair -> "MATCH".equals(pair.decision())).count();
        Map<String, Object> actual = data(
                "decision", decision,
                "min_similarity", minSimilarity,
                "pprl_batch_id", pprlBatchId,
                "total", pairs.size(),
                "match_count", matchCount,
                "top_pair_id", top.id(),
                "top_pprl_batch_id", top.pprlBatchId(),
                "top_left_entity_id", top.leftEntityId(),
                "top_right_entity_id", top.rightEntityId(),
                "top_similarity", top.similarity(),
                "top_decision", top.decision(),
                "top_basis", top.basis(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        Map<String, Object> handoff = data("candidate_pair_id", top.id(),
                "candidate_left_entity_id", top.leftEntityId(),
                "candidate_right_entity_id", top.rightEntityId(),
                "candidate_similarity", top.similarity());
        return new Execution(actual, handoff);
    }

    private Execution weakLabels() {
        List<Views.WeakLabelView> labels = moduleC.weakLabels();
        if (labels.isEmpty()) {
            throw new SampleDataUnavailableException("演示存储中没有弱监督标签函数");
        }
        Views.WeakLabelView top = labels.get(0);
        long enabled = labels.stream().filter(Views.WeakLabelView::enabled).count();
        Map<String, Object> actual = data(
                "total", labels.size(),
                "enabled_count", enabled,
                "top_label_name", top.name(),
                "top_label_rule", top.rule(),
                "top_label_coverage", top.coverage(),
                "top_label_accuracy", top.accuracy(),
                "chain_fallback", false);
        return new Execution(actual, data("weak_label_count", labels.size(), "weak_label_coverage", top.coverage()));
    }

    // ------------------------------------------------------------------ D 套退税识别

    private Execution priceAnomalies(SampleCatalog.Step step, Map<String, Object> chain, UserPrincipal user) {
        boolean chained = chain.containsKey("candidate_left_entity_id");
        long entityId = asLong(chain.get("candidate_left_entity_id"), DEFAULT_ENTITY_ID);
        Fallback fallback = chained ? Fallback.NONE
                : new Fallback(true, "链路缺少上游实体：使用样例种子实体 " + DEFAULT_ENTITY_ID);
        String severity = text(step.input().get("severity"));
        List<Views.PriceAnomalyView> rows = filterByEntity(
                moduleD.priceAnomalies(user, severity, null, null), entityId);
        if (rows.isEmpty() && severity != null) {
            rows = filterByEntity(moduleD.priceAnomalies(user, null, null, null), entityId);
            if (!rows.isEmpty()) {
                fallback = new Fallback(true, "当前主体可见范围内没有该严重度的记录，回退到同实体其他严重度");
            }
        }
        if (rows.isEmpty()) {
            List<Views.PriceAnomalyView> visible = moduleD.priceAnomalies(user, null, null, null);
            if (visible.isEmpty()) {
                throw new SampleDataUnavailableException("当前主体的数据范围内没有价格异常样例记录");
            }
            rows = List.of(visible.get(0));
            entityId = rows.get(0).entityId();
            fallback = new Fallback(true, "当前数据范围内没有上游实体记录，回退到可见样例记录");
        }
        Views.PriceAnomalyView top = rows.get(0);
        Map<String, Object> actual = data(
                "entity_id", entityId,
                "entity_name", top.entityName(),
                "total", rows.size(),
                "top_anomaly_id", top.id(),
                "top_hs_code", top.hsCode(),
                "top_declared_price", top.declaredPrice(),
                "top_benchmark_price", top.benchmarkPrice(),
                "top_deviation_pct", top.deviationPct(),
                "top_severity", top.severity(),
                "top_status", top.status(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        return new Execution(actual, data("price_anomaly_id", top.id(), "price_anomaly_entity_id", entityId));
    }

    private Execution suspects(SampleCatalog.Step step, Map<String, Object> chain, UserPrincipal user) {
        // 优先沿用上一步实际使用的实体（考虑回退后的实体），再退回 C 的候选对实体
        boolean chained = chain.containsKey("price_anomaly_entity_id")
                || chain.containsKey("candidate_left_entity_id");
        long entityId = asLong(chain.get("price_anomaly_entity_id"),
                asLong(chain.get("candidate_left_entity_id"), DEFAULT_ENTITY_ID));
        Fallback fallback = chained ? Fallback.NONE
                : new Fallback(true, "链路缺少上游实体：使用样例种子实体 " + DEFAULT_ENTITY_ID);
        Integer riskMin = integer(step.input().get("risk_min"));
        List<Views.SuspectView> rows = filterSuspects(moduleD.suspects(user, null, riskMin, null), entityId);
        if (rows.isEmpty() && riskMin != null) {
            rows = filterSuspects(moduleD.suspects(user, null, null, null), entityId);
            if (!rows.isEmpty()) {
                fallback = new Fallback(true, "当前主体可见范围内没有达到风险分下限的记录，回退到同实体全部记录");
            }
        }
        if (rows.isEmpty()) {
            List<Views.SuspectView> visible = moduleD.suspects(user, null, null, null);
            if (visible.isEmpty()) {
                throw new SampleDataUnavailableException("当前主体的数据范围内没有嫌疑样例记录");
            }
            rows = List.of(visible.get(0));
            entityId = rows.get(0).entityId();
            fallback = new Fallback(true, "当前数据范围内没有上游实体记录，回退到可见样例记录");
        }
        Views.SuspectView top = rows.get(0);
        Map<String, Object> actual = data(
                "entity_id", entityId,
                "total", rows.size(),
                "top_suspect_id", top.id(),
                "top_risk_score", top.riskScore(),
                "top_status", top.status(),
                "top_risk_factor_count", top.riskFactors().size(),
                "chain_fallback", fallback.used(),
                "fallback_reason", fallback.reason());
        Map<String, Object> handoff = data("suspect_id", top.id(), "suspect_entity_id", entityId,
                "suspect_risk_score", top.riskScore());
        return new Execution(actual, handoff);
    }

    // ------------------------------------------------------------------ E 风险治理

    private Execution riskProfile(Map<String, Object> chain, UserPrincipal user) {
        ProfileLoad load = loadProfile(chain, user);
        Map<String, Object> payload = load.payload();
        Map<String, Object> risk = asMap(payload.get("risk"));
        Map<String, Object> actual = data(
                "entity_id", load.entityId(),
                "risk", risk,
                "risk_score", risk.get("score"),
                "risk_level", risk.get("level"),
                "risk_factors", risk.get("factors"),
                "suspect_count", sizeOf(payload.get("suspects")),
                "price_anomaly_count", sizeOf(payload.get("price_anomalies")),
                "three_flow_count", sizeOf(payload.get("three_flows")),
                "chain_fallback", load.fallback().used(),
                "fallback_reason", load.fallback().reason());
        Map<String, Object> handoff = data("risk_entity_id", load.entityId(),
                "risk_score", risk.get("score"), "risk_level", risk.get("level"));
        return new Execution(actual, handoff);
    }

    private Execution timeline(Map<String, Object> chain, UserPrincipal user) {
        ProfileLoad load = loadProfile(chain, user);
        Map<String, Object> payload = load.payload();
        Map<String, Object> graph = asMap(payload.get("graph"));
        List<?> timeline = payload.get("timeline") instanceof List<?> list ? list : List.of();
        Map<String, Object> actual = data(
                "entity_id", load.entityId(),
                "timeline_count", timeline.size(),
                "timeline", timeline,
                "graph_nodes", sizeOf(graph.get("nodes")),
                "graph_edges", sizeOf(graph.get("edges")),
                "chain_fallback", load.fallback().used(),
                "fallback_reason", load.fallback().reason());
        return new Execution(actual, Map.of());
    }

    /**
     * 按链路取实体画像：优先 D 写入的嫌疑实体；跨辖区/分级不可见时回退到当前主体可见的第一个企业。
     */
    private ProfileLoad loadProfile(Map<String, Object> chain, UserPrincipal user) {
        long entityId = asLong(chain.get("suspect_entity_id"),
                asLong(chain.get("risk_entity_id"), DEFAULT_ENTITY_ID));
        boolean chained = chain.containsKey("suspect_entity_id");
        try {
            return new ProfileLoad(entityId, moduleE.profile(entityId, user),
                    chained ? Fallback.NONE : new Fallback(true, "链路尚未运行到 D：回退到样例种子实体"));
        } catch (NotFoundException | ForbiddenException exception) {
            List<Views.EntityView> entities = moduleE.entities(user);
            if (entities.isEmpty()) {
                throw new SampleDataUnavailableException("当前主体的数据范围内没有企业样例记录");
            }
            long fallbackEntityId = entities.get(0).id();
            log.info("样例画像回退：entity={} 不可见（{}），改用可见实体 {}", entityId, exception.getMessage(),
                    fallbackEntityId);
            return new ProfileLoad(fallbackEntityId, moduleE.profile(fallbackEntityId, user),
                    new Fallback(true, "上游实体超出当前主体的数据范围，回退到可见企业"));
        }
    }

    // ------------------------------------------------------------------ 工具

    /**
     * 预期快照对照：只比对 expected 出现的键（数值按数值比较、列表按集合比较），仅作展示提示，
     * 不同登录主体的行级裁剪会让 actual 变化，不据此判失败。
     */
    static boolean matches(Map<String, Object> expected, Map<String, Object> actual) {
        for (Map.Entry<String, Object> entry : expected.entrySet()) {
            if (!actual.containsKey(entry.getKey())) {
                return false;
            }
            if (!sameValue(entry.getValue(), actual.get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }

    /** 有序键值对构造（保持 JSON 字段顺序稳定，便于前端对照展示）。 */
    static Map<String, Object> data(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }

    private static boolean sameValue(Object expected, Object actual) {
        if (expected instanceof Number left && actual instanceof Number right) {
            return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
        }
        if (expected instanceof List<?> left && actual instanceof List<?> right) {
            if (left.size() != right.size()) {
                return false;
            }
            // 按多重集比较：元素重复分布不同（如 [a,a,b] vs [a,b,b]）不应判为一致
            List<Object> remaining = new ArrayList<>(right);
            for (Object item : left) {
                if (!remaining.remove(item)) {
                    return false;
                }
            }
            return remaining.isEmpty();
        }
        return expected == null ? actual == null : expected.equals(actual);
    }

    private static List<Views.PriceAnomalyView> filterByEntity(List<Views.PriceAnomalyView> rows, long entityId) {
        return rows.stream().filter(row -> row.entityId() == entityId).toList();
    }

    private static List<Views.SuspectView> filterSuspects(List<Views.SuspectView> rows, long entityId) {
        return rows.stream().filter(row -> row.entityId() == entityId).toList();
    }

    private static List<String> stringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().map(String::valueOf).toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static int sizeOf(Object value) {
        return value instanceof List<?> list ? list.size() : 0;
    }

    private static long asLong(Object value, long fallback) {
        return value instanceof Number number ? number.longValue() : fallback;
    }

    private static Integer integer(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        return text.isEmpty() ? null : text;
    }

    private static BigDecimal decimal(Object value) {
        if (value instanceof Number number) {
            return new BigDecimal(number.toString());
        }
        if (value instanceof String text && !text.isBlank()) {
            return new BigDecimal(text.trim());
        }
        return null;
    }

    private record Fallback(boolean used, String reason) {
        static final Fallback NONE = new Fallback(false, "");
    }

    private record ProfileLoad(long entityId, Map<String, Object> payload, Fallback fallback) {
    }
}