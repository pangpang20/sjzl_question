package com.sjzl.platform.demo;

import com.sjzl.platform.security.RequiresPermission;
import com.sjzl.platform.security.UserContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 模块 A：质量报告与分类分级规则（A2/A3）。 */
@RestController
@RequestMapping("/api/v1/a")
public class ModuleAController {

    private final ModuleAService service;

    public ModuleAController(ModuleAService service) {
        this.service = service;
    }

    @GetMapping("/quality-reports")
    @RequiresPermission("a:read")
    public List<Views.QualityReportView> qualityReports(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "source_sys", required = false) String sourceSys) {
        return service.qualityReports(UserContext.require(), status, sourceSys);
    }

    @GetMapping("/quality-reports/{id}")
    @RequiresPermission("a:read")
    public Views.QualityReportView getQualityReport(@PathVariable("id") long id) {
        return service.getQualityReport(id, UserContext.require());
    }

    @PostMapping("/quality-reports/{id}/block")
    @RequiresPermission("a:update")
    public Views.QualityReportView blockQualityReport(@PathVariable("id") long id,
                                                      @RequestBody DemoRequests.QualityBlockRequest request) {
        return service.blockQualityReport(id, request == null ? null : request.reason(), UserContext.require());
    }

    @PostMapping("/quality-reports/{id}/unblock")
    @RequiresPermission("a:update")
    public Views.QualityReportView unblockQualityReport(@PathVariable("id") long id,
                                                        @RequestBody(required = false) DemoRequests.QualityBlockRequest request) {
        return service.unblockQualityReport(id, request == null ? null : request.reason(), UserContext.require());
    }

    @PostMapping("/quality-reports")
    @RequiresPermission("a:create")
    public ResponseEntity<Views.QualityReportView> createQualityReport(
            @RequestBody DemoRequests.QualityReportRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createQualityReport(request, UserContext.require()));
    }

    @PutMapping("/quality-reports/{id}")
    @RequiresPermission("a:update")
    public Views.QualityReportView updateQualityReport(@PathVariable("id") long id,
                                                       @RequestBody DemoRequests.QualityReportRequest request) {
        return service.updateQualityReport(id, request, UserContext.require());
    }

    @DeleteMapping("/quality-reports/{id}")
    @RequiresPermission("a:delete")
    public ResponseEntity<Void> deleteQualityReport(@PathVariable("id") long id) {
        service.deleteQualityReport(id, UserContext.require());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/classification-rules")
    @RequiresPermission("a:read")
    public List<Views.ClassificationRuleView> rules() {
        return service.rules(UserContext.require());
    }

    @PostMapping("/classification-rules")
    @RequiresPermission("a:create")
    public ResponseEntity<Views.ClassificationRuleView> createRule(
            @RequestBody DemoRequests.ClassificationRuleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createRule(request, UserContext.require()));
    }

    @PutMapping("/classification-rules/{id}")
    @RequiresPermission("a:update")
    public Views.ClassificationRuleView updateRule(@PathVariable("id") long id,
                                                    @RequestBody DemoRequests.ClassificationRuleRequest request) {
        return service.updateRule(id, request, UserContext.require());
    }

    @DeleteMapping("/classification-rules/{id}")
    @RequiresPermission("a:delete")
    public ResponseEntity<Void> deleteRule(@PathVariable("id") long id) {
        service.deleteRule(id, UserContext.require());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/summary")
    @RequiresPermission("a:read")
    public Map<String, Object> summary() {
        return service.summary(UserContext.require());
    }
}