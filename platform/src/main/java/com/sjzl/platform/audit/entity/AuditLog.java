package com.sjzl.platform.audit.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 审计日志（FR-E2，只追加）。
 *
 * <p>记录每次导入/映射变更/查询的目的、范围与操作人；{@code dpEpsilon} 预留给模块 B 的
 * 差分隐私参数留痕。表上不设 update/delete 语句，写入即不可改。</p>
 */
@Data
@TableName("audit_log")
public class AuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 操作类型：INGEST_RUN / INGEST_RETRY / MAPPING_SAVE / MAPPING_VALIDATE ... */
    private String op;

    /** 操作人（登录名或 API 调用方标识）。 */
    @TableField("operator_id")
    private String operator;

    /** 操作对象：source_sys、job_ref 等。 */
    private String target;

    /** 差分隐私 ε（模块 B 使用；此处预留留痕字段）。 */
    private BigDecimal dpEpsilon;

    /** 结构化明细（JSON 文本，不含敏感明文）。 */
    private String detail;

    private LocalDateTime createdAt;
}