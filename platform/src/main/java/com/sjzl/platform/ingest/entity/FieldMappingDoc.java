package com.sjzl.platform.ingest.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 字段映射配置（FR-A1「字段映射可配置」的持久化载体）。
 *
 * <p>每次保存产生一条带版本号与签名的记录，算法层按 (source_sys, version) 取用；
 * 历史版本保留以便回溯「某批次用了哪一版映射」。</p>
 */
@Data
@TableName("field_mapping")
public class FieldMappingDoc {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String sourceSys;

    private String version;

    /** 算法层计算的配置签名（SHA-256 前 16 位）。 */
    private String signature;

    /** 映射配置 JSON（列名映射与变换，非敏感数据）。 */
    private String configJson;

    private Boolean enabled;

    private String updatedBy;

    private LocalDateTime updatedAt;
}