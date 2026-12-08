package com.sjzl.platform.ingest;

import com.sjzl.platform.ingest.dto.IngestJobView;
import com.sjzl.platform.ingest.dto.IngestRunRequest;
import com.sjzl.platform.security.RequiresPermission;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模块 A 导入接口。
 *
 * <p>操作人取请求头 {@code X-Operator}（RBAC 在 S5 接入后改为从令牌解析，此处先留痕）。</p>
 */
@RestController
@RequestMapping("/api/v1/ingest")
public class IngestController {

    private final IngestJobService ingestJobService;

    public IngestController(IngestJobService ingestJobService) {
        this.ingestJobService = ingestJobService;
    }

    @PostMapping("/jobs")
    @RequiresPermission("a:run")
    public ResponseEntity<IngestJobView> run(
            @Valid @RequestBody IngestRunRequest request,
            @RequestHeader(value = "X-Operator", defaultValue = "anonymous") String operator) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ingestJobService.run(request, operator));
    }

    @GetMapping("/jobs/{id}")
    @RequiresPermission("a:read")
    public IngestJobView get(@PathVariable("id") Long id) {
        return ingestJobService.get(id);
    }

    @GetMapping("/jobs")
    @RequiresPermission("a:read")
    public List<IngestJobView> recent(
            @RequestParam(value = "source_sys", required = false) String sourceSys,
            @RequestParam(value = "limit", defaultValue = "20") int limit) {
        return ingestJobService.recent(sourceSys, limit);
    }

    /**
     * 重试失败行：默认沿用原任务的数据源与文件路径，只重跑失败物理行。
     * 若原始数据为内联内容，需在请求体中重新提供 content。
     */
    @PostMapping("/jobs/{id}/retry")
    @RequiresPermission("a:run")
    public ResponseEntity<IngestJobView> retry(
            @PathVariable("id") Long id,
            @RequestBody(required = false) @Valid IngestRunRequest override,
            @RequestHeader(value = "X-Operator", defaultValue = "anonymous") String operator) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ingestJobService.retry(id, override, operator));
    }
}