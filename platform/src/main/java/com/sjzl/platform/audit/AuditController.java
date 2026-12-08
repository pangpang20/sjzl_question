package com.sjzl.platform.audit;

import com.sjzl.platform.audit.entity.AuditLog;
import com.sjzl.platform.security.RequiresPermission;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/** 审计检索接口（FR-E2：按时间/操作人/操作类型检索）。 */
@RestController
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping("/api/v1/audit")
    @RequiresPermission("audit:read")
    public List<AuditLog> query(
            @RequestParam(value = "op", required = false) String op,
            @RequestParam(value = "operator", required = false) String operator,
            @RequestParam(value = "from", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(value = "to", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return auditService.query(op, operator, from, to, limit);
    }
}