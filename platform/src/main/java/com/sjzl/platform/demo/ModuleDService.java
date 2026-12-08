package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.RowLevelFilter;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 模块 D：价格异常（D2）、三流合一（D3）、嫌疑清单与核查反馈（D5）、检测运行（D1~D4 演示编排）。 */
@Service
public class ModuleDService {

    public static final Set<String> REVIEW_DECISIONS = Set.of("待核查", "已确认", "已排除");

    private final DemoStore store;
    private final ViewBuilder views;
    private final RowLevelFilter rowFilter = new RowLevelFilter();
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;
    private final AlgoDemoClient algoClient;

    public ModuleDService(DemoStore store, ViewBuilder views, PermissionEvaluator evaluator,
                          AuditService auditService, AlgoDemoClient algoClient) {
        this.store = store;
        this.views = views;
        this.evaluator = evaluator;
        this.auditService = auditService;
        this.algoClient = algoClient;
    }

    // ------------------------------------------------------------------ 价格异常
    public List<Views.PriceAnomalyView> priceAnomalies(UserPrincipal user, String severity, String status,
                                                       String keyword) {
        List<Models.PriceAnomaly> rows = store.priceAnomalies.values().stream()
                .filter(anomaly -> severity == null || severity.isBlank() || severity.equals(anomaly.severity()))
                .filter(anomaly -> status == null || status.isBlank() || status.equals(anomaly.status()))
                .filter(anomaly -> keyword == null || keyword.isBlank()
                        || anomaly.entityName().contains(keyword) || anomaly.hsCode().contains(keyword))
                .sorted(Comparator.comparing(Models.PriceAnomaly::deviationPct).reversed())
                .toList();
        return rowFilter.filter(user, rows).stream().map(anomaly -> views.price(anomaly, user)).toList();
    }

    public Views.PriceAnomalyView updatePriceStatus(long id, String status, UserPrincipal user) {
        Models.PriceAnomaly existing = require(store.priceAnomalies, id, "价格异常记录不存在: ");
        evaluator.requireAccess(user, existing, "d:update");
        Models.PriceAnomaly updated = new Models.PriceAnomaly(existing.id(), existing.entityId(),
                existing.entityName(), existing.hsCode(), existing.declaredPrice(), existing.benchmarkPrice(),
                existing.deviationPct(), existing.severity(), existing.jurisdiction(), existing.classification(),
                existing.createdAt(), status);
        store.priceAnomalies.put(id, updated);
        auditService.record("PRICE_ANOMALY_UPDATE", user.username(), "price_anomaly=" + id, null,
                Map.of("status", status));
        return views.price(updated, user);
    }

    // ------------------------------------------------------------------ 三流合一
    public List<Views.ThreeFlowView> threeFlows(UserPrincipal user, String conclusion, String status) {
        List<Models.ThreeFlow> rows = store.threeFlows.values().stream()
                .filter(flow -> conclusion == null || conclusion.isBlank() || flow.conclusion().contains(conclusion))
                .filter(flow -> status == null || status.isBlank() || status.equals(flow.status()))
                .sorted(Comparator.comparing(Models.ThreeFlow::deviationPct).reversed())
                .toList();
        return rowFilter.filter(user, rows).stream().map(flow -> views.threeFlow(flow, user)).toList();
    }

    public Views.ThreeFlowView recomputeThreeFlow(long id, UserPrincipal user) {
        Models.ThreeFlow existing = require(store.threeFlows, id, "三流记录不存在: ");
        evaluator.requireAccess(user, existing, "d:run");
        Map<String, Object> result = algoClient
                .threeFlow(existing.customsValue(), existing.forexValue(), existing.refundValue())
                .orElseGet(() -> localThreeFlow(existing.customsValue(), existing.forexValue(), existing.refundValue()));
        BigDecimal deviation = new BigDecimal(String.valueOf(result.get("deviation_pct")));
        String conclusion = String.valueOf(result.get("conclusion"));
        Models.ThreeFlow updated = new Models.ThreeFlow(existing.id(), existing.entityId(), existing.entityName(),
                existing.customsValue(), existing.forexValue(), existing.refundValue(),
                deviation.setScale(1, RoundingMode.HALF_UP), conclusion, existing.jurisdiction(),
                existing.classification(), existing.createdAt(), existing.status());
        store.threeFlows.put(id, updated);
        auditService.record("THREE_FLOW_RECOMPUTE", user.username(), "three_flow=" + id, null,
                Map.of("conclusion", conclusion, "deviation_pct", deviation));
        return views.threeFlow(updated, user);
    }

