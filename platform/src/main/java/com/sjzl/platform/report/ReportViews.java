package com.sjzl.platform.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 报表视图（snake_case，仅聚合计数，不含实体名称/金额等敏感字段）。 */
public final class ReportViews {

    private ReportViews() {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record RangeView(String preset, LocalDate start, LocalDate end) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record MetricsView(long recordCount, long completedCount, long inProgressCount, long abnormalCount,
                              BigDecimal completionRate,
                              @JsonInclude(JsonInclude.Include.ALWAYS) BigDecimal periodOverPeriod) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record TrendPoint(String bucket, long recordCount, long completedCount, long abnormalCount) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SummaryView(LocalDateTime generatedAt, RangeView range, MetricsView metrics,
                              List<TrendPoint> trend) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record RowView(String module, String status, String owner, long recordCount, long completedCount,
                          long inProgressCount, long abnormalCount, BigDecimal completionRate,
                          @JsonInclude(JsonInclude.Include.ALWAYS) BigDecimal periodOverPeriod,
                          LocalDateTime updatedAt) {
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record DetailView(long total, int page, int pageSize, List<RowView> rows) {
    }
}
