package com.sjzl.platform.report;

import com.sjzl.platform.demo.DemoStore;
import com.sjzl.platform.demo.Models;
import com.sjzl.platform.security.Role;
import com.sjzl.platform.security.UserPrincipal;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 报表服务：归一化 / 状态归类 / 行级过滤 / 环比 / 趋势 / 排序分页 / CSV（T2）。 */
class ReportServiceTest {

    private static final LocalDate TODAY = LocalDate.now();

    private static final UserPrincipal ADMIN = UserPrincipal.of("dataadmin01", "数据管理员", Role.DATA_ADMIN, "全国");
    private static final UserPrincipal CUSTOMS = UserPrincipal.of("customs01", "陈关员", Role.CUSTOMS_TAX, "宁波");

    private static LocalDateTime at(int daysAgo) {
        return TODAY.minusDays(daysAgo).atTime(12, 0);
    }

    private static DemoStore emptyStore() {
        DemoStore store = new DemoStore();
        store.qualityReports.clear();
        store.suspects.clear();
        store.priceAnomalies.clear();
        store.threeFlows.clear();
        store.releases.clear();
        return store;
    }

    private static Models.Suspect suspect(long id, String status, String reviewedBy, String jurisdiction,
                                          int classification, LocalDateTime createdAt) {
        return new Models.Suspect(id, id, "测试企业" + id, 80, List.of("因子"), status, jurisdiction, classification,
                createdAt, reviewedBy, null, null);
    }

    private static Models.QualityReport quality(long id, String status, String jurisdiction, LocalDateTime createdAt) {
        return new Models.QualityReport(id, "customs_declaration", "batch-" + id, new BigDecimal("0.01"),
                new BigDecimal("0.01"), 100, status, List.of(), jurisdiction, 2, createdAt);
    }

    private static Models.PriceAnomaly price(long id, String status, String jurisdiction, LocalDateTime createdAt) {
        return new Models.PriceAnomaly(id, id, "测试企业" + id, "8471300000", new BigDecimal("10.00"),
                new BigDecimal("8.00"), new BigDecimal("25.0"), "高", jurisdiction, 2, createdAt, status);
    }

    private static Models.ThreeFlow threeFlow(long id, String status, String jurisdiction, LocalDateTime createdAt) {
        return new Models.ThreeFlow(id, id, "测试企业" + id, new BigDecimal("100.00"), new BigDecimal("90.00"),
                new BigDecimal("10.00"), new BigDecimal("1.0"), "匹配", jurisdiction, 2, createdAt, status);
    }

    private static Models.ReleaseTask release(long id, String status, String approvedBy, String jurisdiction,
                                              LocalDateTime createdAt) {
        return new Models.ReleaseTask(id, "发布任务" + id, "范围", List.of("phone"), status, jurisdiction, 2,
                createdAt, approvedBy, null);
    }

    private static ReportQuery query(String preset, String start, String end, String module, String status,
                                     String owner) {
        return ReportQuery.of(preset, start, end, module, status, owner, null, null, null, null);
    }

    // ------------------------------------------------------------ 1. 归一化

