package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.ForbiddenException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 样例使用编排：按模块/步骤调用 ModuleA–E Service 真实执行，用 chain_id 串联 A→E 链路。
 *
 * <p>设计约束：</p>
 * <ul>
 *   <li>样例全部只读，不写业务存储，重复执行结果稳定；链路上下文单独存 {@link SampleChainStore}。</li>
 *   <li>真实结果以当前登录主体执行，行级（辖区/分级/时间窗）与列级脱敏照常生效，样例不绕过权限。</li>
 *   <li>模块访问沿用既有 {@link PermissionEvaluator} 的 `module:read` 判定，不新增权限项。</li>
 * </ul>
 */
@Service
public class SampleService {

    private static final Logger log = LoggerFactory.getLogger(SampleService.class);

    /** 链路缺少上游上下文时的样例种子实体（深圳前海速达贸易有限公司）。 */
    static final long DEFAULT_ENTITY_ID = 5L;

    private final ModuleAService moduleA;
    private final ModuleBService moduleB;
    private final ModuleCService moduleC;
    private final ModuleDService moduleD;
    private final ModuleEService moduleE;
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;
    private final SampleChainStore chainStore;

    public SampleService(ModuleAService moduleA, ModuleBService moduleB, ModuleCService moduleC,
                         ModuleDService moduleD, ModuleEService moduleE, PermissionEvaluator evaluator,
                         AuditService auditService, SampleChainStore chainStore) {
        this.moduleA = moduleA;
        this.moduleB = moduleB;
        this.moduleC = moduleC;
        this.moduleD = moduleD;
        this.moduleE = moduleE;
        this.evaluator = evaluator;
        this.auditService = auditService;
        this.chainStore = chainStore;
    }

    /** 模块清单：只返回当前主体具备读权限的模块。 */
    public List<SampleViews.SampleModuleView> modules(UserPrincipal user) {
        return SampleCatalog.modules().stream()
                .filter(module -> evaluator.allows(user, module.permission()))
                .map(module -> new SampleViews.SampleModuleView(module.key(), module.title(), module.description(),
                        module.permission(), module.steps().size(), module.prerequisite()))
                .toList();
    }

    /** 模块详情：链路位置 + 步骤（示例输入 + 预期快照）。 */
    public SampleViews.SampleModuleDetailView module(String moduleKey, UserPrincipal user) {
        SampleCatalog.Module module = requireModule(moduleKey);
        evaluator.require(user, module.permission());
        List<SampleViews.SampleStepView> steps = module.steps().stream()
                .map(step -> new SampleViews.SampleStepView(module.key(), step.index(), step.key(), step.title(),
                        step.instruction(), step.input(), step.expected()))
                .toList();
        return new SampleViews.SampleModuleDetailView(module.key(), module.title(), module.description(),
                module.permission(), module.prerequisite(), module.chainHint(), steps);
    }

    /** 执行一步：真实取数 → 累积链路 → 与预期快照对照 → 返回下一步。 */
    public SampleViews.SampleStepRunView run(String moduleKey, String stepKey, String chainId, UserPrincipal user) {
        SampleCatalog.Module module = requireModule(moduleKey);
        SampleCatalog.Step step = SampleCatalog.step(moduleKey, stepKey)
                .orElseThrow(() -> new NotFoundException("样例步骤不存在: " + moduleKey + "/" + stepKey));
        evaluator.require(user, module.permission());

        String effectiveChainId = chainId == null || chainId.isBlank() ? UUID.randomUUID().toString() : chainId.trim();
        Map<String, Object> upstream = chainStore.snapshot(effectiveChainId);
        Execution execution = execute(step, upstream, user);
        Map<String, Object> chain = chainStore.merge(effectiveChainId, execution.handoff());
        boolean matched = matches(step.expected(), execution.actual());

        auditService.record("SAMPLE_STEP_RUN", user.username(), "sample=" + module.key() + "/" + step.key(), null,
                data("chain_id", effectiveChainId, "matched", matched, "step_index", step.index()));

        String nextModule = null;
        String nextStep = null;
        int index = module.steps().indexOf(step);
        if (index + 1 < module.steps().size()) {
            nextModule = module.key();
            nextStep = module.steps().get(index + 1).key();
        } else {
            Optional<SampleCatalog.Module> following = SampleCatalog.nextModule(module.key());
            if (following.isPresent()) {
                nextModule = following.get().key();
                nextStep = following.get().steps().get(0).key();
            }
        }
        return new SampleViews.SampleStepRunView(effectiveChainId, module.key(), step.index(), step.key(),
                step.title(), step.input(), step.expected(), execution.actual(), matched, chain,
                nextStep, nextModule, LocalDateTime.now());
    }

