package com.sjzl.platform.audit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.audit.entity.AuditLog;
import com.sjzl.platform.audit.mapper.AuditLogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 审计服务：所有对敏感数据的编排动作都必须在此留痕（FR-E2）。
 *
 * <p>只追加、不提供修改/删除入口。明细里只允许出现计数、字段名、行号、签名等元数据，
 * 不允许写入业务明文字段值。</p>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogMapper auditLogMapper;
    private final ObjectMapper objectMapper;

    public AuditService(AuditLogMapper auditLogMapper, ObjectMapper objectMapper) {
        this.auditLogMapper = auditLogMapper;
        this.objectMapper = objectMapper;
    }

    public AuditLog record(String op, String operator, String target, BigDecimal dpEpsilon, Map<String, Object> detail) {
        AuditLog entry = new AuditLog();
        entry.setOp(op);
        entry.setOperator(operator);
        entry.setTarget(target);
        entry.setDpEpsilon(dpEpsilon);
        entry.setDetail(toJson(detail));
        entry.setCreatedAt(LocalDateTime.now());
        auditLogMapper.insert(entry);
        log.info("审计留痕 op={} operator={} target={}", op, operator, target);
        return entry;
    }

    public List<AuditLog> query(String op, String operator, LocalDateTime from, LocalDateTime to, int limit) {
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<>();
        if (op != null && !op.isBlank()) {
            wrapper.eq(AuditLog::getOp, op);
        }
        if (operator != null && !operator.isBlank()) {
            wrapper.eq(AuditLog::getOperator, operator);
        }
        if (from != null) {
            wrapper.ge(AuditLog::getCreatedAt, from);
        }
        if (to != null) {
            wrapper.le(AuditLog::getCreatedAt, to);
        }
        wrapper.orderByDesc(AuditLog::getId).last("limit " + Math.max(1, Math.min(limit, 500)));
        return auditLogMapper.selectList(wrapper);
    }

    private String toJson(Map<String, Object> detail) {
        try {
            return objectMapper.writeValueAsString(detail == null ? Map.of() : detail);
        } catch (JsonProcessingException exception) {
            // 审计不能因序列化失败而丢事件
            log.warn("审计明细序列化失败，降级为 toString", exception);
            return String.valueOf(detail);
        }
    }
}