    // ------------------------------------------------------------------ 嫌疑清单
    public List<Views.SuspectView> suspects(UserPrincipal user, String status, Integer riskMin, String keyword) {
        List<Models.Suspect> rows = store.suspects.values().stream()
                .filter(suspect -> status == null || status.isBlank() || status.equals(suspect.status()))
                .filter(suspect -> riskMin == null || suspect.riskScore() >= riskMin)
                .filter(suspect -> keyword == null || keyword.isBlank() || suspect.entityName().contains(keyword))
                .sorted(Comparator.comparing(Models.Suspect::riskScore).reversed())
                .toList();
        return rowFilter.filter(user, rows).stream().map(suspect -> views.suspect(suspect, user)).toList();
    }

    public Views.SuspectView suspect(long id, UserPrincipal user) {
        Models.Suspect suspect = require(store.suspects, id, "嫌疑记录不存在: ");
        evaluator.requireAccess(user, suspect, "d:read");
        return views.suspect(suspect, user);
    }

    public Views.SuspectView createSuspect(DemoRequests.SuspectRequest request, UserPrincipal user) {
        if (request.riskScore() == null || request.riskScore() < 0 || request.riskScore() > 100) {
            throw new IllegalArgumentException("risk_score 必须在 0~100 之间");
        }
        String entityName = request.entityName();
        if ((entityName == null || entityName.isBlank()) && request.entityId() != null) {
            Models.Entity entity = store.entity(request.entityId());
            if (entity == null) {
                throw new NotFoundException("企业不存在: " + request.entityId());
            }
            entityName = entity.name();
        }
        if (entityName == null || entityName.isBlank()) {
            throw new IllegalArgumentException("entity_name 或 entity_id 至少提供一个");
        }
        String jurisdiction = blankTo(request.jurisdiction(), user.jurisdiction());
        int classification = request.classification() == null ? 3 : request.classification();
        if (classification < 1 || classification > 4) {
            throw new IllegalArgumentException("classification 必须在 1~4 之间");
        }
        long id = store.nextId();
        Models.Suspect suspect = new Models.Suspect(id,
                request.entityId() == null ? 0 : request.entityId(), entityName, request.riskScore(),
                request.riskFactors() == null ? List.of() : request.riskFactors(),
                normalizeStatus(request.status(), "待核查"), jurisdiction, classification,
                LocalDateTime.now(), null, null, null);
        // 写操作越权判定：请求体自带的分级/辖区必须落在主体授权范围内，否则 403（不可借 create 越权造高敏/跨辖区记录）。
        evaluator.requireAccess(user, suspect, "d:create");
        store.suspects.put(id, suspect);
        auditService.record("SUSPECT_CREATE", user.username(), "suspect=" + id, null,
                Map.of("risk_score", suspect.riskScore(), "status", suspect.status(),
                        "jurisdiction", suspect.jurisdiction(), "classification", suspect.classification()));
        return views.suspect(suspect, user);
    }

    public Views.SuspectView updateSuspect(long id, DemoRequests.SuspectRequest request, UserPrincipal user) {
        Models.Suspect existing = require(store.suspects, id, "嫌疑记录不存在: ");
        evaluator.requireAccess(user, existing, "d:update");
        int riskScore = request.riskScore() == null ? existing.riskScore() : request.riskScore();
        if (riskScore < 0 || riskScore > 100) {
            throw new IllegalArgumentException("risk_score 必须在 0~100 之间");
        }
        Models.Suspect updated = new Models.Suspect(id, existing.entityId(),
                blankTo(request.entityName(), existing.entityName()), riskScore,
                request.riskFactors() == null ? existing.riskFactors() : request.riskFactors(),
                normalizeStatus(request.status(), existing.status()),
                existing.jurisdiction(), existing.classification(), existing.createdAt(),
                existing.reviewedBy(), existing.reviewNote(), existing.reviewedAt());
        store.suspects.put(id, updated);
        auditService.record("SUSPECT_UPDATE", user.username(), "suspect=" + id, null,
                Map.of("risk_score", riskScore, "status", updated.status()));
        return views.suspect(updated, user);
    }

