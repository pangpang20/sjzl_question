package com.sjzl.platform.demo;

import com.sjzl.platform.security.ScopedRecord;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 演示业务模型（模块 A–E）。
 *
 * <p>所有具备数据级权限语义的记录实现 {@link ScopedRecord}：辖区 + 数据分级 + 产生时间，
 * 由 {@code RowLevelFilter} 统一做行级过滤。</p>
 */
public final class Models {

    private Models() {
    }

    public record Entity(long id, String name, String uscc, String legalRep, String phone, String address,
                         String jurisdiction, String industry, int classification, String status,
                         LocalDateTime createdAt) implements ScopedRecord {
    }

    public record Suspect(long id, long entityId, String entityName, int riskScore, List<String> riskFactors,
                          String status, String jurisdiction, int classification, LocalDateTime createdAt,
                          String reviewedBy, String reviewNote, LocalDateTime reviewedAt) implements ScopedRecord {
    }

    public record ReviewFeedback(long id, long suspectId, String decision, String note, String reviewer,
                                 LocalDateTime createdAt) {
    }

    public record PriceAnomaly(long id, long entityId, String entityName, String hsCode,
                               BigDecimal declaredPrice, BigDecimal benchmarkPrice, BigDecimal deviationPct,
                               String severity, String jurisdiction, int classification,
                               LocalDateTime createdAt, String status) implements ScopedRecord {
    }

    public record ThreeFlow(long id, long entityId, String entityName, BigDecimal customsValue,
                            BigDecimal forexValue, BigDecimal refundValue, BigDecimal deviationPct,
                            String conclusion, String jurisdiction, int classification,
                            LocalDateTime createdAt, String status) implements ScopedRecord {
    }

    public record QualityDimension(String name, String label, boolean passed, Map<String, Object> metric,
                                   String failureReason) {
    }

    public record QualityReport(long id, String sourceSys, String batchRef, BigDecimal nullRate,
                                BigDecimal duplicateRate, int totalRows, String status, List<String> issues,
                                String jurisdiction, int classification, LocalDateTime createdAt,
                                List<QualityDimension> dimensions, String blockReason, String blockedBy,
                                LocalDateTime blockedAt) implements ScopedRecord {
    }

    public record ClassificationRule(long id, String field, String category, int level, String strategy,
                                     LocalDateTime updatedAt) {
    }

    public record PprlBatch(long id, String name, String blockKeys, int bfQgram, int bfHashCount,
                            BigDecimal epsilon, String status, int candidatePairs, int matchedPairs,
                            LocalDateTime createdAt, LocalDateTime finishedAt, String ingestBatchRef) {
    }

    public record CandidatePair(long id, long leftEntityId, long rightEntityId, String leftName, String rightName,
                                BigDecimal similarity, String decision, String basis, LocalDateTime createdAt,
                                long pprlBatchId) {
    }

    public record WeakLabel(long id, String name, String rule, BigDecimal coverage, BigDecimal accuracy,
                            BigDecimal weight, boolean enabled) {
    }

    public record ReleaseTask(long id, String title, String scope, List<String> maskedFields, String status,
                              String jurisdiction, int classification, LocalDateTime createdAt,
                              String approvedBy, LocalDateTime approvedAt) implements ScopedRecord {
    }

    public record DetectionRun(long id, String scope, int priceAnomalies, int threeFlowBreaches, int suspects,
                               LocalDateTime createdAt, String operator) {
    }
}