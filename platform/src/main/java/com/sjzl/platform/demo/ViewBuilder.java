package com.sjzl.platform.demo;

import com.sjzl.platform.security.MaskingService;
import com.sjzl.platform.security.Sensitivity;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** 把演示模型转换为视图，并在出口处按登录主体完成字段脱敏（列级权限的唯一出口）。 */
@Component
public class ViewBuilder {

    private final MaskingService maskingService;

    public ViewBuilder(MaskingService maskingService) {
        this.maskingService = maskingService;
    }

    public Views.EntityView entity(Models.Entity entity, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String name = mask(entity.name(), Sensitivity.NAME, user, "name", masked);
        String uscc = mask(entity.uscc(), Sensitivity.USCC, user, "uscc", masked);
        String legalRep = mask(entity.legalRep(), Sensitivity.LEGAL_REP, user, "legal_rep", masked);
        String phone = mask(entity.phone(), Sensitivity.PHONE, user, "phone", masked);
        String address = mask(entity.address(), Sensitivity.ADDRESS, user, "address", masked);
        return new Views.EntityView(entity.id(), name, uscc, legalRep, phone, address, entity.jurisdiction(),
                entity.industry(), entity.classification(), entity.status(), entity.createdAt(), masked);
    }

    public Views.SuspectView suspect(Models.Suspect suspect, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String entityName = mask(suspect.entityName(), Sensitivity.NAME, user, "entity_name", masked);
        String reviewNote = mask(suspect.reviewNote(), Sensitivity.LEGAL_REP, user, "review_note", masked);
        return new Views.SuspectView(suspect.id(), suspect.entityId(), entityName, suspect.riskScore(),
                suspect.riskFactors(), suspect.status(), suspect.jurisdiction(), suspect.classification(),
                suspect.createdAt(), suspect.reviewedBy(), reviewNote, suspect.reviewedAt(), masked);
    }

    public Views.PriceAnomalyView price(Models.PriceAnomaly anomaly, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String entityName = mask(anomaly.entityName(), Sensitivity.NAME, user, "entity_name", masked);
        String declared = amount(anomaly.declaredPrice(), user, "declared_price", masked);
        String benchmark = amount(anomaly.benchmarkPrice(), user, "benchmark_price", masked);
        return new Views.PriceAnomalyView(anomaly.id(), anomaly.entityId(), entityName, anomaly.hsCode(), declared,
                benchmark, anomaly.deviationPct(), anomaly.severity(), anomaly.jurisdiction(),
                anomaly.classification(), anomaly.createdAt(), anomaly.status(), masked);
    }

    public Views.ThreeFlowView threeFlow(Models.ThreeFlow flow, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String entityName = mask(flow.entityName(), Sensitivity.NAME, user, "entity_name", masked);
        String customs = amount(flow.customsValue(), user, "customs_value", masked);
        String forex = amount(flow.forexValue(), user, "forex_value", masked);
        String refund = amount(flow.refundValue(), user, "refund_value", masked);
        return new Views.ThreeFlowView(flow.id(), flow.entityId(), entityName, customs, forex, refund,
                flow.deviationPct(), flow.conclusion(), flow.jurisdiction(), flow.classification(),
                flow.createdAt(), flow.status(), masked);
    }

    public Views.QualityReportView quality(Models.QualityReport report) {
        return new Views.QualityReportView(report.id(), report.sourceSys(), report.batchRef(), report.nullRate(),
                report.duplicateRate(), report.totalRows(), report.status(), report.issues(), report.jurisdiction(),
                report.classification(), report.createdAt(),
                report.dimensions().stream().map(this::qualityDimension).toList(),
                report.blockReason(), report.blockedBy(), report.blockedAt());
    }

    private Views.QualityDimensionView qualityDimension(Models.QualityDimension dimension) {
        return new Views.QualityDimensionView(dimension.name(), dimension.label(), dimension.passed(),
                dimension.metric(), dimension.failureReason());
    }

    public Views.ClassificationRuleView rule(Models.ClassificationRule rule) {
        return new Views.ClassificationRuleView(rule.id(), rule.field(), rule.category(), rule.level(),
                rule.strategy(), rule.updatedAt());
    }

    public Views.PprlBatchView batch(Models.PprlBatch batch) {
        BigDecimal rate = batch.candidatePairs() == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(batch.matchedPairs())
                        .multiply(BigDecimal.valueOf(100))
                        .divide(BigDecimal.valueOf(batch.candidatePairs()), 1, RoundingMode.HALF_UP);
        return new Views.PprlBatchView(batch.id(), batch.name(), batch.blockKeys(), batch.bfQgram(),
                batch.bfHashCount(), batch.epsilon(), batch.status(), batch.candidatePairs(), batch.matchedPairs(),
                rate, batch.createdAt(), batch.finishedAt(), batch.ingestBatchRef());
    }

    public Views.CandidatePairView pair(Models.CandidatePair pair) {
        return new Views.CandidatePairView(pair.id(), pair.leftEntityId(), pair.rightEntityId(), pair.leftName(),
                pair.rightName(), pair.similarity(), pair.decision(), pair.basis(), pair.createdAt(),
                pair.pprlBatchId());
    }

    public Views.WeakLabelView weakLabel(Models.WeakLabel label) {
        return new Views.WeakLabelView(label.id(), label.name(), label.rule(), label.coverage(), label.accuracy(),
                label.weight(), label.enabled());
    }

    public Views.ReleaseView release(Models.ReleaseTask release, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String title = mask(release.title(), Sensitivity.NAME, user, "title", masked);
        return new Views.ReleaseView(release.id(), title, release.scope(), release.maskedFields(), release.status(),
                release.jurisdiction(), release.classification(), release.createdAt(), release.approvedBy(),
                release.approvedAt(), masked);
    }

    public Views.DetectionRunView run(Models.DetectionRun run) {
        return new Views.DetectionRunView(run.id(), run.scope(), run.priceAnomalies(), run.threeFlowBreaches(),
                run.suspects(), run.createdAt(), run.operator());
    }

    public Views.ReviewView review(Models.ReviewFeedback feedback, UserPrincipal user) {
        List<String> masked = new ArrayList<>();
        String note = mask(feedback.note(), Sensitivity.LEGAL_REP, user, "note", masked);
        return new Views.ReviewView(feedback.id(), feedback.suspectId(), feedback.decision(), note,
                feedback.reviewer(), feedback.createdAt());
    }

    private String mask(String value, Sensitivity sensitivity, UserPrincipal user, String field, List<String> masked) {
        if (!maskingService.visible(sensitivity, user) && value != null && !value.isBlank()) {
            masked.add(field);
        }
        return maskingService.mask(value, sensitivity, user);
    }

    private String amount(BigDecimal value, UserPrincipal user, String field, List<String> masked) {
        if (value == null) {
            return null;
        }
        if (!maskingService.visible(Sensitivity.AMOUNT, user)) {
            masked.add(field);
            return "***";
        }
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}