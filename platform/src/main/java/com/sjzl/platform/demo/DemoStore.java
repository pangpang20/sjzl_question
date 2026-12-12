package com.sjzl.platform.demo;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 演示数据存储（进程内、并发安全、确定性种子）。
 *
 * <p>交付等级为「可运行演示版」，业务演示数据不落库：重启即回到种子状态，保证演示可复现；
 * 审计日志仍走 {@code audit_log} 表，满足留痕验收。生产化时替换为仓储层即可。</p>
 */
@Component
public class DemoStore {

    public final Map<Long, Models.Entity> entities = new ConcurrentHashMap<>();
    public final Map<Long, Models.Suspect> suspects = new ConcurrentHashMap<>();
    public final Map<Long, Models.ReviewFeedback> reviews = new ConcurrentHashMap<>();
    public final Map<Long, Models.PriceAnomaly> priceAnomalies = new ConcurrentHashMap<>();
    public final Map<Long, Models.ThreeFlow> threeFlows = new ConcurrentHashMap<>();
    public final Map<Long, Models.QualityReport> qualityReports = new ConcurrentHashMap<>();
    public final Map<Long, Models.ClassificationRule> classificationRules = new ConcurrentHashMap<>();
    public final Map<Long, Models.PprlBatch> pprlBatches = new ConcurrentHashMap<>();
    public final Map<Long, Models.CandidatePair> candidatePairs = new ConcurrentHashMap<>();
    public final Map<Long, Models.WeakLabel> weakLabels = new ConcurrentHashMap<>();
    public final Map<Long, Models.ReleaseTask> releases = new ConcurrentHashMap<>();
    public final Map<Long, Models.DetectionRun> detectionRuns = new ConcurrentHashMap<>();

    private final AtomicLong sequence = new AtomicLong(10_000);

    public DemoStore() {
        seed();
    }

    public long nextId() {
        return sequence.incrementAndGet();
    }

    public Models.Entity entity(long id) {
        return entities.get(id);
    }

    public Models.Suspect suspect(long id) {
        return suspects.get(id);
    }

