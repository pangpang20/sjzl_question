package com.sjzl.platform.report;

import com.sjzl.platform.demo.DemoStore;
import com.sjzl.platform.demo.Models;
import com.sjzl.platform.security.RowLevelFilter;
import com.sjzl.platform.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 报表聚合服务：DemoStore 内存业务记录 → 行级过滤 → 归一化 → 筛选 → 聚合/环比 → 趋势 → 排序分页 → CSV。
 *
 * <p>聚合口径见 {@code docs/issue-15/spec.md}：报告行只含计数，不含实体名称/金额等敏感字段。</p>
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    public static final String UNASSIGNED_OWNER = "未指定";

    /** 状态归类（互斥全覆盖）。 */
    public enum StatusClass {
        COMPLETED("completed"), IN_PROGRESS("in_progress"), ABNORMAL("abnormal");

        private final String key;

        StatusClass(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private static final Map<String, StatusClass> STATUS_MAP = Map.ofEntries(
            Map.entry("通过", StatusClass.COMPLETED),
            Map.entry("已核查", StatusClass.COMPLETED),
            Map.entry("已处置", StatusClass.COMPLETED),
            Map.entry("已发布", StatusClass.COMPLETED),
            Map.entry("已排除", StatusClass.COMPLETED),
            Map.entry("待核查", StatusClass.IN_PROGRESS),
            Map.entry("待处置", StatusClass.IN_PROGRESS),
            Map.entry("待审批", StatusClass.IN_PROGRESS),
            Map.entry("草稿", StatusClass.IN_PROGRESS),
            Map.entry("警告", StatusClass.IN_PROGRESS),
            Map.entry("阻断", StatusClass.ABNORMAL),
            Map.entry("已确认", StatusClass.ABNORMAL));

    private static final DateTimeFormatter CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String[] CSV_HEADER = {
            "业务模块", "状态", "负责人", "记录数", "完成数", "处理中", "异常数", "完成率", "环比变化", "更新时间"};

    private final DemoStore store;
    private final RowLevelFilter rowLevelFilter = new RowLevelFilter();

    public ReportService(DemoStore store) {
        this.store = store;
    }

    public static boolean isKnownStatus(String status) {
        return status != null && STATUS_MAP.containsKey(status);
    }

    /** 状态 → 归类；未知状态按「处理中」兜底并告警（种子数据状态已全覆盖）。 */
    public static StatusClass classify(String status) {
        StatusClass resolved = status == null ? null : STATUS_MAP.get(status);
        if (resolved == null) {
            log.warn("报表未知状态归类兜底为 in_progress: status={}", status);
            return StatusClass.IN_PROGRESS;
        }
        return resolved;
    }

    public ReportViews.SummaryView summary(UserPrincipal principal, ReportQuery query) {
        List<Row> rows = visibleRows(principal);
        List<Row> current = filterRows(rows, query, query.start(), query.end());
        List<Row> previous = filterRows(rows, query, query.previousStart(), query.previousEnd());
        ReportViews.MetricsView metrics = metrics(current, previous.size());
        List<ReportViews.TrendPoint> trend = trend(current, query);
        log.info("报表概览 用户={} 窗口={}~{} 命中={} 前窗命中={}", principal == null ? "-" : principal.username(),
                query.start(), query.end(), current.size(), previous.size());
        return new ReportViews.SummaryView(LocalDateTime.now(),
                new ReportViews.RangeView(query.preset(), query.start(), query.end()), metrics, trend);
    }

    public ReportViews.DetailView detail(UserPrincipal principal, ReportQuery query) {
        List<Row> rows = visibleRows(principal);
        List<Row> current = filterRows(rows, query, query.start(), query.end());
        Map<GroupKey, Long> previousCounts = groupCounts(filterRows(rows, query, query.previousStart(), query.previousEnd()));
        List<ReportViews.RowView> grouped = groupRows(current, previousCounts);
        grouped.sort(comparator(query));
        int total = grouped.size();
        long offset = (long) (query.page() - 1) * query.pageSize();
        int from = (int) Math.min(offset, total);
        int to = (int) Math.min(offset + query.pageSize(), total);
        log.info("报表明细 用户={} 窗口={}~{} 命中={} 分组={} 页={}/{}", principal == null ? "-" : principal.username(),
                query.start(), query.end(), current.size(), total, query.page(), query.pageSize());
        return new ReportViews.DetailView(total, query.page(), query.pageSize(), List.copyOf(grouped.subList(from, to)));
    }

    /** 当前筛选下的全部聚合行（导出不分页，排序同明细）。 */
    public String csv(UserPrincipal principal, ReportQuery query) {
        List<Row> rows = visibleRows(principal);
        List<Row> current = filterRows(rows, query, query.start(), query.end());
        Map<GroupKey, Long> previousCounts = groupCounts(filterRows(rows, query, query.previousStart(), query.previousEnd()));
        List<ReportViews.RowView> grouped = groupRows(current, previousCounts);
        grouped.sort(comparator(query));
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < CSV_HEADER.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(escapeCsv(CSV_HEADER[i]));
        }
        builder.append("\r\n");
        for (ReportViews.RowView row : grouped) {
            List<String> cells = List.of(
                    ReportQuery.MODULE_LABELS.getOrDefault(row.module(), row.module()),
                    row.status(),
                    row.owner(),
                    String.valueOf(row.recordCount()),
                    String.valueOf(row.completedCount()),
                    String.valueOf(row.inProgressCount()),
                    String.valueOf(row.abnormalCount()),
                    formatRate(row.completionRate()),
                    row.periodOverPeriod() == null ? "—" : formatRate(row.periodOverPeriod()),
                    CSV_TIME.format(row.updatedAt()));
            for (int i = 0; i < cells.size(); i++) {
                if (i > 0) {
                    builder.append(',');
                }
                builder.append(escapeCsv(cells.get(i)));
            }
            builder.append("\r\n");
        }
        log.info("报表导出 用户={} 窗口={}~{} 导出行={}", principal == null ? "-" : principal.username(),
                query.start(), query.end(), grouped.size());
        return builder.toString();
    }

    /** RFC 4180 转义：含逗号/引号/换行时整体加引号并双写引号。 */
    public static String escapeCsv(String value) {
        String text = value == null ? "" : value;
        boolean needsQuote = text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r");
        if (!needsQuote) {
            return text;
        }
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static String formatRate(BigDecimal rate) {
        return rate == null ? "—" : rate.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    // ---------------------------------------------------------------- 归一化

    /** 归一化记录（仅聚合维度，不携带名称/金额等敏感字段）。 */
    record Row(String module, String status, String owner, LocalDateTime createdAt) {
    }

    record GroupKey(String module, String status, String owner) {
    }

    private List<Row> visibleRows(UserPrincipal principal) {
        List<Row> rows = new ArrayList<>();
        List<Models.QualityReport> quality = rowLevelFilter.filter(principal, List.copyOf(store.qualityReports.values()));
        for (Models.QualityReport record : quality) {
            rows.add(new Row("quality_report", record.status(), UNASSIGNED_OWNER, record.createdAt()));
        }
        List<Models.Suspect> suspects = rowLevelFilter.filter(principal, List.copyOf(store.suspects.values()));
        for (Models.Suspect record : suspects) {
            rows.add(new Row("suspect", record.status(), ownerOrDefault(record.reviewedBy()), record.createdAt()));
        }
        List<Models.PriceAnomaly> priceAnomalies = rowLevelFilter.filter(principal, List.copyOf(store.priceAnomalies.values()));
        for (Models.PriceAnomaly record : priceAnomalies) {
            rows.add(new Row("price_anomaly", record.status(), UNASSIGNED_OWNER, record.createdAt()));
        }
        List<Models.ThreeFlow> threeFlows = rowLevelFilter.filter(principal, List.copyOf(store.threeFlows.values()));
        for (Models.ThreeFlow record : threeFlows) {
            rows.add(new Row("three_flow", record.status(), UNASSIGNED_OWNER, record.createdAt()));
        }
        List<Models.ReleaseTask> releases = rowLevelFilter.filter(principal, List.copyOf(store.releases.values()));
        for (Models.ReleaseTask record : releases) {
            rows.add(new Row("release", record.status(), ownerOrDefault(record.approvedBy()), record.createdAt()));
        }
        return rows;
    }

    private static String ownerOrDefault(String owner) {
        return owner == null || owner.isBlank() ? UNASSIGNED_OWNER : owner;
    }

    private List<Row> filterRows(List<Row> rows, ReportQuery query, LocalDate start, LocalDate end) {
        LocalDateTime from = start.atStartOfDay();
        LocalDateTime to = end.plusDays(1).atStartOfDay();
        List<Row> result = new ArrayList<>();
        for (Row row : rows) {
            if (row.createdAt() == null) {
                continue;
            }
            if (row.createdAt().isBefore(from) || !row.createdAt().isBefore(to)) {
                continue;
            }
            if (query.module() != null && !query.module().equals(row.module())) {
                continue;
            }
            if (query.status() != null && !matchesStatus(row.status(), query.status())) {
                continue;
            }
            if (query.owner() != null && !query.owner().equals(row.owner())) {
                continue;
            }
            result.add(row);
        }
        return result;
    }

    private static boolean matchesStatus(String rawStatus, String filter) {
        if (rawStatus != null && rawStatus.equals(filter)) {
            return true;
        }
        StatusClass expected = switch (filter) {
            case "completed" -> StatusClass.COMPLETED;
            case "in_progress" -> StatusClass.IN_PROGRESS;
            case "abnormal" -> StatusClass.ABNORMAL;
            default -> null;
        };
        return expected != null && classify(rawStatus) == expected;
    }

    // ---------------------------------------------------------------- 聚合

    private ReportViews.MetricsView metrics(List<Row> rows, long previousCount) {
        long completed = 0;
        long inProgress = 0;
        long abnormal = 0;
        for (Row row : rows) {
            switch (classify(row.status())) {
                case COMPLETED -> completed++;
                case ABNORMAL -> abnormal++;
                default -> inProgress++;
            }
        }
        return new ReportViews.MetricsView(rows.size(), completed, inProgress, abnormal,
                rate(completed, rows.size()), periodOverPeriod(rows.size(), previousCount));
    }

    private List<ReportViews.TrendPoint> trend(List<Row> rows, ReportQuery query) {
        boolean daily = query.windowDays() <= 31;
        Map<String, long[]> buckets = new LinkedHashMap<>();
        LocalDate cursor = query.start();
        LocalDate end = query.end();
        while (!cursor.isAfter(end)) {
            String key = daily ? cursor.toString() : cursor.toString().substring(0, 7);
            buckets.putIfAbsent(key, new long[3]);
            cursor = daily ? cursor.plusDays(1) : cursor.plusMonths(1).withDayOfMonth(1);
        }
        for (Row row : rows) {
            String key = daily ? row.createdAt().toLocalDate().toString() : row.createdAt().toLocalDate().toString().substring(0, 7);
            long[] bucket = buckets.get(key);
            if (bucket == null) {
                bucket = new long[3];
                buckets.put(key, bucket);
            }
            bucket[0]++;
            switch (classify(row.status())) {
                case COMPLETED -> bucket[1]++;
                case ABNORMAL -> bucket[2]++;
                default -> {
                }
            }
        }
        List<ReportViews.TrendPoint> points = new ArrayList<>();
        buckets.forEach((bucket, counts) ->
                points.add(new ReportViews.TrendPoint(bucket, counts[0], counts[1], counts[2])));
        return points;
    }

    private Map<GroupKey, Long> groupCounts(List<Row> rows) {
        Map<GroupKey, Long> counts = new LinkedHashMap<>();
        for (Row row : rows) {
            counts.merge(new GroupKey(row.module(), row.status(), row.owner()), 1L, Long::sum);
        }
        return counts;
    }

    private List<ReportViews.RowView> groupRows(List<Row> rows, Map<GroupKey, Long> previousCounts) {
        Map<GroupKey, List<Row>> grouped = new LinkedHashMap<>();
        for (Row row : rows) {
            grouped.computeIfAbsent(new GroupKey(row.module(), row.status(), row.owner()), key -> new ArrayList<>()).add(row);
        }
        List<ReportViews.RowView> result = new ArrayList<>();
        grouped.forEach((key, items) -> {
            long completed = 0;
            long abnormal = 0;
            long inProgress = 0;
            LocalDateTime updatedAt = null;
            for (Row row : items) {
                switch (classify(row.status())) {
                    case COMPLETED -> completed++;
                    case ABNORMAL -> abnormal++;
                    default -> inProgress++;
                }
                if (updatedAt == null || row.createdAt().isAfter(updatedAt)) {
                    updatedAt = row.createdAt();
                }
            }
            long previous = previousCounts.getOrDefault(key, 0L);
            result.add(new ReportViews.RowView(key.module(), key.status(), key.owner(), items.size(), completed,
                    inProgress, abnormal, rate(completed, items.size()), periodOverPeriod(items.size(), previous), updatedAt));
        });
        return result;
    }

    private java.util.Comparator<ReportViews.RowView> comparator(ReportQuery query) {
        java.util.Comparator<ReportViews.RowView> comparator = switch (query.sortBy()) {
            case "completion_rate" -> java.util.Comparator.comparing(ReportViews.RowView::completionRate);
            case "updated_at" -> java.util.Comparator.comparing(ReportViews.RowView::updatedAt);
            case "module" -> java.util.Comparator.comparing(ReportViews.RowView::module);
            case "status" -> java.util.Comparator.comparing(ReportViews.RowView::status);
            case "owner" -> java.util.Comparator.comparing(ReportViews.RowView::owner);
            default -> java.util.Comparator.comparingLong(ReportViews.RowView::recordCount);
        };
        if (!query.ascending()) {
            comparator = comparator.reversed();
        }
        return comparator
                .thenComparing(ReportViews.RowView::module)
                .thenComparing(ReportViews.RowView::status)
                .thenComparing(ReportViews.RowView::owner);
    }

    private static BigDecimal rate(long part, long total) {
        if (total == 0) {
            return BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);
        }
        return BigDecimal.valueOf(part).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(total), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal periodOverPeriod(long current, long previous) {
        if (previous == 0) {
            return null;
        }
        return BigDecimal.valueOf(current - previous).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(previous), 1, RoundingMode.HALF_UP);
    }
}
