package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 模块 C：候选对（C1）、弱监督标签函数（C2）、文本基线评测（C3，演示值）。 */
@Service
public class ModuleCService {

    private static final BigDecimal MATCH_THRESHOLD = new BigDecimal("0.85");
    private static final BigDecimal POSSIBLE_THRESHOLD = new BigDecimal("0.60");

    private final DemoStore store;
    private final ViewBuilder views;
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;
    private final AlgoDemoClient algoClient;

    public ModuleCService(DemoStore store, ViewBuilder views, PermissionEvaluator evaluator, AuditService audit,
                          AlgoDemoClient algoClient) {
        this.store = store;
        this.views = views;
        this.evaluator = evaluator;
        this.auditService = audit;
        this.algoClient = algoClient;
    }

    public List<Views.CandidatePairView> pairs(String decision, BigDecimal minSimilarity) {
        return store.candidatePairs.values().stream()
                .filter(pair -> decision == null || decision.isBlank() || decision.equals(pair.decision()))
                .filter(pair -> minSimilarity == null || pair.similarity().compareTo(minSimilarity) >= 0)
                .sorted(Comparator.comparing(Models.CandidatePair::similarity).reversed())
                .map(views::pair).toList();
    }

    public Views.CandidatePairView updateDecision(long id, DemoRequests.CandidateDecisionRequest request,
                                                  UserPrincipal user) {
        Models.CandidatePair existing = require(id);
        String decision = request.decision();
        if (!List.of("MATCH", "POSSIBLE", "UNMATCHED").contains(decision)) {
            throw new IllegalArgumentException("decision 必须是 MATCH/POSSIBLE/UNMATCHED 之一");
        }
        Models.CandidatePair updated = new Models.CandidatePair(id, existing.leftEntityId(),
                existing.rightEntityId(), existing.leftName(), existing.rightName(), existing.similarity(),
                decision, "人工复核调整", existing.createdAt(), existing.pprlBatchId());
        store.candidatePairs.put(id, updated);
        auditService.record("CANDIDATE_DECISION", user.username(), "candidate_pair=" + id, null,
                Map.of("decision", decision));
        return views.pair(updated);
    }

    public List<Views.WeakLabelView> weakLabels() {
        return store.weakLabels.values().stream()
                .sorted(Comparator.comparing(Models.WeakLabel::coverage).reversed())
                .map(views::weakLabel).toList();
    }

    public Views.WeakLabelView toggleWeakLabel(long id, boolean enabled, UserPrincipal user) {
        Models.WeakLabel existing = store.weakLabels.get(id);
        if (existing == null) {
            throw new NotFoundException("标签函数不存在: " + id);
        }
        Models.WeakLabel updated = new Models.WeakLabel(id, existing.name(), existing.rule(), existing.coverage(),
                existing.accuracy(), existing.weight(), enabled);
        store.weakLabels.put(id, updated);
        auditService.record("WEAK_LABEL_TOGGLE", user.username(), "weak_label=" + id, null,
                Map.of("enabled", enabled));
        return views.weakLabel(updated);
    }

    /** 文本基线 Ditto vs GNN 评测（演示值，标注待验证，不作为生产结论）。 */
    public Map<String, Object> metrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("text_baseline_f1", new BigDecimal("0.7812"));
        metrics.put("gnn_f1", new BigDecimal("0.8345"));
        metrics.put("delta_pp", new BigDecimal("5.33"));
        metrics.put("precision", new BigDecimal("0.8411"));
        metrics.put("recall", new BigDecimal("0.8280"));
        metrics.put("dataset", "演示样本（合成 2,400 对）");
        metrics.put("pending_verification", true);
        metrics.put("note", "演示级确定性数值，未在真实政务数据上实测");
        return metrics;
    }

    /** 演示级重跑：按相似度阈值重判决策，并在算法层可用时回填相似度。 */
    public Map<String, Object> run(UserPrincipal user) {
        evaluator.require(user, "c:run");
        List<Models.CandidatePair> all = new ArrayList<>(store.candidatePairs.values());
        List<String> left = all.stream().map(Models.CandidatePair::leftName).toList();
        List<String> right = all.stream().map(Models.CandidatePair::rightName).toList();
        Map<Integer, BigDecimal> similarities = new LinkedHashMap<>();
        algoClient.candidatePairs(left, right).ifPresent(pairs -> {
            for (Map<String, Object> pair : pairs) {
                int index = ((Number) pair.getOrDefault("left_index", 0)).intValue();
                Object value = pair.get("similarity");
                if (value != null) {
                    similarities.put(index, new BigDecimal(String.valueOf(value)));
                }
            }
        });

        int matched = 0;
        int possible = 0;
        for (int i = 0; i < all.size(); i++) {
            Models.CandidatePair pair = all.get(i);
            BigDecimal similarity = similarities.getOrDefault(i, pair.similarity());
            String decision = similarity.compareTo(MATCH_THRESHOLD) >= 0 ? "MATCH"
                    : similarity.compareTo(POSSIBLE_THRESHOLD) >= 0 ? "POSSIBLE" : "UNMATCHED";
            if ("MATCH".equals(decision)) {
                matched++;
            } else if ("POSSIBLE".equals(decision)) {
                possible++;
            }
            store.candidatePairs.put(pair.id(), new Models.CandidatePair(pair.id(), pair.leftEntityId(),
                    pair.rightEntityId(), pair.leftName(), pair.rightName(), similarity, decision,
                    "自动重判（阈值 0.85 / 0.60）", pair.createdAt(), pair.pprlBatchId()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", all.size());
        result.put("matched", matched);
        result.put("possible", possible);
        result.put("unmatched", all.size() - matched - possible);
        result.put("thresholds", Map.of("match", MATCH_THRESHOLD, "possible", POSSIBLE_THRESHOLD));
        auditService.record("ER_RUN", user.username(), "candidate_pairs=" + all.size(), null,
                Map.of("matched", matched, "possible", possible));
        return result;
    }

    private Models.CandidatePair require(long id) {
        Models.CandidatePair pair = store.candidatePairs.get(id);
        if (pair == null) {
            throw new NotFoundException("候选对不存在: " + id);
        }
        return pair;
    }

    @SuppressWarnings("unused")
    private static BigDecimal oneDecimal(BigDecimal value) {
        return value.setScale(1, RoundingMode.HALF_UP);
    }
}