    private void seed() {
        LocalDateTime now = LocalDateTime.now();

        put(entities, new Models.Entity(1, "宁波海升进出口有限公司", "91330200MA2AB1CD3X", "陈海",
                "13857410001", "宁波市北仑区港东大道18号", "宁波", "外贸", 3, "在营", now.minusDays(12)));
        put(entities, new Models.Entity(2, "宁波甬泰贸易有限公司", "91330203MA2C4D5E6F", "王泰",
                "13905742002", "宁波市鄞州区中山东路502号", "宁波", "外贸", 3, "在营", now.minusDays(35)));
        put(entities, new Models.Entity(3, "宁波裕丰精密制造有限公司", "91330206MA7H8J9K0L", "李丰",
                "13738455003", "宁波市北仑区小港街道工业区7号", "宁波", "制造", 4, "在营", now.minusDays(58)));
        put(entities, new Models.Entity(4, "上海远洋供应链有限公司", "91310115MA1K2M3N4P", "赵洋",
                "13611890004", "上海市浦东新区外高桥保税区富特北路211号", "上海", "物流", 3, "在营", now.minusDays(20)));
        put(entities, new Models.Entity(5, "深圳前海速达贸易有限公司", "91440300MA5Q6R7S8T", "林速",
                "13510330005", "深圳市前海深港合作区梦海大道5035号", "深圳", "外贸", 3, "在营", now.minusDays(75)));
        put(entities, new Models.Entity(6, "杭州丝绸进出口有限公司", "91330100MA2E9F0G1H", "周丝",
                "13157110006", "杭州市上城区中山中路188号", "杭州", "外贸", 3, "在营", now.minusDays(120)));
        put(entities, new Models.Entity(7, "上海浦江电子科技有限公司", "91310105MA1F2G3H4J", "吴电",
                "13501880007", "上海市徐汇区漕溪北路88号", "上海", "电子", 2, "在营", now.minusDays(45)));
        put(entities, new Models.Entity(8, "深圳湾创联供应链有限公司", "91440306MA5U7V8W9X", "郑联",
                "13510660008", "深圳市南山区深圳湾科技生态园9栋", "深圳", "物流", 2, "在营", now.minusDays(88)));
        put(entities, new Models.Entity(9, "宁波东港物流有限公司", "91330212MA2K1L2M3N", "孙港",
                "13805741009", "宁波市鄞州区东钱湖镇工业路9号", "宁波", "物流", 2, "在营", now.minusDays(150)));
        put(entities, new Models.Entity(10, "杭州云栖跨境电商有限公司", "91330108MA2P3Q4R5S", "钱云",
                "13757122010", "杭州市滨江区江南大道3588号", "杭州", "电商", 3, "在营", now.minusDays(260)));
        put(entities, new Models.Entity(11, "上海嘉禾纺织有限公司", "91310120MA1T6U7V8W", "何嘉",
                "13611990011", "上海市奉贤区南桥镇环城东路123号", "上海", "纺织", 2, "在营", now.minusDays(400)));
        put(entities, new Models.Entity(12, "深圳金鹏报关服务有限公司", "91440305MA5X8Y9Z0A", "金鹏",
                "13510770012", "深圳市福田区车公庙泰然九路1号", "深圳", "报关", 2, "在营", now.minusDays(30)));

        put(suspects, new Models.Suspect(101, 1, "宁波海升进出口有限公司", 92,
                List.of("回流环（出口→进口→再出口）", "出口单价高于同 HS 分位 P95", "收汇金额显著低于报关货值"),
                "待核查", "宁波", 3, now.minusDays(3), null, null, null));
        put(suspects, new Models.Suspect(102, 2, "宁波甬泰贸易有限公司", 88,
                List.of("短期内高频报关", "同法人关联 4 家空壳企业", "退税申报与货值背离"),
                "待核查", "宁波", 3, now.minusDays(5), null, null, null));
        put(suspects, new Models.Suspect(103, 3, "宁波裕丰精密制造有限公司", 81,
                List.of("价格异常（低值高报）", "关联交易", "资金回流迹象"),
                "待核查", "宁波", 4, now.minusDays(8), null, null, null));
        put(suspects, new Models.Suspect(104, 4, "上海远洋供应链有限公司", 76,
                List.of("三流背离（收汇/退税）", "物流单证缺失"),
                "待核查", "上海", 3, now.minusDays(11), null, null, null));
        put(suspects, new Models.Suspect(105, 5, "深圳前海速达贸易有限公司", 71,
                List.of("出口后退运率高", "同地址多企业"),
                "待核查", "深圳", 3, now.minusDays(16), null, null, null));
        put(suspects, new Models.Suspect(106, 9, "宁波东港物流有限公司", 64,
                List.of("货代关联集中", "箱号复用"),
                "已确认", "宁波", 2, now.minusDays(24), "customs01", "核查确认存在借用箱号报关，移交稽查", now.minusDays(10)));
        put(suspects, new Models.Suspect(107, 11, "上海嘉禾纺织有限公司", 55,
                List.of("同 HS 价格连续偏离", "退税增长异常"),
                "已排除", "上海", 2, now.minusDays(30), "customs01", "补充提供真实交易凭证，排除嫌疑", now.minusDays(12)));
        put(suspects, new Models.Suspect(108, 6, "杭州丝绸进出口有限公司", 47,
                List.of("季节性高频出口", "法人变更频繁"),
                "待核查", "杭州", 3, now.minusDays(40), null, null, null));

        put(reviews, new Models.ReviewFeedback(201, 106, "已确认", "核查确认存在借用箱号报关，移交稽查",
                "customs01", now.minusDays(10)));
        put(reviews, new Models.ReviewFeedback(202, 107, "已排除", "补充提供真实交易凭证，排除嫌疑",
                "customs01", now.minusDays(12)));

        put(priceAnomalies, new Models.PriceAnomaly(301, 1, "宁波海升进出口有限公司", "8471300000",
                new BigDecimal("12800.00"), new BigDecimal("7200.00"), new BigDecimal("77.8"), "高", "宁波", 3,
                now.minusDays(2), "待处置"));
        put(priceAnomalies, new Models.PriceAnomaly(302, 2, "宁波甬泰贸易有限公司", "8517620000",
                new BigDecimal("960.00"), new BigDecimal("780.00"), new BigDecimal("23.1"), "中", "宁波", 3,
                now.minusDays(4), "待处置"));
        put(priceAnomalies, new Models.PriceAnomaly(303, 4, "上海远洋供应链有限公司", "6109100010",
                new BigDecimal("16.50"), new BigDecimal("11.20"), new BigDecimal("47.3"), "高", "上海", 3,
                now.minusDays(6), "已处置"));
        put(priceAnomalies, new Models.PriceAnomaly(304, 5, "深圳前海速达贸易有限公司", "9403200000",
                new BigDecimal("420.00"), new BigDecimal("300.00"), new BigDecimal("40.0"), "中", "深圳", 3,
                now.minusDays(9), "待处置"));
        put(priceAnomalies, new Models.PriceAnomaly(305, 9, "宁波东港物流有限公司", "3926909090",
                new BigDecimal("3.20"), new BigDecimal("2.95"), new BigDecimal("8.5"), "低", "宁波", 2,
                now.minusDays(13), "已处置"));
        put(priceAnomalies, new Models.PriceAnomaly(306, 11, "上海嘉禾纺织有限公司", "6109100010",
                new BigDecimal("13.80"), new BigDecimal("11.20"), new BigDecimal("23.2"), "中", "上海", 2,
                now.minusDays(18), "已排除"));
        put(priceAnomalies, new Models.PriceAnomaly(307, 3, "宁波裕丰精密制造有限公司", "8471300000",
                new BigDecimal("15900.00"), new BigDecimal("7200.00"), new BigDecimal("120.8"), "高", "宁波", 4,
                now.minusDays(7), "待处置"));
        put(priceAnomalies, new Models.PriceAnomaly(308, 10, "杭州云栖跨境电商有限公司", "8517620000",
                new BigDecimal("1180.00"), new BigDecimal("780.00"), new BigDecimal("51.3"), "高", "杭州", 3,
                now.minusDays(110), "待处置"));

        put(threeFlows, new Models.ThreeFlow(401, 1, "宁波海升进出口有限公司",
                new BigDecimal("2560000.00"), new BigDecimal("980000.00"), new BigDecimal("402000.00"),
                new BigDecimal("61.7"), "背离（收汇严重不足）", "宁波", 3, now.minusDays(3), "待核查"));
        put(threeFlows, new Models.ThreeFlow(402, 2, "宁波甬泰贸易有限公司",
                new BigDecimal("1280000.00"), new BigDecimal("1250000.00"), new BigDecimal("198000.00"),
                new BigDecimal("2.3"), "匹配", "宁波", 3, now.minusDays(5), "已核查"));
        put(threeFlows, new Models.ThreeFlow(403, 4, "上海远洋供应链有限公司",
                new BigDecimal("3420000.00"), new BigDecimal("2100000.00"), new BigDecimal("530000.00"),
                new BigDecimal("38.6"), "部分背离", "上海", 3, now.minusDays(7), "待核查"));
        put(threeFlows, new Models.ThreeFlow(404, 5, "深圳前海速达贸易有限公司",
                new BigDecimal("980000.00"), new BigDecimal("120000.00"), new BigDecimal("152000.00"),
                new BigDecimal("87.8"), "背离（收汇严重不足）", "深圳", 3, now.minusDays(10), "待核查"));
        put(threeFlows, new Models.ThreeFlow(405, 9, "宁波东港物流有限公司",
                new BigDecimal("760000.00"), new BigDecimal("742000.00"), new BigDecimal("118000.00"),
                new BigDecimal("2.4"), "匹配", "宁波", 2, now.minusDays(20), "已核查"));
        put(threeFlows, new Models.ThreeFlow(406, 11, "上海嘉禾纺织有限公司",
                new BigDecimal("560000.00"), new BigDecimal("548000.00"), new BigDecimal("87000.00"),
                new BigDecimal("2.1"), "匹配", "上海", 2, now.minusDays(26), "已核查"));

        put(qualityReports, new Models.QualityReport(501, "customs_declaration", "ingest-2026-0412",
                new BigDecimal("0.0130"), new BigDecimal("0.0060"), 12800, "通过",
                List.of(), "宁波", 2, now.minusDays(4), qualityDimensions("通过"), null, null, null));
        put(qualityReports, new Models.QualityReport(502, "tax_declaration", "ingest-2026-0415",
                new BigDecimal("0.0720"), new BigDecimal("0.0310"), 8600, "阻断",
                List.of("uscc 空值率 7.2% 超阈值 5%", "declared_amount 存在 12 行非数值"), "宁波", 2,
                now.minusDays(7), qualityDimensions("阻断"), "uscc 空值率 7.2% 超阈值，修正后重新导入",
                "system", now.minusDays(7)));
        put(qualityReports, new Models.QualityReport(503, "customs_declaration", "ingest-2026-0402",
                new BigDecimal("0.0080"), new BigDecimal("0.0020"), 15400, "通过",
                List.of(), "上海", 2, now.minusDays(18), qualityDimensions("通过"), null, null, null));
        put(qualityReports, new Models.QualityReport(504, "forex", "ingest-2026-0328",
                new BigDecimal("0.0450"), new BigDecimal("0.0120"), 6400, "警告",
                List.of("forex_amount 缺失 4.5%（阈值 3%）"), "深圳", 2, now.minusDays(35),
                qualityDimensions("警告"), null, null, null));

        put(classificationRules, new Models.ClassificationRule(601, "name", "企业名称", 1, "不脱敏",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(602, "uscc", "统一社会信用代码", 2, "保留前6后4",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(603, "address", "地址", 2, "保留前6",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(604, "declared_amount", "报关货值", 3, "整值掩码",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(605, "legal_rep", "法定代表人", 3, "保留姓氏",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(606, "phone", "联系电话", 4, "保留前3后4",
                now.minusDays(30)));
        put(classificationRules, new Models.ClassificationRule(607, "tax_amount", "退税金额", 3, "整值掩码",
                now.minusDays(15)));
        put(classificationRules, new Models.ClassificationRule(608, "fx_amount", "收汇金额", 3, "整值掩码",
                now.minusDays(15)));

        put(pprlBatches, new Models.PprlBatch(701, "2026-W48 海关×税务", "name_prefix,region_code,industry_code",
                3, 4096, new BigDecimal("1.5"), "SUCCEEDED", 1860, 742, now.minusDays(9), now.minusDays(9),
                "ingest-2026-0412"));
        put(pprlBatches, new Models.PprlBatch(702, "2026-W47 海关×工商", "name_prefix,uscc_prefix",
                3, 4096, new BigDecimal("2.0"), "SUCCEEDED", 2240, 1105, now.minusDays(16), now.minusDays(16),
                "ingest-2026-0402"));
        put(pprlBatches, new Models.PprlBatch(703, "2026-W49 试点批次（演示）", "name_prefix,region_code",
                4, 8192, new BigDecimal("1.0"), "DRAFT", 0, 0, now.minusDays(2), null, null));

        put(candidatePairs, new Models.CandidatePair(801, 1, 4, "宁波海升进出口有限公司", "上海远洋供应链有限公司",
                new BigDecimal("0.82"), "POSSIBLE", "法人关联 + 地址相似", now.minusDays(9), 701));
        put(candidatePairs, new Models.CandidatePair(802, 2, 7, "宁波甬泰贸易有限公司", "上海浦江电子科技有限公司",
                new BigDecimal("0.31"), "UNMATCHED", "名称相似度低", now.minusDays(9), 702));
        put(candidatePairs, new Models.CandidatePair(803, 3, 8, "宁波裕丰精密制造有限公司", "深圳湾创联供应链有限公司",
                new BigDecimal("0.44"), "UNMATCHED", "行业码不一致", now.minusDays(9), 702));
        put(candidatePairs, new Models.CandidatePair(804, 5, 8, "深圳前海速达贸易有限公司", "深圳湾创联供应链有限公司",
                new BigDecimal("0.91"), "MATCH", "同法人 + 同地址 + 名称高相似", now.minusDays(9), 701));
        put(candidatePairs, new Models.CandidatePair(805, 6, 10, "杭州丝绸进出口有限公司", "杭州云栖跨境电商有限公司",
                new BigDecimal("0.67"), "POSSIBLE", "同辖区 + 供应链关系", now.minusDays(9), 702));
        put(candidatePairs, new Models.CandidatePair(806, 9, 12, "宁波东港物流有限公司", "深圳金鹏报关服务有限公司",
                new BigDecimal("0.38"), "UNMATCHED", "无共同属性", now.minusDays(9), 702));
        put(candidatePairs, new Models.CandidatePair(807, 1, 2, "宁波海升进出口有限公司", "宁波甬泰贸易有限公司",
                new BigDecimal("0.73"), "POSSIBLE", "同辖区 + 法人同姓", now.minusDays(9), 701));
        put(candidatePairs, new Models.CandidatePair(808, 4, 11, "上海远洋供应链有限公司", "上海嘉禾纺织有限公司",
                new BigDecimal("0.29"), "UNMATCHED", "行业码不一致", now.minusDays(9), 702));

        put(weakLabels, new Models.WeakLabel(901, "USCC 完全相等", "uscc_a == uscc_b", new BigDecimal("0.42"),
                new BigDecimal("0.98"), new BigDecimal("1.0"), true));
        put(weakLabels, new Models.WeakLabel(902, "名称 Dice ≥ 0.9", "dice(name_a, name_b) >= 0.9",
                new BigDecimal("0.31"), new BigDecimal("0.94"), new BigDecimal("0.8"), true));
        put(weakLabels, new Models.WeakLabel(903, "同法人", "legal_rep_a == legal_rep_b",
                new BigDecimal("0.26"), new BigDecimal("0.88"), new BigDecimal("0.6"), true));
        put(weakLabels, new Models.WeakLabel(904, "同地址", "address_hash_a == address_hash_b",
                new BigDecimal("0.18"), new BigDecimal("0.83"), new BigDecimal("0.5"), false));

        put(releases, new Models.ReleaseTask(1001, "2026-W48 嫌疑清单最小化发布", "D5 嫌疑清单（宁波辖区）",
                List.of("phone", "legal_rep", "declared_amount"), "已发布", "宁波", 3, now.minusDays(6),
                "security01", now.minusDays(5)));
        put(releases, new Models.ReleaseTask(1002, "2026-W47 对齐统计 DP 发布", "B6 对齐统计",
                List.of("phone", "address"), "已发布", "上海", 2, now.minusDays(13), "security01",
                now.minusDays(12)));
        put(releases, new Models.ReleaseTask(1003, "2026-W49 风险画像外发（待审批）", "E1 风险画像",
                List.of("phone", "legal_rep", "declared_amount", "uscc"), "待审批", "宁波", 3,
                now.minusDays(2), null, null));
        put(releases, new Models.ReleaseTask(1004, "2026-W49 价格异常周报", "D2 价格异常",
                List.of("phone"), "草稿", "深圳", 3, now.minusDays(1), null, null));

        put(detectionRuns, new Models.DetectionRun(1101, "2026-W48 全量", 6, 3, 8,
                now.minusDays(4), "customs01"));
        put(detectionRuns, new Models.DetectionRun(1102, "2026-W49 增量", 2, 1, 2,
                now.minusDays(1), "customs01"));
    }

    private static void put(Map<Long, Models.Entity> target, Models.Entity value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.Suspect> target, Models.Suspect value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.ReviewFeedback> target, Models.ReviewFeedback value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.PriceAnomaly> target, Models.PriceAnomaly value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.ThreeFlow> target, Models.ThreeFlow value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.QualityReport> target, Models.QualityReport value) {
        target.put(value.id(), value);
    }

    /** 演示用六维度结论：通过与阻断/警告给出可读差异，供前端展示与验收。 */
    private static List<Models.QualityDimension> qualityDimensions(String status) {
        boolean blocked = "阻断".equals(status);
        boolean warning = "警告".equals(status);
        return List.of(
                new Models.QualityDimension("completeness", "完整性", !blocked && !warning,
                        Map.of("null_rate", blocked ? 0.0720 : warning ? 0.0450 : 0.0130,
                                "required_violations", blocked || warning ? 1 : 0,
                                "null_rate_max", 0.05),
                        blocked ? "uscc 空值率 7.2% 超阈值 5%" : warning ? "forex_amount 缺失 4.5% 超阈值 3%" : ""),
                new Models.QualityDimension("validity", "有效性", !blocked,
                        Map.of("format_error_rate", blocked ? 0.0120 : 0.0020, "threshold", 0.01),
                        blocked ? "declared_amount 存在 12 行非数值" : ""),
                new Models.QualityDimension("accuracy", "准确性", true,
                        Map.of("value_error_rate", 0.0, "threshold", 0.01), ""),
                new Models.QualityDimension("uniqueness", "唯一性", !blocked,
                        Map.of("duplicate_rate", blocked ? 0.0310 : 0.0060, "threshold", 0.0),
                        blocked ? "自然键重复率 3.10% 超阈值 0%" : ""),
                new Models.QualityDimension("consistency", "一致性", !blocked,
                        Map.of("pk_conflict_count", 0, "threshold", 0),
                        ""),
                new Models.QualityDimension("timeliness", "时效性", true,
                        Map.of("max_age_days", 4, "max_staleness_days", 1825), ""));
    }

    

    private static void put(Map<Long, Models.ClassificationRule> target, Models.ClassificationRule value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.PprlBatch> target, Models.PprlBatch value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.CandidatePair> target, Models.CandidatePair value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.WeakLabel> target, Models.WeakLabel value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.ReleaseTask> target, Models.ReleaseTask value) {
        target.put(value.id(), value);
    }

    private static void put(Map<Long, Models.DetectionRun> target, Models.DetectionRun value) {
        target.put(value.id(), value);
    }
}