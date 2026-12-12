package com.sjzl.platform.demo;

import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.security.PermissionEvaluator;
import com.sjzl.platform.security.ReasonRedactor;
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

    /** 六维度契约（顺序即前端展示顺序，缺一即视为不完整报告）。 */
    private static final List<String> REQUIRED_DIMENSIONS = List.of(
            "completeness", "validity", "accuracy", "uniqueness", "consistency", "timeliness");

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
        String status = blankTo(request.status(), "通过");
        requireStatusTransitionAllowed(null, status);
        long id = store.nextId();
        BigDecimal nullRate = nz(request.nullRate());
        BigDecimal duplicateRate = nz(request.duplicateRate());
        List<Models.QualityDimension> dimensions = request.dimensions() == null || request.dimensions().isEmpty()
                ? defaultDimensions(nullRate, duplicateRate)
                : dimensionModels(request.dimensions());
        requireDimensionsSupportStatus(status, dimensions);
        Models.QualityReport report = new Models.QualityReport(id, request.sourceSys(), request.batchRef(),
                nullRate, duplicateRate, totalRows,
                status, request.issues() == null ? List.of() : request.issues(),
                blankTo(request.jurisdiction(), user.jurisdiction()),
                request.classification() == null ? 2 : request.classification(),
                LocalDateTime.now(), dimensions, null, null, null);
        store.qualityReports.put(id, report);
        try {
            auditService.record("QUALITY_REPORT_CREATE", user.username(), "quality_report=" + id, null,
                    Map.of("source_sys", report.sourceSys(), "status", report.status()));
        } catch (RuntimeException exception) {
            // 审计与变更同生共死：审计写失败则回撤本次新建
            store.qualityReports.remove(id, report);
            throw exception;
        }
        return views.quality(report);
    }

    public Views.QualityReportView getQualityReport(long id, UserPrincipal user) {
        Models.QualityReport report = requireReport(id);
        evaluator.requireAccess(user, report, "a:read");
        // 单条读取会暴露阻断原因/维度指标，按 AGENTS.md「必要跟踪日志」留痕读取主体
        auditService.record("QUALITY_REPORT_READ", user.username(), "quality_report=" + id, null,
                Map.of("batch_ref", report.batchRef(), "status", report.status()));
        return views.quality(report);
    }

    /**
     * 一键阻断：记录阻断原因/阻断人/时间并审计（FR-A3 坏批次阻断）。
     *
     * <p>状态转换约束：只有未阻断报告可阻断；重复阻断同原因视为幂等重试（返回当前状态，不覆盖原始证据），
     * 不同原因则要求先解除阻断。阻断原因先脱敏再落库/审计/返回。</p>
     */
    public Views.QualityReportView blockQualityReport(long id, String reason, UserPrincipal user) {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("阻断原因（reason）不能为空");
        }
        String sanitized = ReasonRedactor.redact(reason);
        Transition transition = transition(id, user, current -> {
            if ("阻断".equals(current.status())) {
                if (sanitized.equals(current.blockReason())) {
                    return current; // 幂等重试：不写新审计、不覆盖原始阻断证据
                }
                throw new IllegalArgumentException("报告已处于阻断状态，如需变更原因请先解除阻断");
            }
            return new Models.QualityReport(current.id(), current.sourceSys(), current.batchRef(),
                    current.nullRate(), current.duplicateRate(), current.totalRows(), "阻断", current.issues(),
                    current.jurisdiction(), current.classification(), current.createdAt(), current.dimensions(),
                    sanitized, user.username(), LocalDateTime.now());
        });
        if (transition.next() == transition.previous()) {
            return views.quality(transition.next());
        }
        commitWithAudit(id, transition, "QUALITY_BLOCK", user,
                Map.of("batch_ref", transition.next().batchRef(), "reason", transition.next().blockReason()));
        return views.quality(transition.next());
    }

    /**
     * 解除阻断：仅允许「已阻断」且「失败维度已修正」的报告放行；否则拒绝，避免把警告/失败报告升级为通过。
     */
    public Views.QualityReportView unblockQualityReport(long id, String reason, UserPrincipal user) {
        String sanitized = ReasonRedactor.redact(reason);
        Transition transition = transition(id, user, current -> {
            if (!"阻断".equals(current.status())) {
                throw new IllegalArgumentException("报告未处于阻断状态，不能解除阻断（当前状态：" + current.status() + "）");
            }
            List<String> failing = failingDimensions(current.dimensions());
            if (!failing.isEmpty()) {
                throw new IllegalArgumentException(
                        "失败维度未修正，不能解除阻断：" + String.join(",", failing) + "；请先更新维度结果");
            }
            return new Models.QualityReport(current.id(), current.sourceSys(), current.batchRef(),
                    current.nullRate(), current.duplicateRate(), current.totalRows(), "通过", current.issues(),
                    current.jurisdiction(), current.classification(), current.createdAt(), current.dimensions(),
                    null, null, null);
        });
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("batch_ref", transition.next().batchRef());
        detail.put("previous_reason", transition.previous().blockReason());
        if (sanitized != null && !sanitized.isBlank()) {
            detail.put("reason", sanitized);
        }
        commitWithAudit(id, transition, "QUALITY_UNBLOCK", user, detail);
        return views.quality(transition.next());
    }

    private Models.QualityReport requireReport(long id) {
        Models.QualityReport report = store.qualityReports.get(id);
        if (report == null) {
            throw new NotFoundException("质量报告不存在: " + id);
        }
        return report;
    }

    public Views.QualityReportView updateQualityReport(long id, DemoRequests.QualityReportRequest request,
                                                       UserPrincipal user) {
        Transition transition = transition(id, user, current -> {
            if (request.totalRows() != null && request.totalRows() < 0) {
                throw new IllegalArgumentException("total_rows 不能为负");
            }
            String nextStatus = blankTo(request.status(), current.status());
            requireStatusTransitionAllowed(current, nextStatus);
            List<Models.QualityDimension> dimensions = request.dimensions() == null || request.dimensions().isEmpty()
                    ? current.dimensions()
                    : dimensionModels(request.dimensions());
            requireDimensionsSupportStatus(nextStatus, dimensions);
            // 已阻断报告只允许经由「解除阻断」出口，这里保留阻断元数据；解除时由专用接口清理
            return new Models.QualityReport(current.id(),
                    blankTo(request.sourceSys(), current.sourceSys()),
                    blankTo(request.batchRef(), current.batchRef()),
                    request.nullRate() == null ? current.nullRate() : request.nullRate(),
                    request.duplicateRate() == null ? current.duplicateRate() : request.duplicateRate(),
                    request.totalRows() == null ? current.totalRows() : request.totalRows(),
                    nextStatus,
                    request.issues() == null ? current.issues() : request.issues(),
                    current.jurisdiction(), current.classification(), current.createdAt(),
                    dimensions, current.blockReason(), current.blockedBy(), current.blockedAt());
        });
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", transition.next().status());
        commitWithAudit(id, transition, "QUALITY_REPORT_UPDATE", user, detail);
        return views.quality(transition.next());
    }

    public void deleteQualityReport(long id, UserPrincipal user) {
        Models.QualityReport existing = requireReport(id);
        evaluator.requireAccess(user, existing, "a:delete");
        store.qualityReports.remove(id, existing);
        try {
            auditService.record("QUALITY_REPORT_DELETE", user.username(), "quality_report=" + id, null, Map.of());
        } catch (RuntimeException exception) {
            store.qualityReports.putIfAbsent(id, existing); // 审计失败则回撤删除
            throw exception;
        }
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

    private static List<Models.QualityDimension> dimensionModels(
            List<DemoRequests.QualityDimensionRequest> requests) {
        List<String> supplied = requests == null ? List.of()
                : requests.stream()
                        .filter(item -> item != null && item.name() != null && !item.name().isBlank())
                        .map(item -> item.name().trim())
                        .toList();
        List<String> duplicated = supplied.stream().distinct()
                .filter(name -> supplied.stream().filter(name::equals).count() > 1)
                .toList();
        if (!duplicated.isEmpty()) {
            throw new IllegalArgumentException("dimensions 存在重复维度：" + String.join(",", duplicated));
        }
        List<String> missing = REQUIRED_DIMENSIONS.stream().filter(name -> !supplied.contains(name)).toList();
        if (!missing.isEmpty()) {
            // 少于六维度的子集会被前端/调用方当成完整报告，直接拒绝而不是静默补齐
            throw new IllegalArgumentException(
                    "dimensions 必须包含六个维度，缺少：" + String.join(",", missing));
        }
        return supplied.stream()
                .map(name -> requests.stream()
                        .filter(item -> item != null && item.name() != null && name.equals(item.name().trim()))
                        .findFirst()
                        .orElseThrow())
                .map(item -> new Models.QualityDimension(item.name().trim(),
                        blankTo(item.label(), item.name().trim()),
                        Boolean.TRUE.equals(item.passed()),
                        item.metric() == null ? Map.of() : item.metric(),
                        blankTo(item.failureReason(), "")))
                .sorted(Comparator.comparingInt(item -> REQUIRED_DIMENSIONS.indexOf(item.name())))
                .toList();
    }

    /** 状态只能经由专用出口流转：阻断走 block，通过/警告之间的降级不得静默解除阻断。 */
    private static void requireStatusTransitionAllowed(Models.QualityReport current, String nextStatus) {
        if (!"通过".equals(nextStatus) && !"警告".equals(nextStatus) && !"阻断".equals(nextStatus)) {
            throw new IllegalArgumentException("status 只能是「通过」「警告」「阻断」，实际：" + nextStatus);
        }
        boolean blockedNow = current != null && "阻断".equals(current.status());
        if ("阻断".equals(nextStatus) && !blockedNow) {
            throw new IllegalArgumentException("不能直接置为「阻断」，请使用一键阻断接口（需登记原因并审计）");
        }
        if (blockedNow && !"阻断".equals(nextStatus)) {
            throw new IllegalArgumentException("已阻断的报告请使用「解除阻断」接口，不能直接改状态");
        }
    }

    /** 状态与维度结论必须自洽：不允许「通过」与失败维度并存。 */
    private static void requireDimensionsSupportStatus(String status,
                                                       List<Models.QualityDimension> dimensions) {
        if (!"通过".equals(status)) {
            return;
        }
        List<String> failing = failingDimensions(dimensions);
        if (!failing.isEmpty()) {
            throw new IllegalArgumentException(
                    "状态「通过」与失败维度不一致（" + String.join(",", failing) + "）；请先修正维度或改用「警告」");
        }
    }

    private static List<String> failingDimensions(List<Models.QualityDimension> dimensions) {
        if (dimensions == null) {
            return List.of();
        }
        return dimensions.stream().filter(item -> !item.passed()).map(Models.QualityDimension::name).toList();
    }

    /** 单条状态转换：读-判-写在 ConcurrentHashMap#compute 内完成，避免过期副本覆盖并发阻断。 */
    private Transition transition(long id, UserPrincipal user,
                                  java.util.function.UnaryOperator<Models.QualityReport> mutation) {
        Transition[] holder = new Transition[1];
        store.qualityReports.compute(id, (key, current) -> {
            if (current == null) {
                throw new NotFoundException("质量报告不存在: " + id);
            }
            evaluator.requireAccess(user, current, "a:update");
            Models.QualityReport next = mutation.apply(current);
            holder[0] = new Transition(current, next);
            return next;
        });
        return holder[0];
    }

    /** 变更与审计同生共死：审计写失败则回撤本次变更（且不覆盖并发产生的更新）。 */
    private void commitWithAudit(long id, Transition transition, String op, UserPrincipal user,
                                 Map<String, Object> detail) {
        try {
            auditService.record(op, user.username(), "quality_report=" + id, null, detail);
        } catch (RuntimeException exception) {
            store.qualityReports.compute(id, (key, current) ->
                    current == transition.next() ? transition.previous() : current);
            throw exception;
        }
    }

    private record Transition(Models.QualityReport previous, Models.QualityReport next) {
    }

    /** 未提供六维度时，按空值率/重复率给出可读的默认六维度汇总。 */
    private static List<Models.QualityDimension> defaultDimensions(BigDecimal nullRate, BigDecimal duplicateRate) {
        boolean completenessOk = nullRate.compareTo(new BigDecimal("0.05")) <= 0;
        boolean uniquenessOk = duplicateRate.compareTo(BigDecimal.ZERO) <= 0;
        return List.of(
                new Models.QualityDimension("completeness", "完整性", completenessOk,
                        Map.of("null_rate", nullRate, "null_rate_max", new BigDecimal("0.05")),
                        completenessOk ? "" : "空值率超过 5%"),
                new Models.QualityDimension("validity", "有效性", true, Map.of("format_error_rate", 0.0), ""),
                new Models.QualityDimension("accuracy", "准确性", true, Map.of("value_error_rate", 0.0), ""),
                new Models.QualityDimension("uniqueness", "唯一性", uniquenessOk,
                        Map.of("duplicate_rate", duplicateRate),
                        uniquenessOk ? "" : "自然键存在重复"),
                new Models.QualityDimension("consistency", "一致性", true, Map.of("pk_conflict_count", 0), ""),
                new Models.QualityDimension("timeliness", "时效性", true,
                        Map.of("note", "无时间字段，不适用"), ""));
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