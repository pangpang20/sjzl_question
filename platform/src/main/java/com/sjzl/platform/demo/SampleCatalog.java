package com.sjzl.platform.demo;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 样例目录：A–E 模块与步骤的唯一事实来源（固定只读样例，不触碰真实业务数据）。
 *
 * <p>每一步包含：步骤说明、示例输入（可一键填入页面表单）、预期输出快照（expected）。
 * 真实结果由 {@link SampleService} 调用 ModuleA–E Service 计算后作为 actual 返回，
 * 预期快照仅用于对照，不参与业务判定。</p>
 */
public final class SampleCatalog {

    /** 步骤定义。 */
    public record Step(String module, int index, String key, String title, String instruction,
                       Map<String, Object> input, Map<String, Object> expected) {
    }

    /** 模块定义。 */
    public record Module(String key, String title, String description, String permission,
                         String prerequisite, String chainHint, List<Step> steps) {
    }

    private static final List<Module> MODULES = List.of(
            module("a", "A 数据接入", "a:read", "链路起点：无前置样例",
                    "样例链路第 1 站：用固定报关批次跑通「导入 → 质检 → 分级脱敏」口径，产出 B 的分块键依据。",
                    "A 的质检结论与分级口径决定 B 的分块键选择",
                    step("a", 1, "quality-report", "查看样例批次质检结论",
                            "点击「运行本步」读取海关报关样例批次的质量报告：确认批次号、空值率、重复率与阻断结论。"
                                    + "该批次引用会写入链路上下文，供后续模块追溯。",
                            data("source_sys", "customs_declaration", "status", "通过",
                                    "batch_ref", "ingest-2026-0412"),
                            data("source_sys", "customs_declaration", "batch_ref", "ingest-2026-0412",
                                    "status", "通过", "total_rows", 12800, "null_rate", 0.0130)),
                    step("a", 2, "classification", "查看字段分级与脱敏口径",
                            "读取分级规则中样例涉及的 4 个字段：分级 > 1 的字段被标记为脱敏字段，"
                                    + "这些字段不会进入 B 的分块键，保证 PPRL 只使用可共享前缀。",
                            data("fields", List.of("uscc", "address", "declared_amount", "phone")),
                            data("fields_count", 4, "masked_fields",
                                    List.of("uscc", "address", "declared_amount", "phone")))),

            module("b", "B 隐私保护记录链接（PPRL）", "b:read", "前置：A 的分块键口径",
                    "样例链路第 2 站：用 A 的分块键口径查看 PPRL 批次参数与运行结果，产出候选对与匹配对规模。",
                    "B 的候选对规模与 PPRL 批次号进入 C 的候选对样例",
                    step("b", 1, "batch-params", "查看样例 PPRL 批次参数",
                            "读取最近一次成功运行的 PPRL 批次：分块键、q-gram、布隆哈希位数与差分隐私 ε。"
                                    + "系统同时按 A 的脱敏字段口径重新计算可用分块键（active_block_keys）。",
                            data("name", "2026-W50 样例批次：pprl-demo",
                                    "block_keys", "name_prefix,region_code,industry_code",
                                    "bf_qgram", 3, "bf_hash_count", 4096, "epsilon", 1.5),
                            data("batch_id", 701, "status", "SUCCEEDED",
                                    "block_keys", "name_prefix,region_code,industry_code",
                                    "active_block_keys", "name_prefix,region_code,industry_code",
                                    "bf_qgram", 3, "bf_hash_count", 4096, "epsilon", 1.5)),
                    step("b", 2, "batch-result", "查看批次运行结果与匹配率",
                            "同批次的候选对 / 匹配对规模来自批次真实运行结果；匹配率由后端按「匹配对 ÷ 候选对」计算，"
                                    + "不是前端估算。匹配对规模写入链路，供 C 对照候选对池。",
                            data("batch_id", 701, "epsilon", 1.5),
                            data("batch_id", 701, "status", "SUCCEEDED", "candidate_pairs", 1860,
                                    "matched_pairs", 742))),

            module("c", "C 实体解析", "c:read", "前置：B 的 PPRL 批次",
                    "样例链路第 3 站：用 B 的批次上下文查看候选对与弱监督标签，产出下游目标实体。",
                    "C 命中的候选对与实体 ID 进入 D 的检出样例",
                    step("c", 1, "candidate-pairs", "查看候选对判定结果",
                            "按判定 MATCH、相似度下限 0.85 读取候选对：首条 MATCH 候选对的左右实体 ID 写入链路，"
                                    + "作为 D 检出样例的目标实体。",
                            data("decision", "MATCH", "min_similarity", 0.85),
                            data("decision", "MATCH", "min_similarity", 0.85, "total", 1, "match_count", 1,
                                    "top_pair_id", 804, "top_left_entity_id", 5,
                                    "top_similarity", 0.91, "top_decision", "MATCH")),
                    step("c", 2, "weak-labels", "查看弱监督标签函数",
                            "读取弱监督标签函数清单：启用数量与覆盖率最高的函数决定标注质量，"
                                    + "对应 PRD 中「弱监督解决标注稀缺」的设计。",
                            data("enabled_only", false),
                            data("total", 4, "enabled_count", 3, "top_label_name", "USCC 完全相等",
                                    "top_label_coverage", 0.42))),

            module("d", "D 出口套退税识别", "d:read", "前置：C 的目标实体",
                    "样例链路第 4 站：用 C 的目标实体查价格异常与嫌疑清单，产出嫌疑实体与嫌疑 ID。",
                    "D 的嫌疑实体与嫌疑 ID 进入 E 的风险画像样例",
                    step("d", 1, "price-anomalies", "查看目标实体的价格异常",
                            "用 C 写入链路的目标实体 ID 过滤价格异常：查看报关单价、基准价、偏离度、严重度与处置状态。"
                                    + "若当前主体的数据范围内没有该实体记录，后端会回退到可见记录并标注 chain_fallback。",
                            data("severity", "中"),
                            data("entity_id", 5, "total", 1, "top_anomaly_id", 304,
                                    "top_hs_code", "9403200000", "top_severity", "中")),
                    step("d", 2, "suspects", "查看目标实体的嫌疑清单",
                            "按风险分下限 60 过滤同一实体的嫌疑记录：风险分、状态与风险因素进入 E 画像。",
                            data("risk_min", 60),
                            data("entity_id", 5, "total", 1, "top_suspect_id", 105,
                                    "top_risk_score", 71, "top_status", "待核查"))),

            module("e", "E 风险治理", "e:read", "前置：D 的嫌疑实体",
                    "样例链路第 5 站：用 D 的嫌疑实体打开风险画像与时间线，完成 A→E 端到端链路。",
                    "E 为链路终点：画像风险分与时间线由 D 的嫌疑实体驱动",
                    step("e", 1, "risk-profile", "查看目标实体的风险画像",
                            "用 D 写入链路的嫌疑实体 ID 打开风险画像：风险分、风险等级与风险因素来自"
                                    + "嫌疑 / 价格异常 / 三流记录的真实聚合。",
                            data("entity_id", 5),
                            data("entity_id", 5, "risk_score", 71, "risk_level", "高", "suspect_count", 1)),
                    step("e", 2, "timeline", "查看画像时间线与关联图",
                            "同一画像的时间线（接入 → 嫌疑 → 价格异常 → 三流）与关联图节点/边数量，"
                                    + "用于校验上游 A–D 的记录都已进入该实体的治理视图。",
                            data("entity_id", 5),
                            data("entity_id", 5, "timeline_count", 4)))
    );

