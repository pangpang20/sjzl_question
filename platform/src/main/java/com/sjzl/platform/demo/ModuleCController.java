package com.sjzl.platform.demo;

import com.sjzl.platform.security.RequiresPermission;
import com.sjzl.platform.security.UserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 模块 C：候选对、弱监督标签函数、文本基线评测。 */
@RestController
@RequestMapping("/api/v1/er")
public class ModuleCController {

    private final ModuleCService service;

    public ModuleCController(ModuleCService service) {
        this.service = service;
    }

    @GetMapping("/candidate-pairs")
    @RequiresPermission("c:read")
    public List<Views.CandidatePairView> pairs(
            @RequestParam(value = "decision", required = false) String decision,
            @RequestParam(value = "min_similarity", required = false) BigDecimal minSimilarity) {
        return service.pairs(decision, minSimilarity);
    }

    @PutMapping("/candidate-pairs/{id}")
    @RequiresPermission("c:update")
    public Views.CandidatePairView updateDecision(@PathVariable("id") long id,
                                                  @RequestBody DemoRequests.CandidateDecisionRequest request) {
        return service.updateDecision(id, request, UserContext.require());
    }

    @GetMapping("/weak-labels")
    @RequiresPermission("c:read")
    public List<Views.WeakLabelView> weakLabels() {
        return service.weakLabels();
    }

    @PutMapping("/weak-labels/{id}")
    @RequiresPermission("c:update")
    public Views.WeakLabelView toggle(@PathVariable("id") long id, @RequestParam("enabled") boolean enabled) {
        return service.toggleWeakLabel(id, enabled, UserContext.require());
    }

    @GetMapping("/metrics")
    @RequiresPermission("c:read")
    public Map<String, Object> metrics() {
        return service.metrics();
    }

    @PostMapping("/run")
    @RequiresPermission("c:run")
    public Map<String, Object> run() {
        return service.run(UserContext.require());
    }
}