    public void deleteSuspect(long id, UserPrincipal user) {
        Models.Suspect existing = require(store.suspects, id, "嫌疑记录不存在: ");
        evaluator.requireAccess(user, existing, "d:delete");
        store.suspects.remove(id);
        auditService.record("SUSPECT_DELETE", user.username(), "suspect=" + id, null, Map.of());
    }

    /** 核查反馈闭环：回写嫌疑状态 + 追加反馈记录 + 审计留痕（D5）。 */
    public Views.SuspectView review(long id, DemoRequests.ReviewRequest request, UserPrincipal user) {
        Models.Suspect existing = require(store.suspects, id, "嫌疑记录不存在: ");
        evaluator.requireAccess(user, existing, "d:review");
        String decision = normalizeStatus(request.decision(), null);
        if (decision == null) {
            throw new IllegalArgumentException("decision 必须是待核查/已确认/已排除 之一");
        }
        String note = request.note() == null ? "" : request.note().trim();
        if (("已确认".equals(decision) || "已排除".equals(decision)) && note.isEmpty()) {
            throw new IllegalArgumentException("确认或排除时请填写核查说明");
        }
        LocalDateTime now = LocalDateTime.now();
        Models.Suspect updated = new Models.Suspect(existing.id(), existing.entityId(), existing.entityName(),
                existing.riskScore(), existing.riskFactors(), decision, existing.jurisdiction(),
                existing.classification(), existing.createdAt(), user.username(), note, now);
        store.suspects.put(id, updated);
        long reviewId = store.nextId();
        store.reviews.put(reviewId, new Models.ReviewFeedback(reviewId, id, decision, note, user.username(), now));
        auditService.record("SUSPECT_REVIEW", user.username(), "suspect=" + id, null,
                Map.of("decision", decision, "feedback_id", reviewId));
        return views.suspect(updated, user);
    }

    public List<Views.ReviewView> reviews(long suspectId, UserPrincipal user) {
        Models.Suspect suspect = require(store.suspects, suspectId, "嫌疑记录不存在: ");
        evaluator.requireAccess(user, suspect, "d:read");
        return store.reviews.values().stream()
                .filter(review -> review.suspectId() == suspectId)
                .sorted(Comparator.comparing(Models.ReviewFeedback::createdAt).reversed())
                .map(review -> views.review(review, user))
                .toList();
    }

    // ------------------------------------------------------------------ 检测运行
    public Views.DetectionRunView detect(DemoRequests.DetectionRequest request, UserPrincipal user) {
        String scope = request == null || request.scope() == null || request.scope().isBlank()
                ? "全量" : request.scope();
        int priceAnomalies = 0;
        int threeFlowBreaches = 0;
        int createdSuspects = 0;

        for (Models.PriceAnomaly anomaly : new ArrayList<>(store.priceAnomalies.values())) {
            if (!rowFilter.visible(user, anomaly)) {
                continue;
            }
            int severity = anomaly.deviationPct().compareTo(new BigDecimal("50")) >= 0 ? 1
                    : anomaly.deviationPct().compareTo(new BigDecimal("20")) >= 0 ? 2 : 3;
            String level = severity == 1 ? "高" : severity == 2 ? "中" : "低";
            if (!level.equals(anomaly.severity())) {
                store.priceAnomalies.put(anomaly.id(), new Models.PriceAnomaly(anomaly.id(), anomaly.entityId(),
                        anomaly.entityName(), anomaly.hsCode(), anomaly.declaredPrice(), anomaly.benchmarkPrice(),
                        anomaly.deviationPct(), level, anomaly.jurisdiction(), anomaly.classification(),
                        anomaly.createdAt(), anomaly.status()));
            }
            if (severity == 1) {
                priceAnomalies++;
                boolean hasOpenSuspect = store.suspects.values().stream()
                        .anyMatch(suspect -> suspect.entityId() == anomaly.entityId()
                                && !"已排除".equals(suspect.status()));
                if (!hasOpenSuspect && rowFilter.visible(user, anomaly)) {
                    long id = store.nextId();
                    store.suspects.put(id, new Models.Suspect(id, anomaly.entityId(), anomaly.entityName(), 78,
                            List.of("价格异常（偏离 " + anomaly.deviationPct().stripTrailingZeros().toPlainString()
                                    + "%）"), "待核查", anomaly.jurisdiction(), anomaly.classification(),
                            LocalDateTime.now(), null, null, null));
                    createdSuspects++;
                }
            }
        }

        for (Models.ThreeFlow flow : store.threeFlows.values()) {
            if (rowFilter.visible(user, flow) && flow.conclusion().contains("背离")) {
                threeFlowBreaches++;
            }
        }

        long id = store.nextId();
        Models.DetectionRun run = new Models.DetectionRun(id, scope, priceAnomalies, threeFlowBreaches,
                createdSuspects, LocalDateTime.now(), user.username());
        store.detectionRuns.put(id, run);
        auditService.record("DETECT_RUN", user.username(), "scope=" + scope, null,
                Map.of("price_anomalies", priceAnomalies, "three_flow_breaches", threeFlowBreaches,
                        "created_suspects", createdSuspects));
        return views.run(run);
    }