    @Test
    void normalizesFiveModulesAndResolvesOwner() {
        DemoStore store = emptyStore();
        store.qualityReports.put(1L, quality(1, "通过", "宁波", at(1)));
        store.suspects.put(2L, suspect(2, "待核查", "customs01", "宁波", 3, at(1)));
        store.suspects.put(3L, suspect(3, "已确认", null, "宁波", 2, at(2)));
        store.priceAnomalies.put(4L, price(4, "待处置", "宁波", at(1)));
        store.threeFlows.put(5L, threeFlow(5, "已核查", "宁波", at(1)));
        store.releases.put(6L, release(6, "已发布", "security01", "宁波", at(3)));

        ReportService service = new ReportService(store);
        ReportViews.DetailView detail = service.detail(ADMIN, query("last30d", null, null, null, null, null));

        assertThat(detail.rows()).extracting(ReportViews.RowView::module)
                .containsExactlyInAnyOrder("quality_report", "suspect", "suspect", "price_anomaly", "three_flow", "release");
        Map<String, ReportViews.RowView> byKey = indexRows(detail.rows());
        assertThat(byKey.get("suspect|待核查|customs01").recordCount()).isEqualTo(1);
        assertThat(byKey.get("suspect|已确认|未指定").recordCount()).isEqualTo(1);
        assertThat(byKey.get("release|已发布|security01").recordCount()).isEqualTo(1);
        assertThat(byKey.get("quality_report|通过|未指定")).isNotNull();
        assertThat(byKey.get("price_anomaly|待处置|未指定")).isNotNull();
        assertThat(byKey.get("three_flow|已核查|未指定")).isNotNull();

        ReportViews.SummaryView summary = service.summary(ADMIN, query("last30d", null, null, null, null, null));
        assertThat(summary.metrics().recordCount()).isEqualTo(6);
        assertThat(summary.range().preset()).isEqualTo("last30d");
        assertThat(summary.range().end()).isEqualTo(TODAY);
    }

    private static Map<String, ReportViews.RowView> indexRows(List<ReportViews.RowView> rows) {
        Map<String, ReportViews.RowView> map = new java.util.HashMap<>();
        rows.forEach(row -> map.put(row.module() + "|" + row.status() + "|" + row.owner(), row));
        return map;
    }

    // ------------------------------------------------------------ 2. 状态归类

    @Test
    void classifiesEveryStatusIntoExactlyOneBucket() {
        Map<String, ReportService.StatusClass> expected = Map.ofEntries(
                Map.entry("通过", ReportService.StatusClass.COMPLETED),
                Map.entry("已核查", ReportService.StatusClass.COMPLETED),
                Map.entry("已处置", ReportService.StatusClass.COMPLETED),
                Map.entry("已发布", ReportService.StatusClass.COMPLETED),
                Map.entry("已排除", ReportService.StatusClass.COMPLETED),
                Map.entry("待核查", ReportService.StatusClass.IN_PROGRESS),
                Map.entry("待处置", ReportService.StatusClass.IN_PROGRESS),
                Map.entry("待审批", ReportService.StatusClass.IN_PROGRESS),
                Map.entry("草稿", ReportService.StatusClass.IN_PROGRESS),
                Map.entry("警告", ReportService.StatusClass.IN_PROGRESS),
                Map.entry("阻断", ReportService.StatusClass.ABNORMAL),
                Map.entry("已确认", ReportService.StatusClass.ABNORMAL));
        expected.forEach((status, bucket) -> {
            assertThat(ReportService.isKnownStatus(status)).isTrue();
            assertThat(ReportService.classify(status)).isEqualTo(bucket);
        });
    }

