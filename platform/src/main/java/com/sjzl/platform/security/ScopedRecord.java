package com.sjzl.platform.security;

import java.time.LocalDateTime;

/** 参与数据级（行级）过滤的业务记录视图。 */
public interface ScopedRecord {

    /** 数据所属辖区。 */
    String jurisdiction();

    /** 数据分级（1 公开 / 2 内部 / 3 敏感 / 4 核心）。 */
    int classification();

    /** 记录产生时间，用于时间窗（ABAC）判定。 */
    LocalDateTime createdAt();
}