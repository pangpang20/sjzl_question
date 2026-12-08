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

/** 模块 D：价格异常 / 三流合一 / 嫌疑清单与核查反馈 / 检测运行。 */
@RestController
@RequestMapping("/api/v1/d")
public class ModuleDController {

    private final ModuleDService service;

    public ModuleDController(ModuleDService service) {
        this.service = service;
    }

    @GetMapping("/price-anomalies")
    @RequiresPermission("d:read")
    public List<Views.PriceAnomalyView> priceAnomalies(
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return service.priceAnomalies(UserContext.require(), severity, status, keyword);
    }

    @PutMapping("/price-anomalies/{id}/status")
    @RequiresPermission("d:update")
    public Views.PriceAnomalyView updatePriceStatus(@PathVariable("id") long id,
                                                    @RequestParam("status") String status) {
        return service.updatePriceStatus(id, status, UserContext.require());
    }

    @GetMapping("/three-flows")
    @RequiresPermission("d:read")
    public List<Views.ThreeFlowView> threeFlows(
            @RequestParam(value = "conclusion", required = false) String conclusion,
            @RequestParam(value = "status", required = false) String status) {
        return service.threeFlows(UserContext.require(), conclusion, status);
    }

    @PostMapping("/three-flows/{id}/recompute")
    @RequiresPermission("d:run")
    public Views.ThreeFlowView recomputeThreeFlow(@PathVariable("id") long id) {
        return service.recomputeThreeFlow(id, UserContext.require());
    }

    @GetMapping("/suspects")
    @RequiresPermission("d:read")
    public List<Views.SuspectView> suspects(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "risk_min", required = false) Integer riskMin,
            @RequestParam(value = "keyword", required = false) String keyword) {
        return service.suspects(UserContext.require(), status, riskMin, keyword);
    }

    @GetMapping("/suspects/{id}")
    @RequiresPermission("d:read")
    public Views.SuspectView suspect(@PathVariable("id") long id) {
        return service.suspect(id, UserContext.require());
    }

    @PostMapping("/suspects")
    @RequiresPermission("d:create")
    public ResponseEntity<Views.SuspectView> createSuspect(@RequestBody DemoRequests.SuspectRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createSuspect(request, UserContext.require()));
    }

    @PutMapping("/suspects/{id}")
    @RequiresPermission("d:update")
    public Views.SuspectView updateSuspect(@PathVariable("id") long id,
                                           @RequestBody DemoRequests.SuspectRequest request) {
        return service.updateSuspect(id, request, UserContext.require());
    }

    @DeleteMapping("/suspects/{id}")
    @RequiresPermission("d:delete")
    public ResponseEntity<Void> deleteSuspect(@PathVariable("id") long id) {
        service.deleteSuspect(id, UserContext.require());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/suspects/{id}/review")
    @RequiresPermission("d:review")
    public Views.SuspectView review(@PathVariable("id") long id,
                                    @RequestBody DemoRequests.ReviewRequest request) {
        return service.review(id, request, UserContext.require());
    }

    @GetMapping("/suspects/{id}/reviews")
    @RequiresPermission("d:read")
    public List<Views.ReviewView> reviews(@PathVariable("id") long id) {
        return service.reviews(id, UserContext.require());
    }

    @PostMapping("/detect")
    @RequiresPermission("d:run")
    public Views.DetectionRunView detect(@RequestBody(required = false) DemoRequests.DetectionRequest request) {
        return service.detect(request, UserContext.require());
    }

    @GetMapping("/detection-runs")
    @RequiresPermission("d:read")
    public List<Views.DetectionRunView> runs() {
        return service.runs(UserContext.require());
    }

    @GetMapping("/summary")
    @RequiresPermission("d:read")
    public Map<String, Object> summary() {
        return service.summary(UserContext.require());
    }
}