    /** 检测运行列表按登录主体过滤：全辖区角色可见全部，其余仅可见本人发起的运行。 */
    public List<Views.DetectionRunView> runs(UserPrincipal user) {
        return store.detectionRuns.values().stream()
                .filter(run -> user.role().allJurisdictions() || user.username().equals(run.operator()))
                .sorted(Comparator.comparing(Models.DetectionRun::createdAt).reversed())
                .map(views::run).toList();
    }

    public Map<String, Object> summary(UserPrincipal user) {
        Map<String, Object> summary = new LinkedHashMap<>();
        List<Models.Suspect> suspects = rowFilter.filter(user, new ArrayList<>(store.suspects.values()));
        summary.put("suspects", suspects.size());
        summary.put("pending_review", suspects.stream().filter(s -> "待核查".equals(s.status())).count());
        summary.put("confirmed", suspects.stream().filter(s -> "已确认".equals(s.status())).count());
        summary.put("excluded", suspects.stream().filter(s -> "已排除".equals(s.status())).count());
        summary.put("high_risk", suspects.stream().filter(s -> s.riskScore() >= 75).count());
        summary.put("price_anomalies", rowFilter.filter(user,
                new ArrayList<>(store.priceAnomalies.values())).size());
        summary.put("three_flow_breaches", rowFilter.filter(user,
                new ArrayList<>(store.threeFlows.values())).stream()
                .filter(flow -> flow.conclusion().contains("背离")).count());
        summary.put("risk_distribution", riskDistribution(suspects));
        Map<String, Object> byJurisdiction = new LinkedHashMap<>();
        for (Models.Suspect suspect : suspects) {
            byJurisdiction.merge(suspect.jurisdiction(), 1, (a, b) -> ((Integer) a) + ((Integer) b));
        }
        summary.put("by_jurisdiction", byJurisdiction);
        return summary;
    }

    private static Map<String, Object> riskDistribution(List<Models.Suspect> suspects) {
        Map<String, Object> buckets = new LinkedHashMap<>();
        buckets.put("90+", suspects.stream().filter(s -> s.riskScore() >= 90).count());
        buckets.put("75-89", suspects.stream().filter(s -> s.riskScore() >= 75 && s.riskScore() < 90).count());
        buckets.put("60-74", suspects.stream().filter(s -> s.riskScore() >= 60 && s.riskScore() < 75).count());
        buckets.put("<60", suspects.stream().filter(s -> s.riskScore() < 60).count());
        return buckets;
    }

    static Map<String, Object> localThreeFlow(BigDecimal customs, BigDecimal forex, BigDecimal refund) {
        BigDecimal base = customs == null || customs.signum() == 0 ? BigDecimal.ONE
                : customs;
        BigDecimal forexGap = forex == null ? BigDecimal.ZERO : base.subtract(forex).abs();
        BigDecimal deviation = forexGap.multiply(BigDecimal.valueOf(100))
                .divide(base, 1, RoundingMode.HALF_UP);
        String conclusion = deviation.compareTo(new BigDecimal("30")) >= 0 ? "背离（收汇严重不足）"
                : deviation.compareTo(new BigDecimal("10")) >= 0 ? "部分背离" : "匹配";
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("conclusion", conclusion);
        result.put("deviation_pct", deviation);
        return result;
    }

    private static String normalizeStatus(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        if (!REVIEW_DECISIONS.contains(value)) {
            if (fallback == null) {
                return null;
            }
            throw new IllegalArgumentException("status 必须是待核查/已确认/已排除 之一");
        }
        return value;
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static <T> T require(Map<Long, T> map, long id, String message) {
        T value = map.get(id);
        if (value == null) {
            throw new NotFoundException(message + id);
        }
        return value;
    }
}