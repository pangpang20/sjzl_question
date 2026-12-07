package com.sjzl.platform.audit.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sjzl.platform.audit.entity.AuditLog;

/** 审计日志 Mapper（仅追加，无更新/删除方法）。 */
public interface AuditLogMapper extends BaseMapper<AuditLog> {
}