    private Execution execute(SampleCatalog.Step step, Map<String, Object> chain, UserPrincipal user) {
        return switch (step.module() + "/" + step.key()) {
            case "a/quality-report" -> qualityReport(step, user);
            case "a/classification" -> classification(step, user);
            case "b/batch-params" -> batchParams(chain);
            case "b/batch-result" -> batchResult();
            case "c/candidate-pairs" -> candidatePairs(step);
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
        List<Views.QualityReportView> reports = moduleA.qualityReports(user, null, sourceSys);
        if (reports.isEmpty()) {
            throw new IllegalStateException("当前主体的数据范围内没有 " + sourceSys + " 样例质量报告");
        }
        Views.QualityReportView report = reports.stream()
                .filter(candidate -> "通过".equals(candidate.status()))
                .findFirst()
                .orElse(reports.get(0));
        Map<String, Object> actual = data(
                "report_id", report.id(),
                "source_sys", report.sourceSys(),
                "batch_ref", report.batchRef(),
                "status", report.status(),
                "total_rows", report.totalRows(),
                "null_rate", report.nullRate(),
                "duplicate_rate", report.duplicateRate(),
                "jurisdiction", report.jurisdiction(),
                "chain_fallback", false);
        Map<String, Object> handoff = data("ingest_batch_ref", report.batchRef(),
                "ingest_source_sys", report.sourceSys());
        return new Execution(actual, handoff);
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
        Views.PprlBatchView batch = selectedBatch();
        String activeBlockKeys = activeBlockKeys(batch.blockKeys(), stringList(chain.get("masked_fields")));
        Map<String, Object> actual = data(
                "batch_id", batch.id(),
                "name", batch.name(),
                "status", batch.status(),
                "block_keys", batch.blockKeys(),
                "active_block_keys", activeBlockKeys,
                "bf_qgram", batch.bfQgram(),
                "bf_hash_count", batch.bfHashCount(),
                "epsilon", batch.epsilon(),
                "chain_fallback", false);
        return new Execution(actual, data("pprl_batch_id", batch.id(), "pprl_block_keys", activeBlockKeys,
                "pprl_source_block_keys", batch.blockKeys()));
    }

    private Execution batchResult() {
        Views.PprlBatchView batch = selectedBatch();
        Map<String, Object> actual = data(
                "batch_id", batch.id(),
                "status", batch.status(),
                "candidate_pairs", batch.candidatePairs(),
                "matched_pairs", batch.matchedPairs(),
                "match_rate", batch.matchRate(),
                "chain_fallback", false);
        return new Execution(actual, data("pprl_matched_pairs", batch.matchedPairs(),
                "pprl_candidate_pairs", batch.candidatePairs(), "pprl_match_rate", batch.matchRate()));
    }

    /** 样例批次：最近一次成功运行的 PPRL 批次（无成功批次时取最新批次）。 */
    private Views.PprlBatchView selectedBatch() {
        List<Views.PprlBatchView> batches = moduleB.batches();
        if (batches.isEmpty()) {
            throw new IllegalStateException("演示存储中没有 PPRL 样例批次");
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

    private Execution candidatePairs(SampleCatalog.Step step) {
        String decision = String.valueOf(step.input().getOrDefault("decision", "MATCH"));
        BigDecimal minSimilarity = decimal(step.input().get("min_similarity"));
        List<Views.CandidatePairView> pairs = moduleC.pairs(decision, minSimilarity);
        if (pairs.isEmpty()) {
            throw new IllegalStateException("演示存储中没有候选对样例记录");
        }
        Views.CandidatePairView top = pairs.get(0);
        long matchCount = pairs.stream().filter(pair -> "MATCH".equals(pair.decision())).count();
        Map<String, Object> actual = data(
                "decision", decision,
                "min_similarity", minSimilarity,
                "total", pairs.size(),
                "match_count", matchCount,
                "top_pair_id", top.id(),
                "top_left_entity_id", top.leftEntityId(),
                "top_right_entity_id", top.rightEntityId(),
                "top_similarity", top.similarity(),
                "top_decision", top.decision(),
                "top_basis", top.basis(),
                "chain_fallback", false);
        Map<String, Object> handoff = data("candidate_pair_id", top.id(),
                "candidate_left_entity_id", top.leftEntityId(),
                "candidate_right_entity_id", top.rightEntityId(),
                "candidate_similarity", top.similarity());
        return new Execution(actual, handoff);
    }

    private Execution weakLabels() {
        List<Views.WeakLabelView> labels = moduleC.weakLabels();
        if (labels.isEmpty()) {
            throw new IllegalStateException("演示存储中没有弱监督标签函数");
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
        long entityId = asLong(chain.get("candidate_left_entity_id"), DEFAULT_ENTITY_ID);
        String severity = text(step.input().get("severity"));
        List<Views.PriceAnomalyView> rows = filterByEntity(
                moduleD.priceAnomalies(user, severity, null, null), entityId);
        if (rows.isEmpty() && severity != null) {
            rows = filterByEntity(moduleD.priceAnomalies(user, null, null, null), entityId);
        }
        Fallback fallback = new Fallback(false, "");
        if (rows.isEmpty()) {
            List<Views.PriceAnomalyView> visible = moduleD.priceAnomalies(user, null, null, null);
            if (visible.isEmpty()) {
                throw new IllegalStateException("当前主体的数据范围内没有价格异常样例记录");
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
        long entityId = asLong(chain.get("candidate_left_entity_id"),
                asLong(chain.get("price_anomaly_entity_id"), DEFAULT_ENTITY_ID));
        Integer riskMin = integer(step.input().get("risk_min"));
        List<Views.SuspectView> rows = filterSuspects(moduleD.suspects(user, null, riskMin, null), entityId);
        if (rows.isEmpty() && riskMin != null) {
            rows = filterSuspects(moduleD.suspects(user, null, null, null), entityId);
        }
        Fallback fallback = new Fallback(false, "");
        if (rows.isEmpty()) {
            List<Views.SuspectView> visible = moduleD.suspects(user, null, null, null);
            if (visible.isEmpty()) {
                throw new IllegalStateException("当前主体的数据范围内没有嫌疑样例记录");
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
        long entityId = asLong(chain.get("suspect_entity_id"), asLong(chain.get("risk_entity_id"),
                DEFAULT_ENTITY_ID));
        boolean chained = chain.containsKey("suspect_entity_id");
        try {
            return new ProfileLoad(entityId, moduleE.profile(entityId, user),
                    new Fallback(!chained, chained ? "" : "链路尚未运行到 D：回退到样例种子实体"));
        } catch (NotFoundException | ForbiddenException exception) {
            List<Views.EntityView> entities = moduleE.entities(user);
            if (entities.isEmpty()) {
                throw new IllegalStateException("当前主体的数据范围内没有企业样例记录");
            }
            long fallbackEntityId = entities.get(0).id();
            log.info("样例画像回退：entity={} 不可见（{}），改用可见实体 {}", entityId, exception.getMessage(),
                    fallbackEntityId);
            return new ProfileLoad(fallbackEntityId, moduleE.profile(fallbackEntityId, user),
                    new Fallback(true, "上游实体超出当前主体的数据范围，回退到可见企业"));
        }
    }

    // ------------------------------------------------------------------ 工具

    private SampleCatalog.Module requireModule(String moduleKey) {
        return SampleCatalog.module(moduleKey)
                .orElseThrow(() -> new NotFoundException("样例模块不存在: " + moduleKey));
    }

    private static List<Views.PriceAnomalyView> filterByEntity(List<Views.PriceAnomalyView> rows, long entityId) {
        return rows.stream().filter(row -> row.entityId() == entityId).toList();
    }

    private static List<Views.SuspectView> filterSuspects(List<Views.SuspectView> rows, long entityId) {
        return rows.stream().filter(row -> row.entityId() == entityId).toList();
    }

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

    private static boolean sameValue(Object expected, Object actual) {
        if (expected instanceof Number left && actual instanceof Number right) {
            return new BigDecimal(left.toString()).compareTo(new BigDecimal(right.toString())) == 0;
        }
        if (expected instanceof List<?> left && actual instanceof List<?> right) {
            return left.size() == right.size() && left.containsAll(right);
        }
        return expected == null ? actual == null : expected.equals(actual);
    }

    private static Map<String, Object> data(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return Collections.unmodifiableMap(map);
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

    private record Execution(Map<String, Object> actual, Map<String, Object> handoff) {
    }

    private record Fallback(boolean used, String reason) {
    }

    private record ProfileLoad(long entityId, Map<String, Object> payload, Fallback fallback) {
    }
}