    private SampleCatalog() {
    }

    public static List<Module> modules() {
        return MODULES;
    }

    public static Optional<Module> module(String key) {
        return MODULES.stream().filter(module -> module.key().equals(key)).findFirst();
    }

    public static Optional<Module> nextModule(String key) {
        for (int i = 0; i < MODULES.size(); i++) {
            if (MODULES.get(i).key().equals(key) && i + 1 < MODULES.size()) {
                return Optional.of(MODULES.get(i + 1));
            }
        }
        return Optional.empty();
    }

    public static Optional<Step> step(String moduleKey, String stepKey) {
        return module(moduleKey)
                .flatMap(module -> module.steps().stream().filter(step -> step.key().equals(stepKey)).findFirst());
    }

    private static Module module(String key, String title, String permission, String prerequisite,
                                 String description, String chainHint, Step... steps) {
        return new Module(key, title, description, permission, prerequisite, chainHint, List.of(steps));
    }

    private static Step step(String module, int index, String key, String title, String instruction,
                             Map<String, Object> input, Map<String, Object> expected) {
        return new Step(module, index, key, title, instruction, input, expected);
    }

    /** 有序键值对数构造（保持 JSON 字段顺序稳定，便于前端展示与对照）。 */
    private static Map<String, Object> data(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }
}