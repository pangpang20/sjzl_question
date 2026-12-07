package com.sjzl.platform.ingest.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 导入请求（跨层统一 snake_case JSON，与算法层契约一致）。
 *
 * @param sourceSys       数据源：customs_declaration / tax_declaration / business_registration 等
 * @param mode            full（全量）或 incremental（增量）
 * @param path            服务端可读文件路径（与 content 二选一）
 * @param content         内联数据文本（与 path 二选一，仅限小批量/联调）
 * @param fmt             csv / jsonl / json（为空时按路径推断）
 * @param encoding        文本编码，默认 utf-8-sig
 * @param delimiter       CSV 分隔符（默认逗号/TSV 制表符）
 * @param mappingVersion  指定映射版本，为空取最新
 * @param since           增量起始水印（ISO-8601），为空则续用状态库
 * @param strict          严格模式：任一行失败即整批阻断
 * @param maxErrorSamples 返回的错误样例上限
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record IngestRunRequest(
        @NotBlank(message = "source_sys 不能为空") String sourceSys,
        @Pattern(regexp = "full|incremental", message = "mode 必须是 full 或 incremental") String mode,
        String path,
        String content,
        @Pattern(regexp = "csv|jsonl|json", message = "fmt 必须是 csv/jsonl/json") String fmt,
        String encoding,
        String delimiter,
        String mappingVersion,
        String since,
        Boolean strict,
        Integer maxErrorSamples) {

    @AssertTrue(message = "path 与 content 必须且只能提供一个")
    public boolean isSourceSpecified() {
        boolean hasPath = path != null && !path.isBlank();
        boolean hasContent = content != null && !content.isEmpty();
        return hasPath ^ hasContent;
    }

    public String resolvedMode() {
        return mode == null || mode.isBlank() ? "full" : mode;
    }
}