package com.sjzl.platform.audit;

import com.sjzl.platform.audit.entity.AuditLog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 审计检索接口（FR-E2：按时间/操作人/操作类型检索）。 */
@RestController
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping("/api/v1/audit")
    public List<AuditLog> query(
            @RequestParam(value = "op", required = false) String op,
            @RequestParam(value = "operator", required = false) String operator,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return auditService.query(op, operator, limit);
    }
}