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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 模块 B：PPRL 批次与参数面板。 */
@RestController
@RequestMapping("/api/v1/pprl")
public class ModuleBController {

    private final ModuleBService service;

    public ModuleBController(ModuleBService service) {
        this.service = service;
    }

    @GetMapping("/batches")
    @RequiresPermission("b:read")
    public List<Views.PprlBatchView> batches() {
        return service.batches();
    }

    @PostMapping("/batches")
    @RequiresPermission("b:update")
    public ResponseEntity<Views.PprlBatchView> create(@RequestBody DemoRequests.PprlBatchRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(request, UserContext.require()));
    }

    @PutMapping("/batches/{id}")
    @RequiresPermission("b:update")
    public Views.PprlBatchView update(@PathVariable("id") long id,
                                      @RequestBody DemoRequests.PprlBatchRequest request) {
        return service.update(id, request, UserContext.require());
    }

    @DeleteMapping("/batches/{id}")
    @RequiresPermission("b:update")
    public ResponseEntity<Void> delete(@PathVariable("id") long id) {
        service.delete(id, UserContext.require());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/batches/{id}/run")
    @RequiresPermission("b:run")
    public Views.PprlBatchView run(@PathVariable("id") long id) {
        return service.run(id, UserContext.require());
    }
}