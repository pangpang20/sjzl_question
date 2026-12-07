package com.sjzl.platform.ingest.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 导入任务视图（返回给前端工作台）。
 *
 * @param id               平台侧任务主键
 * @param jobRef           算法层任务号
 * @param sourceSys        数据源
 * @param mode             全量/增量
 * @param status           SUCCEEDED / PARTIAL / BLOCKED / FAILED
 * @param mappingVersion   使用的映射版本
 * @param mappingSignature 映射签名（审计可复核）
 * @param totalRows        读取行数
 * @param acceptedRows     通过标准化行数
 * @param rejectedRows     失败行数
 * @param blocked          是否被闸门阻断
 * @param blockReason      阻断原因
 * @param errors           错误定位清单（行号/字段/错误码）
 * @param createdAt        创建时间
 * @param finishedAt       结束时间
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record IngestJobView(
        Long id,
        String jobRef,
        String sourceSys,
        String mode,
        String status,
        String mappingVersion,
        String mappingSignature,
        Integer totalRows,
        Integer acceptedRows,
        Integer rejectedRows,
        Boolean blocked,
        String blockReason,
        List<Map<String, Object>> errors,
        Boolean errorsTruncated,
        LocalDateTime createdAt,
        LocalDateTime finishedAt) {
}