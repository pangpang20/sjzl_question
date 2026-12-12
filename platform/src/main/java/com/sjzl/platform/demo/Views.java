package com.sjzl.platform.demo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 演示业务视图（snake_case，已按当前登录主体完成字段脱敏）。 */
public final class Views {

    private Views() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record EntityView(long id, String name, String uscc, String legalRep, String phone, String address,
                             String jurisdiction, String industry, int classification, String status,
                             LocalDateTime createdAt, List<String> maskedFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SuspectView(long id, long entityId, String entityName, int riskScore, List<String> riskFactors,
                              String status, String jurisdiction, int classification, LocalDateTime createdAt,
                              String reviewedBy, String reviewNote, LocalDateTime reviewedAt,
                              List<String> maskedFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReviewView(long id, long suspectId, String decision, String note, String reviewer,
                             LocalDateTime createdAt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PriceAnomalyView(long id, long entityId, String entityName, String hsCode, String declaredPrice,
                                   String benchmarkPrice, BigDecimal deviationPct, String severity,
                                   String jurisdiction, int classification, LocalDateTime createdAt, String status,
                                   List<String> maskedFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ThreeFlowView(long id, long entityId, String entityName, String customsValue, String forexValue,
                                String refundValue, BigDecimal deviationPct, String conclusion, String jurisdiction,
                                int classification, LocalDateTime createdAt, String status,
                                List<String> maskedFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record QualityDimensionView(String name, String label, boolean passed, Map<String, Object> metric,
                                       String failureReason) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record QualityReportView(long id, String sourceSys, String batchRef, BigDecimal nullRate,
                                    BigDecimal duplicateRate, int totalRows, String status, List<String> issues,
                                    String jurisdiction, int classification, LocalDateTime createdAt,
                                    List<QualityDimensionView> dimensions, String blockReason, String blockedBy,
                                    LocalDateTime blockedAt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ClassificationRuleView(long id, String field, String category, int level, String strategy,
                                         LocalDateTime updatedAt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PprlBatchView(long id, String name, String blockKeys, int bfQgram, int bfHashCount,
                                BigDecimal epsilon, String status, int candidatePairs, int matchedPairs,
                                BigDecimal matchRate, LocalDateTime createdAt, LocalDateTime finishedAt,
                                String ingestBatchRef) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CandidatePairView(long id, long leftEntityId, long rightEntityId, String leftName, String rightName,
                                    BigDecimal similarity, String decision, String basis, LocalDateTime createdAt,
                                    long pprlBatchId) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record WeakLabelView(long id, String name, String rule, BigDecimal coverage, BigDecimal accuracy,
                                BigDecimal weight, boolean enabled) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReleaseView(long id, String title, String scope, List<String> policyFields, String status,
                              String jurisdiction, int classification, LocalDateTime createdAt,
                              String approvedBy, LocalDateTime approvedAt, List<String> maskedFields) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DetectionRunView(long id, String scope, int priceAnomalies, int threeFlowBreaches, int suspects,
                                   LocalDateTime createdAt, String operator) {
    }
}