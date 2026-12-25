package com.sjzl.platform.report;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;

/**
 * 报表查询参数（解析 + 校验 + 时间窗解析）。
 *
 * <p>所有入参以字符串接收再统一校验，非法参数抛 {@link IllegalArgumentException}
 * （由 {@code ApiExceptionHandler} 转 HTTP 400）。</p>
 */
public final class ReportQuery {

    /** 业务模块代码 → 中文标签（页面/CSV 展示用）。 */
    public static final Map<String, String> MODULE_LABELS = Map.of(
            "quality_report", "质量报告",
            "suspect", "嫌疑清单",
            "price_anomaly", "价格异常",
            "three_flow", "三流合一",
            "release", "最小化发布");

    /** 状态归类键。 */
    public static final Set<String> STATUS_CLASSES = Set.of("completed", "in_progress", "abnormal");

    private static final Set<String> PRESETS = Set.of("today", "week", "month", "last7d", "last30d", "custom");
    private static final Set<String> SORTS = Set.of("record_count", "completion_rate", "updated_at",
            "module", "status", "owner");

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 200;

    private final String preset;
    private final LocalDate start;
    private final LocalDate end;
    private final String module;
    private final String status;
    private final String owner;
    private final int page;
    private final int pageSize;
    private final String sortBy;
    private final boolean ascending;

    private ReportQuery(String preset, LocalDate start, LocalDate end, String module, String status, String owner,
                        int page, int pageSize, String sortBy, boolean ascending) {
        this.preset = preset;
        this.start = start;
        this.end = end;
        this.module = module;
        this.status = status;
        this.owner = owner;
        this.page = page;
        this.pageSize = pageSize;
        this.sortBy = sortBy;
        this.ascending = ascending;
    }

    public static ReportQuery of(String preset, String start, String end, String module, String status, String owner,
                                 String page, String pageSize, String sortBy, String sortDir) {
        return of(preset, start, end, module, status, owner, page, pageSize, sortBy, sortDir, LocalDate.now());
    }

    /** 允许注入 today 便于测试固定窗口。 */
    public static ReportQuery of(String preset, String start, String end, String module, String status, String owner,
                                 String page, String pageSize, String sortBy, String sortDir, LocalDate today) {
        LocalDate parsedStart = parseDate(start, "start");
        LocalDate parsedEnd = parseDate(end, "end");
        String resolvedPreset;
        LocalDate rangeStart;
        LocalDate rangeEnd;
        if (parsedStart != null || parsedEnd != null) {
            if (parsedStart == null || parsedEnd == null) {
                throw new IllegalArgumentException("自定义时间范围需同时提供 start 与 end");
            }
            if (parsedStart.isAfter(parsedEnd)) {
                throw new IllegalArgumentException("start 不能晚于 end");
            }
            resolvedPreset = "custom";
            rangeStart = parsedStart;
            rangeEnd = parsedEnd;
        } else {
            resolvedPreset = blankToNull(preset) == null ? "last30d" : preset.trim();
            if (!PRESETS.contains(resolvedPreset)) {
                throw new IllegalArgumentException("非法 preset: " + preset);
            }
            if ("custom".equals(resolvedPreset)) {
                throw new IllegalArgumentException("自定义时间范围需同时提供 start 与 end");
            }
            rangeEnd = today;
            rangeStart = switch (resolvedPreset) {
                case "today" -> today;
                case "week" -> today.minusDays(today.getDayOfWeek().getValue() - 1L);
                case "month" -> today.withDayOfMonth(1);
                case "last7d" -> today.minusDays(6);
                default -> today.minusDays(29);
            };
        }

        String resolvedModule = blankToNull(module);
        if (resolvedModule != null && !MODULE_LABELS.containsKey(resolvedModule)) {
            throw new IllegalArgumentException("非法 module: " + module);
        }
        String resolvedStatus = blankToNull(status);
        if (resolvedStatus != null && !STATUS_CLASSES.contains(resolvedStatus)
                && !ReportService.isKnownStatus(resolvedStatus)) {
            throw new IllegalArgumentException("非法 status: " + status);
        }
        String resolvedOwner = blankToNull(owner);

        int parsedPage = parseInt(page, "page", 1);
        if (parsedPage < 1) {
            throw new IllegalArgumentException("page 必须 ≥ 1");
        }
        int parsedPageSize = parseInt(pageSize, "page_size", DEFAULT_PAGE_SIZE);
        if (parsedPageSize < 1) {
            throw new IllegalArgumentException("page_size 必须 ≥ 1");
        }
        if (parsedPageSize > MAX_PAGE_SIZE) {
            parsedPageSize = MAX_PAGE_SIZE;
        }

        String resolvedSort = blankToNull(sortBy) == null ? "record_count" : sortBy.trim();
        if (!SORTS.contains(resolvedSort)) {
            throw new IllegalArgumentException("非法 sort_by: " + sortBy);
        }
        String resolvedDir = blankToNull(sortDir) == null ? "desc" : sortDir.trim().toLowerCase();
        if (!"asc".equals(resolvedDir) && !"desc".equals(resolvedDir)) {
            throw new IllegalArgumentException("非法 sort_dir: " + sortDir);
        }

        return new ReportQuery(resolvedPreset, rangeStart, rangeEnd, resolvedModule, resolvedStatus, resolvedOwner,
                parsedPage, parsedPageSize, resolvedSort, "asc".equals(resolvedDir));
    }

    private static LocalDate parseDate(String value, String field) {
        String trimmed = blankToNull(value);
        if (trimmed == null) {
            return null;
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("非法 " + field + "（需 YYYY-MM-DD）: " + value);
        }
    }

    private static int parseInt(String value, String field, int fallback) {
        String trimmed = blankToNull(value);
        if (trimmed == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("非法 " + field + ": " + value);
        }
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public String preset() {
        return preset;
    }

    public LocalDate start() {
        return start;
    }

    public LocalDate end() {
        return end;
    }

    public String module() {
        return module;
    }

    public String status() {
        return status;
    }

    public String owner() {
        return owner;
    }

    public int page() {
        return page;
    }

    public int pageSize() {
        return pageSize;
    }

    public String sortBy() {
        return sortBy;
    }

    public boolean ascending() {
        return ascending;
    }

    /** 当前窗口天数（含首尾）。 */
    public int windowDays() {
        return (int) (end.toEpochDay() - start.toEpochDay() + 1);
    }

    /** 紧邻等长前窗口的结束日（当前窗口 start 的前一天）。 */
    public LocalDate previousEnd() {
        return start.minusDays(1);
    }

    /** 紧邻等长前窗口的开始日。 */
    public LocalDate previousStart() {
        return previousEnd().minusDays(windowDays() - 1L);
    }

    public String moduleLabel() {
        return module == null ? null : MODULE_LABELS.get(module);
    }
}
