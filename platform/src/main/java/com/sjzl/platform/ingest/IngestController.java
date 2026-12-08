package com.sjzl.platform.ingest;

import com.sjzl.platform.ingest.dto.IngestJobView;
import com.sjzl.platform.ingest.dto.IngestRunRequest;
import com.sjzl.platform.security.RequiresPermission;
import com.sjzl.platform.security.UserContext;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模块 A 导入接口。
 *
 * <p>操作人取自认证令牌主体（{@link UserContext#operatorName()}），不信任客户端自报的请求头。</p>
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
            @Valid @RequestBody IngestRunRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ingestJobService.run(request, UserContext.operatorName()));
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
            @RequestBody(required = false) @Valid IngestRunRequest override) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ingestJobService.retry(id, override, UserContext.operatorName()));
    }
}