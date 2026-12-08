package com.sjzl.platform.mapping;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.sjzl.platform.ingest.entity.FieldMappingDoc;
import com.sjzl.platform.security.RequiresPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 字段映射配置接口（校验 / 保存 / 查询当前版本）。 */
@RestController
@RequestMapping("/api/v1/mappings")
public class MappingController {

    private final MappingService mappingService;

    public MappingController(MappingService mappingService) {
        this.mappingService = mappingService;
    }

    @PostMapping("/validate")
    @RequiresPermission("a:update")
    public Map<String, Object> validate(
            @Valid @RequestBody MappingValidationBody body,
            @RequestHeader(value = "X-Operator", defaultValue = "anonymous") String operator) {
        return mappingService.validate(body.mapping(), operator);
    }

    @PutMapping("/{sourceSys}")
    @RequiresPermission("a:update")
    public ResponseEntity<FieldMappingDoc> save(
            @PathVariable("sourceSys") String sourceSys,
            @RequestBody Map<String, Object> mapping,
            @RequestHeader(value = "X-Operator", defaultValue = "anonymous") String operator) {
        return ResponseEntity.status(HttpStatus.CREATED).body(mappingService.save(sourceSys, mapping, operator));
    }

    @GetMapping("/{sourceSys}")
    @RequiresPermission("a:read")
    public FieldMappingDoc latest(@PathVariable("sourceSys") String sourceSys) {
        return mappingService.latest(sourceSys);
    }

    /** 校验请求体（嵌套一层 mapping 便于前端复用表单）。 */
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record MappingValidationBody(@NotNull(message = "mapping 不能为空") Map<String, Object> mapping) {
    }
}