    @Test
    void metricsBucketsSumToRecordCount() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "已核查", null, "宁波", 2, at(1)));
        store.suspects.put(2L, suspect(2, "待核查", null, "宁波", 2, at(1)));
        store.suspects.put(3L, suspect(3, "阻断", null, "宁波", 2, at(1)));

        ReportService service = new ReportService(store);
        ReportViews.MetricsView metrics = service.summary(ADMIN, query("last30d", null, null, null, null, null)).metrics();

        assertThat(metrics.recordCount()).isEqualTo(3);
        assertThat(metrics.completedCount()).isEqualTo(1);
        assertThat(metrics.inProgressCount()).isEqualTo(1);
        assertThat(metrics.abnormalCount()).isEqualTo(1);
        assertThat(metrics.completionRate()).isEqualByComparingTo("33.3");
        assertThat(metrics.completedCount() + metrics.inProgressCount() + metrics.abnormalCount())
                .isEqualTo(metrics.recordCount());
    }

    // ------------------------------------------------------------ 3. 行级过滤

    @Test
    void rowLevelFilterIsAppliedBeforeAggregation() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", null, "宁波", 2, at(10)));
        store.suspects.put(2L, suspect(2, "待核查", null, "上海", 2, at(10)));
        store.suspects.put(3L, suspect(3, "待核查", null, "宁波", 4, at(10)));
        store.suspects.put(4L, suspect(4, "待核查", null, "宁波", 2, at(250)));

        ReportService service = new ReportService(store);
        String start = TODAY.minusDays(400).toString();
        String end = TODAY.toString();

        ReportViews.SummaryView customs = service.summary(CUSTOMS, query(null, start, end, null, null, null));
        ReportViews.SummaryView admin = service.summary(ADMIN, query(null, start, end, null, null, null));

        // 海关业务人员：仅宁波 + 分级 ≤3 + 180 天时间窗 → 只有记录 1
        assertThat(customs.metrics().recordCount()).isEqualTo(1);
        // 管理员：全国 + 分级 4 + 3650 天 → 全部 4 条
        assertThat(admin.metrics().recordCount()).isEqualTo(4);
        assertThat(service.detail(CUSTOMS, query(null, start, end, null, null, null)).rows()).hasSize(1);
    }

    // ------------------------------------------------------------ 4. 环比

    @Test
    void periodOverPeriodComparesAdjacentEqualWindow() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", "customs01", "宁波", 2, at(0)));
        store.suspects.put(2L, suspect(2, "待核查", "customs01", "宁波", 2, at(2)));
        store.suspects.put(3L, suspect(3, "待核查", "customs01", "宁波", 2, at(4)));
        store.suspects.put(4L, suspect(4, "待核查", "customs01", "宁波", 2, at(4)));
        store.suspects.put(5L, suspect(5, "待核查", "customs01", "宁波", 2, at(5)));
        store.suspects.put(6L, suspect(6, "待核查", "customs01", "宁波", 2, at(5)));

        ReportService service = new ReportService(store);
        // 当前窗口 3 天（today-2..today）：记录 1、2 共 2 条；前窗口 today-5..today-3：记录 3..6 共 4 条
        ReportQuery current = query(null, TODAY.minusDays(2).toString(), TODAY.toString(), null, null, null);
        ReportViews.SummaryView summary = service.summary(ADMIN, current);

        assertThat(summary.metrics().recordCount()).isEqualTo(2);
        assertThat(summary.metrics().periodOverPeriod()).isEqualByComparingTo("-50.0");

        ReportViews.RowView row = service.detail(ADMIN, current).rows().get(0);
        assertThat(row.periodOverPeriod()).isEqualByComparingTo("-50.0");
    }

    @Test
    void periodOverPeriodIsNullWhenPreviousWindowIsEmpty() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", null, "宁波", 2, at(0)));

        ReportService service = new ReportService(store);
        ReportQuery current = query(null, TODAY.toString(), TODAY.toString(), null, null, null);
        ReportViews.SummaryView summary = service.summary(ADMIN, current);

        assertThat(summary.metrics().recordCount()).isEqualTo(1);
        assertThat(summary.metrics().periodOverPeriod()).isNull();
        assertThat(service.detail(ADMIN, current).rows().get(0).periodOverPeriod()).isNull();
    }

    // ------------------------------------------------------------ 5. 空窗口 / 完成率

    @Test
    void emptyWindowReturnsZeroMetricsAndZeroRate() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", null, "宁波", 2, at(10)));

        ReportService service = new ReportService(store);
        ReportQuery empty = query(null, TODAY.minusDays(6).toString(), TODAY.minusDays(5).toString(), null, null, null);

        ReportViews.SummaryView summary = service.summary(ADMIN, empty);
        assertThat(summary.metrics().recordCount()).isZero();
        assertThat(summary.metrics().completionRate()).isEqualByComparingTo("0.0");
        assertThat(summary.metrics().periodOverPeriod()).isNull();
        assertThat(summary.trend()).hasSize(2);
        assertThat(summary.trend()).allSatisfy(point -> assertThat(point.recordCount()).isZero());
        assertThat(service.detail(ADMIN, empty).total()).isZero();
    }

    @Test
    void completionRateKeepsOneDecimal() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "已核查", null, "宁波", 2, at(1)));
        store.suspects.put(2L, suspect(2, "待核查", null, "宁波", 2, at(1)));

        ReportService service = new ReportService(store);
        ReportViews.MetricsView metrics = service.summary(ADMIN, query("last30d", null, null, null, null, null)).metrics();

        assertThat(metrics.completionRate()).isEqualByComparingTo("50.0");
        assertThat(metrics.completionRate().scale()).isEqualTo(1);
    }

    // ------------------------------------------------------------ 6. 趋势分桶

    @Test
    void trendBucketsDailyForWindowAtMost31Days() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "已核查", null, "宁波", 2, at(2)));
        store.suspects.put(2L, suspect(2, "阻断", null, "宁波", 2, at(2)));

        ReportService service = new ReportService(store);
        ReportQuery range = query(null, TODAY.minusDays(4).toString(), TODAY.toString(), null, null, null);
        ReportViews.SummaryView summary = service.summary(ADMIN, range);

        assertThat(summary.trend()).hasSize(5);
        assertThat(summary.trend()).extracting(ReportViews.TrendPoint::bucket)
                .containsExactly(TODAY.minusDays(4).toString(), TODAY.minusDays(3).toString(),
                        TODAY.minusDays(2).toString(), TODAY.minusDays(1).toString(), TODAY.toString());
        ReportViews.TrendPoint hit = summary.trend().get(2);
        assertThat(hit.recordCount()).isEqualTo(2);
        assertThat(hit.completedCount()).isEqualTo(1);
        assertThat(hit.abnormalCount()).isEqualTo(1);
    }

    @Test
    void trendBucketsMonthlyForWindowLongerThan31Days() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "已核查", null, "宁波", 2, at(1)));
        store.suspects.put(2L, suspect(2, "阻断", null, "宁波", 2, at(40)));

        ReportService service = new ReportService(store);
        ReportQuery range = query(null, TODAY.minusDays(50).toString(), TODAY.toString(), null, null, null);
        ReportViews.SummaryView summary = service.summary(ADMIN, range);

        assertThat(summary.trend()).isNotEmpty();
        assertThat(summary.trend()).allSatisfy(point -> assertThat(point.bucket()).matches("\\d{4}-\\d{2}"));
        assertThat(summary.trend()).extracting(ReportViews.TrendPoint::bucket).doesNotHaveDuplicates();
        assertThat(summary.trend().stream().mapToLong(ReportViews.TrendPoint::recordCount).sum()).isEqualTo(2);
        assertThat(summary.trend().stream().mapToLong(ReportViews.TrendPoint::completedCount).sum()).isEqualTo(1);
        assertThat(summary.trend().stream().mapToLong(ReportViews.TrendPoint::abnormalCount).sum()).isEqualTo(1);
    }

    // ------------------------------------------------------------ 7. 排序与分页

    @Test
    void sortsByRecordCountAndPaginates() {
        DemoStore store = emptyStore();
        for (int i = 0; i < 3; i++) {
            store.suspects.put(10L + i, suspect(10 + i, "待核查", "customs01", "宁波", 2, at(1)));
        }
        store.priceAnomalies.put(20L, price(20, "待处置", "宁波", at(1)));
        store.priceAnomalies.put(21L, price(21, "待处置", "宁波", at(1)));
        store.qualityReports.put(30L, quality(30, "通过", "宁波", at(1)));

        ReportService service = new ReportService(store);
        ReportQuery firstPage = ReportQuery.of("last30d", null, null, null, null, null, "1", "2", "record_count", "desc");
        ReportViews.DetailView page1 = service.detail(ADMIN, firstPage);

        assertThat(page1.total()).isEqualTo(3);
        assertThat(page1.page()).isEqualTo(1);
        assertThat(page1.pageSize()).isEqualTo(2);
        assertThat(page1.rows()).extracting(ReportViews.RowView::recordCount).containsExactly(3L, 2L);

        ReportQuery secondPage = ReportQuery.of("last30d", null, null, null, null, null, "2", "2", "record_count", "desc");
        ReportViews.DetailView page2 = service.detail(ADMIN, secondPage);
        assertThat(page2.rows()).hasSize(1);
        assertThat(page2.rows().get(0).recordCount()).isEqualTo(1L);

        ReportQuery asc = ReportQuery.of("last30d", null, null, null, null, null, "1", "20", "record_count", "asc");
        assertThat(service.detail(ADMIN, asc).rows()).extracting(ReportViews.RowView::recordCount)
                .containsExactly(1L, 2L, 3L);

        ReportQuery byRate = ReportQuery.of("last30d", null, null, null, null, null, "1", "20", "completion_rate", "desc");
        assertThat(service.detail(ADMIN, byRate).rows().get(0).completionRate()).isEqualByComparingTo("100.0");

        ReportQuery byUpdated = ReportQuery.of("last30d", null, null, null, null, null, "1", "20", "updated_at", "desc");
        assertThat(service.detail(ADMIN, byUpdated).rows()).hasSize(3);
    }

    @Test
    void pageSizeIsClampedToUpperBound() {
        ReportQuery query = ReportQuery.of("last30d", null, null, null, null, null, "1", "999", null, null);
        assertThat(query.pageSize()).isEqualTo(ReportQuery.MAX_PAGE_SIZE);
        assertThat(ReportQuery.of(null, null, null, null, null, null, null, null, null, null).pageSize())
                .isEqualTo(ReportQuery.DEFAULT_PAGE_SIZE);
    }

    @Test
    void hugePageReturnsEmptyRowsWithoutIntegerOverflow() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", null, "宁波", 2, at(1)));

        ReportService service = new ReportService(store);
        ReportQuery hugePage = ReportQuery.of("last30d", null, null, null, null, null,
                String.valueOf(Integer.MAX_VALUE), "200", "record_count", "desc");
        ReportViews.DetailView detail = service.detail(ADMIN, hugePage);

        assertThat(detail.total()).isEqualTo(1);
        assertThat(detail.page()).isEqualTo(Integer.MAX_VALUE);
        assertThat(detail.rows()).isEmpty();
    }

    // ------------------------------------------------------------ 8. 筛选

    @Test
    void filtersByModuleStatusAndOwner() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "待核查", "customs01", "宁波", 2, at(1)));
        store.suspects.put(2L, suspect(2, "已排除", "security01", "宁波", 2, at(1)));
        store.suspects.put(3L, suspect(3, "阻断", null, "宁波", 2, at(1)));
        store.releases.put(4L, release(4, "草稿", null, "宁波", at(1)));

        ReportService service = new ReportService(store);

        assertThat(service.summary(ADMIN, query("last30d", null, null, "suspect", null, null)).metrics().recordCount())
                .isEqualTo(3);
        assertThat(service.summary(ADMIN, query("last30d", null, null, "suspect", "completed", null)).metrics().recordCount())
                .isEqualTo(1);
        assertThat(service.summary(ADMIN, query("last30d", null, null, null, "待核查", null)).metrics().recordCount())
                .isEqualTo(1);
        assertThat(service.summary(ADMIN, query("last30d", null, null, null, null, "customs01")).metrics().recordCount())
                .isEqualTo(1);
        assertThat(service.summary(ADMIN, query("last30d", null, null, null, null, "未指定")).metrics().recordCount())
                .isEqualTo(2);
    }

    // ------------------------------------------------------------ 9. CSV

    @Test
    void csvEscapesPerRfc4180() {
        assertThat(ReportService.escapeCsv("宁波")).isEqualTo("宁波");
        assertThat(ReportService.escapeCsv("a,b")).isEqualTo("\"a,b\"");
        assertThat(ReportService.escapeCsv("他说\"好\"")).isEqualTo("\"他说\"\"好\"\"\"");
        assertThat(ReportService.escapeCsv("第一行\n第二行")).isEqualTo("\"第一行\n第二行\"");
        assertThat(ReportService.escapeCsv(null)).isEmpty();
    }

    @Test
    void csvWritesHeaderAndAggregatedRow() {
        DemoStore store = emptyStore();
        store.suspects.put(1L, suspect(1, "已核查", null, "宁波", 2, at(1)));
        store.suspects.put(2L, suspect(2, "待核查", "customs01", "宁波", 2, at(1)));
        store.suspects.put(3L, suspect(3, "待核查", "cust2", "宁波", 2, at(1)));

        ReportService service = new ReportService(store);
        String csv = service.csv(ADMIN, query("last30d", null, null, null, null, null));
        String[] lines = csv.split("\r\n");

        assertThat(lines[0]).isEqualTo("业务模块,状态,负责人,记录数,完成数,处理中,异常数,完成率,环比变化,更新时间");
        assertThat(lines).hasSize(4);
        // 行按 record_count 降序；并列时按 (module,status,owner) 升序（"已核查" < "待核查"）
        assertThat(lines[1]).matches("嫌疑清单,已核查,未指定,1,1,0,0,100\\.0%,—,\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
        assertThat(lines[2]).matches("嫌疑清单,待核查,cust2,1,0,1,0,0\\.0%,—,\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
        assertThat(lines[3]).matches("嫌疑清单,待核查,customs01,1,0,1,0,0\\.0%,—,\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}");
    }

    // ------------------------------------------------------------ 10. 参数校验

    @Test
    void rejectsIllegalQueryParameters() {
        assertThatThrownBy(() -> ReportQuery.of("yearly", null, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("preset");
        assertThatThrownBy(() -> ReportQuery.of(null, "2026-12-10", "2026-12-01", null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("start");
        assertThatThrownBy(() -> ReportQuery.of(null, "2026-12-01", null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("start");
        assertThatThrownBy(() -> ReportQuery.of(null, "2026/12/01", "2026-12-02", null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("start");
        assertThatThrownBy(() -> ReportQuery.of("custom", null, null, null, null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, "unknown_module", null, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("module");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, "随便写", null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("status");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, null, null, "0", null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("page");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, null, null, "abc", null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("page");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, null, null, null, "0", null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("page_size");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, null, null, null, null, "bogus", null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sort_by");
        assertThatThrownBy(() -> ReportQuery.of(null, null, null, null, null, null, null, null, null, "up"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sort_dir");
    }

    @Test
    void resolvesPresetsRelativeToGivenDay() {
        LocalDate day = LocalDate.of(2026, 12, 25); // 周五
        assertThat(ReportQuery.of("today", null, null, null, null, null, null, null, null, null, day))
                .satisfies(query -> {
                    assertThat(query.start()).isEqualTo(day);
                    assertThat(query.end()).isEqualTo(day);
                });
        ReportQuery week = ReportQuery.of("week", null, null, null, null, null, null, null, null, null, day);
        assertThat(week.start()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(week.end()).isEqualTo(day);
        ReportQuery month = ReportQuery.of("month", null, null, null, null, null, null, null, null, null, day);
        assertThat(month.start()).isEqualTo(LocalDate.of(2026, 12, 1));
        ReportQuery last7d = ReportQuery.of("last7d", null, null, null, null, null, null, null, null, null, day);
        assertThat(last7d.windowDays()).isEqualTo(7);
        ReportQuery last30d = ReportQuery.of(null, null, null, null, null, null, null, null, null, null, day);
        assertThat(last30d.preset()).isEqualTo("last30d");
        assertThat(last30d.windowDays()).isEqualTo(30);
        assertThat(last30d.previousEnd()).isEqualTo(day.minusDays(30));
        assertThat(last30d.previousStart()).isEqualTo(day.minusDays(59));
    }
}
