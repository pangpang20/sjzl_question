package com.sjzl.platform.demo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 演示业务写请求契约（snake_case 输入）。 */
public final class DemoRequests {

    private DemoRequests() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record QualityDimensionRequest(String name, String label, Boolean passed, Map<String, Object> metric,
                                          String failureReason) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record QualityReportRequest(String sourceSys, String batchRef, BigDecimal nullRate,
                                       BigDecimal duplicateRate, Integer totalRows, String status,
                                       List<String> issues, String jurisdiction, Integer classification,
                                       List<QualityDimensionRequest> dimensions) {
    }

    public record QualityBlockRequest(String reason) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ClassificationRuleRequest(String field, String category, Integer level, String strategy) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record PprlBatchRequest(String name, String blockKeys, Integer bfQgram, Integer bfHashCount,
                                   BigDecimal epsilon) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SuspectRequest(Long entityId, String entityName, Integer riskScore, List<String> riskFactors,
                                 String status, String jurisdiction, Integer classification) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReviewRequest(String decision, String note) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ReleaseRequest(String title, String scope, List<String> policyFields, String jurisdiction,
                                 Integer classification, String status) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record CandidateDecisionRequest(String decision) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DetectionRequest(String scope) {
    }
}