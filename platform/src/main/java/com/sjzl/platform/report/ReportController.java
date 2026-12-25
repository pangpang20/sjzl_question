package com.sjzl.platform.report;

import com.sjzl.platform.security.RequiresPermission;
import com.sjzl.platform.security.UserContext;
import com.sjzl.platform.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** 数据报表：概览 / 分页明细 / CSV 导出（均受 report:read 保护，行级过滤在服务层统一完成）。 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private static final Logger log = LoggerFactory.getLogger(ReportController.class);
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final ReportService service;

    public ReportController(ReportService service) {
        this.service = service;
    }

    @GetMapping("/summary")
    @RequiresPermission("report:read")
    public ReportViews.SummaryView summary(
            @RequestParam(value = "preset", required = false) String preset,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "module", required = false) String module,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "owner", required = false) String owner) {
        UserPrincipal principal = UserContext.require();
        ReportQuery query = ReportQuery.of(preset, start, end, module, status, owner, null, null, null, null);
        log.info("报表概览请求 用户={} preset={} start={} end={} module={} status={} owner={}", principal.username(),
                query.preset(), query.start(), query.end(), query.module(), query.status(), query.owner());
        return service.summary(principal, query);
    }

    @GetMapping("/detail")
    @RequiresPermission("report:read")
    public ReportViews.DetailView detail(
            @RequestParam(value = "preset", required = false) String preset,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "module", required = false) String module,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "owner", required = false) String owner,
            @RequestParam(value = "page", required = false) String page,
            @RequestParam(value = "page_size", required = false) String pageSize,
            @RequestParam(value = "sort_by", required = false) String sortBy,
            @RequestParam(value = "sort_dir", required = false) String sortDir) {
        UserPrincipal principal = UserContext.require();
        ReportQuery query = ReportQuery.of(preset, start, end, module, status, owner, page, pageSize, sortBy, sortDir);
        log.info("报表明细请求 用户={} 窗口={}~{} page={} page_size={} sort_by={} sort_dir={}",
                principal.username(), query.start(), query.end(), query.page(), query.pageSize(), query.sortBy(),
                query.ascending() ? "asc" : "desc");
        return service.detail(principal, query);
    }

    @GetMapping("/export")
    @RequiresPermission("report:read")
    public ResponseEntity<byte[]> export(
            @RequestParam(value = "preset", required = false) String preset,
            @RequestParam(value = "start", required = false) String start,
            @RequestParam(value = "end", required = false) String end,
            @RequestParam(value = "module", required = false) String module,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "owner", required = false) String owner,
            @RequestParam(value = "sort_by", required = false) String sortBy,
            @RequestParam(value = "sort_dir", required = false) String sortDir) {
        UserPrincipal principal = UserContext.require();
        ReportQuery query = ReportQuery.of(preset, start, end, module, status, owner, null, null, sortBy, sortDir);
        String csv = service.csv(principal, query);
        byte[] payload = ("\uFEFF" + csv).getBytes(StandardCharsets.UTF_8);
        String filename = "report_" + FILE_STAMP.format(LocalDateTime.now()) + ".csv";
        log.info("报表导出响应 用户={} 窗口={}~{} 字节={} 文件={}", principal.username(), query.start(), query.end(),
                payload.length, filename);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(payload);
    }
}
