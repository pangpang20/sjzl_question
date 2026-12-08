package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.RowLevelFilter;
import com.sjzl.platform.security.UserContext;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 模块 A：质量报告与分类分级规则（导入/映射复用既有 ingest/mapping 接口）。 */
@Service
public class ModuleAService {

    private final DemoStore store;
    private final ViewBuilder views;
    private final RowLevelFilter rowFilter = new RowLevelFilter();
    private final PermissionEvaluator evaluator;
    private final AuditService auditService;

    public ModuleAService(DemoStore store, ViewBuilder views, PermissionEvaluator evaluator,
                          AuditService auditService) {
        this.store = store;
        this.views = views;
        this.evaluator = evaluator;
        this.auditService = auditService;
    }

    public List<Views.QualityReportView> qualityReports(UserPrincipal user, String status, String sourceSys) {
        return rowFilter.filter(user, store.qualityReports.values().stream()
                        .filter(report -> status == null || status.isBlank() || status.equals(report.status()))
                        .filter(report -> sourceSys == null || sourceSys.isBlank()
                                || sourceSys.equals(report.sourceSys()))
                        .sorted(Comparator.comparing(Models.QualityReport::createdAt).reversed())
                        .toList())
                .stream().map(views::quality).toList();
    }

    public Views.QualityReportView createQualityReport(DemoRequests.QualityReportRequest request,
                                                       UserPrincipal user) {
        requireText(request.sourceSys(), "source_sys");
        requireText(request.batchRef(), "batch_ref");
        int totalRows = request.totalRows() == null ? 0 : request.totalRows();
        if (totalRows < 0) {
            throw new IllegalArgumentException("total_rows 不能为负");
        }
        long id = store.nextId();
        Models.QualityReport report = new Models.QualityReport(id, request.sourceSys(), request.batchRef(),
                nz(request.nullRate()), nz(request.duplicateRate()), totalRows,
                blankTo(request.status(), "通过"), request.issues() == null ? List.of() : request.issues(),
                blankTo(request.jurisdiction(), user.jurisdiction()),
                request.classification() == null ? 2 : request.classification(),
                LocalDateTime.now());
        store.qualityReports.put(id, report);
        auditService.record("QUALITY_REPORT_CREATE", user.username(), "quality_report=" + id, null,
                Map.of("source_sys", report.sourceSys(), "status", report.status()));
        return views.quality(report);
    }

    public Views.QualityReportView updateQualityReport(long id, DemoRequests.QualityReportRequest request,
                                                       UserPrincipal user) {
        Models.QualityReport existing = store.qualityReports.get(id);
        if (existing == null) {
            throw new NotFoundException("质量报告不存在: " + id);
        }
        evaluator.requireAccess(user, existing, "a:update");
        Models.QualityReport updated = new Models.QualityReport(existing.id(),
                blankTo(request.sourceSys(), existing.sourceSys()),
                blankTo(request.batchRef(), existing.batchRef()),
                request.nullRate() == null ? existing.nullRate() : request.nullRate(),
                request.duplicateRate() == null ? existing.duplicateRate() : request.duplicateRate(),
                request.totalRows() == null ? existing.totalRows() : request.totalRows(),
                blankTo(request.status(), existing.status()),
                request.issues() == null ? existing.issues() : request.issues(),
                existing.jurisdiction(), existing.classification(), existing.createdAt());
        store.qualityReports.put(id, updated);
        auditService.record("QUALITY_REPORT_UPDATE", user.username(), "quality_report=" + id, null,
                Map.of("status", updated.status()));
        return views.quality(updated);
    }

    public void deleteQualityReport(long id, UserPrincipal user) {
        Models.QualityReport existing = store.qualityReports.get(id);
        if (existing == null) {
            throw new NotFoundException("质量报告不存在: " + id);
        }
        evaluator.requireAccess(user, existing, "a:delete");
        store.qualityReports.remove(id);
        auditService.record("QUALITY_REPORT_DELETE", user.username(), "quality_report=" + id, null, Map.of());
    }

    public List<Views.ClassificationRuleView> rules(UserPrincipal user) {
        return store.classificationRules.values().stream()
                .sorted(Comparator.comparing(Models.ClassificationRule::level)
                        .thenComparing(Models.ClassificationRule::field))
                .map(views::rule).toList();
    }

    public Views.ClassificationRuleView createRule(DemoRequests.ClassificationRuleRequest request,
                                                   UserPrincipal user) {
        requireText(request.field(), "field");
        requireText(request.category(), "category");
        int level = request.level() == null ? 2 : request.level();
        if (level < 1 || level > 4) {
            throw new IllegalArgumentException("level 必须在 1~4 之间");
        }
        long id = store.nextId();
        Models.ClassificationRule rule = new Models.ClassificationRule(id, request.field(), request.category(),
                level, blankTo(request.strategy(), "不脱敏"), LocalDateTime.now());
        store.classificationRules.put(id, rule);
        auditService.record("CLASSIFICATION_RULE_CREATE", user.username(), "rule=" + id, null,
                Map.of("field", rule.field(), "level", rule.level()));
        return views.rule(rule);
    }

    public Views.ClassificationRuleView updateRule(long id, DemoRequests.ClassificationRuleRequest request,
                                                   UserPrincipal user) {
        Models.ClassificationRule existing = store.classificationRules.get(id);
        if (existing == null) {
            throw new NotFoundException("分级规则不存在: " + id);
        }
        int level = request.level() == null ? existing.level() : request.level();
        if (level < 1 || level > 4) {
            throw new IllegalArgumentException("level 必须在 1~4 之间");
        }
        Models.ClassificationRule updated = new Models.ClassificationRule(id,
                blankTo(request.field(), existing.field()),
                blankTo(request.category(), existing.category()),
                level, blankTo(request.strategy(), existing.strategy()), LocalDateTime.now());
        store.classificationRules.put(id, updated);
        auditService.record("CLASSIFICATION_RULE_UPDATE", user.username(), "rule=" + id, null,
                Map.of("field", updated.field(), "level", updated.level()));
        return views.rule(updated);
    }

    public void deleteRule(long id, UserPrincipal user) {
        if (!store.classificationRules.containsKey(id)) {
            throw new NotFoundException("分级规则不存在: " + id);
        }
        store.classificationRules.remove(id);
        auditService.record("CLASSIFICATION_RULE_DELETE", user.username(), "rule=" + id, null, Map.of());
    }

    public Map<String, Object> summary(UserPrincipal user) {
        List<Views.QualityReportView> reports = qualityReports(UserContext.require(), null, null);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("quality_reports", reports.size());
        summary.put("blocked_reports", reports.stream().filter(r -> "阻断".equals(r.status())).count());
        summary.put("classification_rules", store.classificationRules.size());
        return summary;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    @SuppressWarnings("unused")
    private static String currentUser() {
        return UserContext.operatorName();
    }
}