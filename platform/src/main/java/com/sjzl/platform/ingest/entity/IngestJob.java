package com.sjzl.platform.ingest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 导入任务记录（模块 A 编排留痕）。
 *
 * <p>只存计数、错误定位与签名，<b>不存业务记录本身</b>：标准化后的实体记录由 MDM 落库（S5），
 * 平台层当前仅做编排与审计，避免敏感明文在平台库二次留存。</p>
 */
@Data
@TableName("ingest_job")
public class IngestJob {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 算法层返回的任务号（retry- 前缀表示重试）。 */
    private String jobRef;

    private String sourceSys;

    private String mode;

    /** SUCCEEDED / PARTIAL / BLOCKED / FAILED */
    private String status;

    private String mappingVersion;

    private String mappingSignature;

    private Integer totalRows;

    private Integer acceptedRows;

    private Integer rejectedRows;

    /** 被质量闸门阻断（不得进入对齐）。 */
    private Boolean blocked;

    private String blockReason;

    /** 错误定位清单 JSON（行号/字段/错误码/摘要，不含字段值）。 */
    private String errorsJson;

    /** 错误清单是否因采样上限被截断（true 表示失败行数多于 errorsJson）。 */
    private Boolean errorsTruncated;

    /** 全部失败行物理行号 JSON（不受采样上限截断，供按行重试覆盖全量失败行）。 */
    private String failedLineNosJson;

    /** 全部失败行的内容指纹 JSON（`line_no -> raw_digest`），重试时校验源行未被改写。 */
    private String failedLineDigestsJson;

    /** 源引用：文件路径或 &lt;inline&gt;（不保存内联内容，避免明文落库）。 */
    private String sourceRef;

    private LocalDateTime createdAt;

    private LocalDateTime finishedAt;
}