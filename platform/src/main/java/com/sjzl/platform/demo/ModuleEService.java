package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.ForbiddenException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.RowLevelFilter;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 模块 E：风险画像（E1）、最小化发布（E3）；审计检索见 AuditController。 */
@Service
public class ModuleEService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final DemoStore store;
    private final ViewBuilder views;
    private final RowLevelFilter rowFilter = new RowLevelFilter();
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;

    public ModuleEService(DemoStore store, ViewBuilder views, PermissionEvaluator evaluator, AuditService audit) {
        this.store = store;
        this.views = views;
        this.evaluator = evaluator;
        this.auditService = audit;
    }

    /** 可访问企业清单（画像页选择器；已按行级/列级权限裁剪）。 */
    public List<Views.EntityView> entities(UserPrincipal user) {
        return store.entities.values().stream()
                .filter(entity -> rowFilter.visible(user, entity))
                .sorted(Comparator.comparing(Models.Entity::name))
                .map(entity -> views.entity(entity, user))
                .toList();
    }

    /** 企业风险画像：身份 + 关联图 + 时间线 + 风险分项（数据脱敏随登录主体）。 */
    public Map<String, Object> profile(long entityId, UserPrincipal user) {
        Models.Entity entity = store.entity(entityId);
        if (entity == null) {
            throw new NotFoundException("企业不存在: " + entityId);
        }
        evaluator.requireAccess(user, entity, "e:read");

        List<Models.Suspect> suspects = store.suspects.values().stream()
                .filter(suspect -> suspect.entityId() == entityId)
                .filter(suspect -> rowFilter.visible(user, suspect))
                .sorted(Comparator.comparing(Models.Suspect::riskScore).reversed())
                .toList();
        List<Models.PriceAnomaly> anomalies = store.priceAnomalies.values().stream()
                .filter(anomaly -> anomaly.entityId() == entityId)
                .filter(anomaly -> rowFilter.visible(user, anomaly))
                .toList();
        List<Models.ThreeFlow> flows = store.threeFlows.values().stream()
                .filter(flow -> flow.entityId() == entityId)
                .filter(flow -> rowFilter.visible(user, flow))
                .toList();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("entity", views.entity(entity, user));
        result.put("suspects", suspects.stream().map(suspect -> views.suspect(suspect, user)).toList());
        result.put("price_anomalies", anomalies.stream().map(anomaly -> views.price(anomaly, user)).toList());
        result.put("three_flows", flows.stream().map(flow -> views.threeFlow(flow, user)).toList());
        result.put("risk", riskOf(suspects, anomalies, flows));
        result.put("graph", graphOf(entity, suspects, user));
        result.put("timeline", timelineOf(entity, suspects, anomalies, flows));
        auditService.record("PROFILE_VIEW", user.username(), "entity=" + entityId, null,
                Map.of("suspects", suspects.size(), "anomalies", anomalies.size()));
        return result;
    }

    private Map<String, Object> riskOf(List<Models.Suspect> suspects, List<Models.PriceAnomaly> anomalies,
                                       List<Models.ThreeFlow> flows) {
        int score = suspects.stream().mapToInt(Models.Suspect::riskScore).max().orElse(
                anomalies.isEmpty() ? 0 : 40);
        List<String> factors = new ArrayList<>();
        suspects.forEach(suspect -> factors.addAll(suspect.riskFactors()));
        if (anomalies.stream().anyMatch(anomaly -> "高".equals(anomaly.severity()))) {
            factors.add("价格异常（高偏离）");
        }
        if (flows.stream().anyMatch(flow -> flow.conclusion().contains("背离"))) {
            factors.add("三流背离");
        }
        Map<String, Object> risk = new LinkedHashMap<>();
        risk.put("score", score);
        risk.put("level", score >= 85 ? "极高" : score >= 70 ? "高" : score >= 50 ? "中" : "低");
        risk.put("factors", factors.stream().distinct().toList());
        return risk;
    }

    private Map<String, Object> graphOf(Models.Entity entity, List<Models.Suspect> suspects, UserPrincipal user) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        Map<String, Object> center = new LinkedHashMap<>();
        center.put("id", "entity-" + entity.id());
        center.put("name", views.entity(entity, user).name());
        center.put("category", "企业");
        center.put("value", suspects.stream().mapToInt(Models.Suspect::riskScore).max().orElse(30));
        nodes.add(center);

        for (Models.Suspect suspect : suspects) {
            String nodeId = "suspect-" + suspect.id();
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", nodeId);
            node.put("name", "嫌疑 " + suspect.id());
            node.put("category", "嫌疑");
            node.put("value", suspect.riskScore());
            nodes.add(node);
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("source", center.get("id"));
            edge.put("target", nodeId);
            edge.put("label", suspect.status());
            edges.add(edge);
        }
        for (Models.CandidatePair pair : store.candidatePairs.values()) {
            if (pair.leftEntityId() != entity.id() && pair.rightEntityId() != entity.id()) {
                continue;
            }
            long otherId = pair.leftEntityId() == entity.id() ? pair.rightEntityId() : pair.leftEntityId();
            Models.Entity other = store.entity(otherId);
            if (other == null || !rowFilter.visible(user, other)) {
                continue;
            }
            String nodeId = "entity-" + other.id();
            if (nodes.stream().noneMatch(node -> nodeId.equals(node.get("id")))) {
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("id", nodeId);
                node.put("name", views.entity(other, user).name());
                node.put("category", "关联企业");
                node.put("value", 20);
                nodes.add(node);
            }
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("source", center.get("id"));
            edge.put("target", nodeId);
            edge.put("label", pair.decision() + " " + pair.similarity());
            edges.add(edge);
        }
        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("nodes", nodes);
        graph.put("edges", edges);
        return graph;
    }

    private List<Map<String, Object>> timelineOf(Models.Entity entity, List<Models.Suspect> suspects,
                                                 List<Models.PriceAnomaly> anomalies, List<Models.ThreeFlow> flows) {
        List<Map<String, Object>> timeline = new ArrayList<>();
        timeline.add(event(entity.createdAt(), "接入", "企业记录接入平台"));
        suspects.forEach(suspect -> timeline.add(event(suspect.createdAt(), "嫌疑",
                "风险分 " + suspect.riskScore() + " · " + suspect.status())));
        anomalies.forEach(anomaly -> timeline.add(event(anomaly.createdAt(), "价格异常",
                anomaly.hsCode() + " 偏离 " + anomaly.deviationPct() + "%")));
        flows.forEach(flow -> timeline.add(event(flow.createdAt(), "三流", flow.conclusion())));
        timeline.sort(Comparator.comparing((Map<String, Object> item) -> String.valueOf(item.get("time")),
                Comparator.reverseOrder()));
        return timeline;
    }

    private static Map<String, Object> event(LocalDateTime time, String type, String title) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("time", time == null ? "" : time.format(TIME));
        event.put("type", type);
        event.put("title", title);
        return event;
    }

    // ------------------------------------------------------------------ 最小化发布
    public List<Views.ReleaseView> releases(UserPrincipal user, String status) {
        List<Models.ReleaseTask> rows = store.releases.values().stream()
                .filter(release -> status == null || status.isBlank() || status.equals(release.status()))
                .sorted(Comparator.comparing(Models.ReleaseTask::createdAt).reversed())
                .toList();
        return rowFilter.filter(user, rows).stream().map(release -> views.release(release, user)).toList();
    }

    public Views.ReleaseView createRelease(DemoRequests.ReleaseRequest request, UserPrincipal user) {
        if (request.title() == null || request.title().isBlank()) {
            throw new IllegalArgumentException("title 不能为空");
        }
        long id = store.nextId();
        Models.ReleaseTask release = new Models.ReleaseTask(id, request.title(),
                request.scope() == null ? "最小化发布" : request.scope(),
                request.policyFields() == null ? List.of() : request.policyFields(),
                request.status() == null ? "草稿" : request.status(),
                request.jurisdiction() == null ? user.jurisdiction() : request.jurisdiction(),
                request.classification() == null ? 3 : request.classification(),
                LocalDateTime.now(), null, null);
        store.releases.put(id, release);
        auditService.record("RELEASE_CREATE", user.username(), "release=" + id, null,
                Map.of("title", release.title(), "status", release.status()));
        return views.release(release, user);
    }

    public Views.ReleaseView updateRelease(long id, DemoRequests.ReleaseRequest request, UserPrincipal user) {
        Models.ReleaseTask existing = requireRelease(id);
        evaluator.requireAccess(user, existing, "release:update");
        Models.ReleaseTask updated = new Models.ReleaseTask(id,
                request.title() == null || request.title().isBlank() ? existing.title() : request.title(),
                request.scope() == null ? existing.scope() : request.scope(),
                request.policyFields() == null ? existing.maskedFields() : request.policyFields(),
                request.status() == null ? existing.status() : request.status(),
                existing.jurisdiction(), existing.classification(), existing.createdAt(),
                existing.approvedBy(), existing.approvedAt());
        store.releases.put(id, updated);
        auditService.record("RELEASE_UPDATE", user.username(), "release=" + id, null,
                Map.of("status", updated.status()));
        return views.release(updated, user);
    }

    public void deleteRelease(long id, UserPrincipal user) {
        Models.ReleaseTask existing = requireRelease(id);
        evaluator.requireAccess(user, existing, "release:update");
        store.releases.remove(id);
        auditService.record("RELEASE_DELETE", user.username(), "release=" + id, null, Map.of());
    }

    /** 最小化发布审批（E3）：资源级 + ABAC（仅安全合规官可审）。 */
    public Views.ReleaseView approveRelease(long id, UserPrincipal user) {
        Models.ReleaseTask existing = requireRelease(id);
        evaluator.require(user, "release:approve");
        if (!"安全合规".equals(user.department())) {
            throw new ForbiddenException("仅安全合规官可审批最小化发布");
        }
        if ("已发布".equals(existing.status())) {
            throw new IllegalArgumentException("该发布已审批通过");
        }
        Models.ReleaseTask approved = new Models.ReleaseTask(id, existing.title(), existing.scope(),
                existing.maskedFields(), "已发布", existing.jurisdiction(), existing.classification(),
                existing.createdAt(), user.username(), LocalDateTime.now());
        store.releases.put(id, approved);
        auditService.record("RELEASE_APPROVE", user.username(), "release=" + id, null,
                Map.of("status", approved.status()));
        return views.release(approved, user);
    }

    public Map<String, Object> summary(UserPrincipal user) {
        List<Views.ReleaseView> releases = releases(user, null);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("releases", releases.size());
        summary.put("published", releases.stream().filter(r -> "已发布".equals(r.status())).count());
        summary.put("pending_approval", releases.stream().filter(r -> "待审批".equals(r.status())).count());
        return summary;
    }

    private Models.ReleaseTask requireRelease(long id) {
        Models.ReleaseTask release = store.releases.get(id);
        if (release == null) {
            throw new NotFoundException("发布任务不存在: " + id);
        }
        return release;
    }
}