package com.sjzl.platform.demo;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 样例使用视图（snake_case）。样例数据与结果均由平台层真实计算后返回，前端只做展示。 */
public final class SampleViews {

    private SampleViews() {
    }

    /** 模块清单项：仅返回当前主体具备读权限的模块。 */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SampleModuleView(String module, String title, String description, String permission,
                                   int steps, String prerequisite) {
    }

    /** 步骤定义：示例输入 + 使用步骤说明 + 预期输出快照。 */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SampleStepView(String module, int index, String key, String title, String instruction,
                                 Map<String, Object> input, Map<String, Object> expected) {
    }

    /** 模块详情：链路位置与全部步骤。 */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SampleModuleDetailView(String module, String title, String description, String permission,
                                         String prerequisite, String chain_hint, List<SampleStepView> steps) {
    }

    /** 执行一步：expected 为固定快照，actual 为后端真实结果，chain 为累积链路上下文。 */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record SampleStepRunView(String chainId, String module, int index, String step, String title,
                                    Map<String, Object> input, Map<String, Object> expected,
                                    Map<String, Object> actual, boolean matched, Map<String, Object> chain,
                                    String nextStep, String nextModule, LocalDateTime executedAt) {
    }
}