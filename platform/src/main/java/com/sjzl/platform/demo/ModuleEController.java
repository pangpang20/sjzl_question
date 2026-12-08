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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 模块 E：风险画像（E1）与最小化发布（E3）；审计检索见 AuditController。 */
@RestController
public class ModuleEController {

    private final ModuleEService service;

    public ModuleEController(ModuleEService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/entities")
    @RequiresPermission("e:read")
    public List<Views.EntityView> entities() {
        return service.entities(UserContext.require());
    }

    @GetMapping("/api/v1/entities/{id}/profile")
    @RequiresPermission("e:read")
    public Map<String, Object> profile(@PathVariable("id") long id) {
        return service.profile(id, UserContext.require());
    }

    @GetMapping("/api/v1/e/releases")
    @RequiresPermission("release:read")
    public List<Views.ReleaseView> releases(@RequestParam(value = "status", required = false) String status) {
        return service.releases(UserContext.require(), status);
    }

    @PostMapping("/api/v1/e/releases")
    @RequiresPermission("release:update")
    public ResponseEntity<Views.ReleaseView> createRelease(@RequestBody DemoRequests.ReleaseRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(service.createRelease(request, UserContext.require()));
    }

    @PutMapping("/api/v1/e/releases/{id}")
    @RequiresPermission("release:update")
    public Views.ReleaseView updateRelease(@PathVariable("id") long id,
                                           @RequestBody DemoRequests.ReleaseRequest request) {
        return service.updateRelease(id, request, UserContext.require());
    }

    @DeleteMapping("/api/v1/e/releases/{id}")
    @RequiresPermission("release:update")
    public ResponseEntity<Void> deleteRelease(@PathVariable("id") long id) {
        service.deleteRelease(id, UserContext.require());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/e/releases/{id}/approve")
    @RequiresPermission("release:approve")
    public Views.ReleaseView approveRelease(@PathVariable("id") long id) {
        return service.approveRelease(id, UserContext.require());
    }

    @GetMapping("/api/v1/e/summary")
    @RequiresPermission("release:read")
    public Map<String, Object> summary() {
        return service.summary(UserContext.require());
    }
}