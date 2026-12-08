package com.sjzl.platform.ingest;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.client.AlgoUnavailableException;
import com.sjzl.platform.exception.NotFoundException;
import com.sjzl.platform.ingest.dto.IngestJobView;
import com.sjzl.platform.ingest.dto.IngestRunRequest;
import com.sjzl.platform.ingest.entity.IngestJob;
import com.sjzl.platform.ingest.mapper.IngestJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模块 A 编排服务（FR-A1）：校验请求 -> 调用算法层 -> 落任务记录 -> 写审计。
 *
 * <p>平台层不解析业务字段值，只处理计数、错误定位与签名，保证敏感明文不落平台库。</p>
 */
@Service
public class IngestJobService {

    private static final Logger log = LoggerFactory.getLogger(IngestJobService.class);

    /** 支持接入的数据源（与算法层契约保持一致）。 */
    public static final Set<String> SUPPORTED_SOURCES = Set.of(
            "customs_declaration",
            "import_declaration",
            "tax_declaration",
            "business_registration",
            "logistics",
            "forex");

    static final String INLINE_SOURCE = "<inline>";

    private final AlgoClient algoClient;
    private final IngestJobMapper jobMapper;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionOperations transactionOperations;

    public IngestJobService(AlgoClient algoClient,
                            IngestJobMapper jobMapper,
                            AuditService auditService,
                            ObjectMapper objectMapper,
                            TransactionOperations transactionOperations) {
        this.algoClient = algoClient;
        this.jobMapper = jobMapper;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.transactionOperations = transactionOperations;
    }

    // ------------------------------------------------------------------ #
    // 导入
    // ------------------------------------------------------------------ #
    public IngestJobView run(IngestRunRequest request, String operator) {
        requireSupportedSource(request.sourceSys());
        Map<String, Object> body = toBody(request);

        Map<String, Object> result;
        try {
            result = unwrap(algoClient.ingest(body));
        } catch (AlgoUnavailableException exception) {
            // 失败留痕必须在独立的提交路径上，否则随业务事务一起回滚，审计就丢了
            transactionOperations.executeWithoutResult(status -> {
                IngestJob failed = persistFailedJob(request, exception.getMessage());
                auditService.record("INGEST_RUN_FAILED", "system", "source_sys=" + request.sourceSys(), null,
                        failureDetail(failed, exception.getMessage()));
            });
            throw exception;
        }

        IngestRunRequest effective = request;
        return transactionOperations.execute(status -> {
            IngestJob job = persist(effective, result, sourceRefOf(effective), null);
            auditService.record("INGEST_RUN", operator, "source_sys=" + effective.sourceSys(), null, auditDetail(job));
            return view(job);
        });
    }

    // ------------------------------------------------------------------ #
    // 失败行重试
    // ------------------------------------------------------------------ #
    public IngestJobView retry(Long jobId, IngestRunRequest override, String operator) {
        IngestJob previous = requireJob(jobId);
        List<Integer> lineNos = failedLineNumbers(previous);
        if (lineNos.isEmpty()) {
            throw new IllegalArgumentException("导入任务 " + jobId + " 没有可重试的失败行");
        }

        IngestRunRequest source = override != null ? override
                : new IngestRunRequest(
                        previous.getSourceSys(),
                        previous.getMode(),
                        INLINE_SOURCE.equals(previous.getSourceRef()) ? null : previous.getSourceRef(),
                        null,
                        null,
                        null,
                        null,
                        previous.getMappingVersion(),
                        null,
                        Boolean.FALSE,
                        null);
        if (source.path() == null && source.content() == null) {
            throw new IllegalArgumentException("原始数据为内联内容，重试时需重新提供 content 或 path");
        }
        requireSupportedSource(source.sourceSys());

        Map<String, Object> body = toBody(source);
        body.put("line_nos", lineNos);

        Map<String, Object> result;
        try {
            result = unwrap(algoClient.retry(body));
        } catch (AlgoUnavailableException exception) {
            // 重试失败同样要落 FAILED 任务 + 审计（与 run() 同一条留痕路径），否则平台库与审计中无记录
            transactionOperations.executeWithoutResult(status -> {
                IngestJob failed = persistFailedJob(source, exception.getMessage());
                Map<String, Object> detail = failureDetail(failed, exception.getMessage());
                detail.put("retry_of_job_id", jobId);
                detail.put("retried_line_nos", lineNos);
                auditService.record("INGEST_RETRY_FAILED", operator, "source_sys=" + source.sourceSys(), null,
                        detail);
            });
            throw exception;
        }

        return transactionOperations.execute(status -> {
            IngestJob job = persist(source, result, source.path() != null ? source.path() : INLINE_SOURCE,
                    lineNos.size());
            Map<String, Object> detail = auditDetail(job);
            detail.put("retry_of_job_id", jobId);
            detail.put("retried_line_nos", lineNos);
            auditService.record("INGEST_RETRY", operator, "source_sys=" + source.sourceSys(), null, detail);
            return view(job);
        });
    }

    public IngestJobView get(Long jobId) {
        return view(requireJob(jobId));
    }

    // ------------------------------------------------------------------ #
    // 内部
    // ------------------------------------------------------------------ #
    private void requireSupportedSource(String sourceSys) {
        if (sourceSys == null || !SUPPORTED_SOURCES.contains(sourceSys)) {
            throw new IllegalArgumentException("不支持的数据源: " + sourceSys + "，可选: " + SUPPORTED_SOURCES);
        }
    }

    private IngestJob requireJob(Long jobId) {
        IngestJob job = jobMapper.selectById(jobId);
        if (job == null) {
            throw new NotFoundException("导入任务不存在: " + jobId);
        }
        return job;
    }

    private Map<String, Object> toBody(IngestRunRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source_sys", request.sourceSys());
        body.put("mode", request.resolvedMode());
        putIfPresent(body, "path", request.path());
        putIfPresent(body, "content", request.content());
        putIfPresent(body, "fmt", request.fmt());
        body.put("encoding", request.encoding() == null ? "utf-8-sig" : request.encoding());
        putIfPresent(body, "delimiter", request.delimiter());
        putIfPresent(body, "mapping_version", request.mappingVersion());
        putIfPresent(body, "since", request.since());
        body.put("strict", Boolean.TRUE.equals(request.strict()));
        putIfPresent(body, "max_error_samples", request.maxErrorSamples());
        return body;
    }

    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value != null) {
            target.put(key, value);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> unwrap(Map<String, Object> response) {
        Object result = response == null ? null : response.get("result");
        if (result instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return response == null ? Map.of() : response;
    }

    private IngestJob persist(IngestRunRequest request, Map<String, Object> result, String sourceRef,
                              Integer requestedRetryLines) {
        IngestJob job = new IngestJob();
        job.setJobRef(str(result.get("job_ref"), "algo-unknown"));
        job.setSourceSys(request.sourceSys());
        job.setMode(request.resolvedMode());
        job.setMappingVersion(str(result.get("mapping_version"), request.mappingVersion()));
        job.setMappingSignature(str(result.get("mapping_signature"), null));
        job.setTotalRows(number(result.get("total_rows")));
        job.setAcceptedRows(number(result.get("accepted_rows")));
        job.setRejectedRows(number(result.get("rejected_rows")));
        job.setBlocked(Boolean.TRUE.equals(result.get("blocked")));
        job.setBlockReason(str(result.get("block_reason"), null));
        List<Map<String, Object>> safeErrors = sanitizeErrors(result.get("errors"));
        job.setErrorsJson(writeJson(safeErrors));
        List<Integer> failedLineNos = lineNos(result.get("failed_line_nos"));
        if (failedLineNos.isEmpty()) {
            failedLineNos = lineNosFromErrors(safeErrors);
        }
        job.setFailedLineNosJson(writeJson(failedLineNos));
        job.setSourceRef(sourceRef);
        job.setStatus(resolveStatus(job, result, requestedRetryLines));
        job.setCreatedAt(LocalDateTime.now());
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.insert(job);
        log.info("导入任务落库 id={} jobRef={} source={} status={} accepted={} rejected={}",
                job.getId(), job.getJobRef(), job.getSourceSys(), job.getStatus(),
                job.getAcceptedRows(), job.getRejectedRows());
        return job;
    }

    /** 落 FAILED 任务行（run/retry 共用），审计由调用方在同一事务内补写。 */
    private IngestJob persistFailedJob(IngestRunRequest request, String message) {
        IngestJob job = new IngestJob();
        job.setJobRef("failed-" + request.sourceSys() + "-" + System.currentTimeMillis());
        job.setSourceSys(request.sourceSys());
        job.setMode(request.resolvedMode());
        job.setStatus("FAILED");
        job.setTotalRows(0);
        job.setAcceptedRows(0);
        job.setRejectedRows(0);
        job.setBlocked(true);
        job.setBlockReason(message);
        job.setErrorsJson("[]");
        job.setSourceRef(sourceRefOf(request));
        job.setCreatedAt(LocalDateTime.now());
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.insert(job);
        return job;
    }

    private Map<String, Object> failureDetail(IngestJob job, String message) {
        Map<String, Object> detail = auditDetail(job);
        detail.put("error", message);
        return detail;
    }

    private static String sourceRefOf(IngestRunRequest request) {
        return request.path() != null ? request.path() : INLINE_SOURCE;
    }

    private static String resolveStatus(IngestJob job, Map<String, Object> result, Integer requestedRetryLines) {
        Object status = result.get("status");
        if (status instanceof String text && !text.isBlank()) {
            return text;
        }
        if (Boolean.TRUE.equals(job.getBlocked())) {
            return "BLOCKED";
        }
        int rejected = job.getRejectedRows() == null ? 0 : job.getRejectedRows();
        int accepted = job.getAcceptedRows() == null ? 0 : job.getAcceptedRows();
        int total = job.getTotalRows() == null ? 0 : job.getTotalRows();
        int skippedUnchanged = number(result.get("skipped_unchanged_rows"));
        int skippedBeforeWatermark = number(result.get("skipped_before_watermark_rows"));
        if (rejected > 0) {
            return "PARTIAL";
        }
        if (requestedRetryLines != null) {
            // 重试必须覆盖全部请求行：接收+拒绝少于请求行数说明有行未被处理，属未完成。
            // skipped_not_retried_rows 统计源文件中未被选中重试的其他行，成功重试也必然 > 0，不能据此判失败。
            if (accepted + rejected < requestedRetryLines) {
                return "PARTIAL";
            }
            return "SUCCEEDED";
        }
        if (accepted == 0) {
            // 正常的增量空跑（不被水位/已存键过滤掉）是成功，不能误报 PARTIAL
            if (skippedUnchanged + skippedBeforeWatermark > 0) {
                return "SUCCEEDED";
            }
            if (total > 0) {
                // 有行却既未接收也未跳过：无法用跳过计数解释，保守判 PARTIAL
                return "PARTIAL";
            }
        }
        return "SUCCEEDED";
    }

    private Map<String, Object> auditDetail(IngestJob job) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("job_ref", job.getJobRef());
        detail.put("source_sys", job.getSourceSys());
        detail.put("mode", job.getMode());
        detail.put("status", job.getStatus());
        detail.put("mapping_version", job.getMappingVersion());
        detail.put("mapping_signature", job.getMappingSignature());
        detail.put("total_rows", job.getTotalRows());
        detail.put("accepted_rows", job.getAcceptedRows());
        detail.put("rejected_rows", job.getRejectedRows());
        detail.put("blocked", job.getBlocked());
        return detail;
    }

    private List<Integer> failedLineNumbers(IngestJob job) {
        List<Integer> stored = lineNosFromJson(job.getFailedLineNosJson());
        if (!stored.isEmpty()) {
            return stored;
        }
        List<Integer> sampled = lineNosFromErrors(readErrors(job.getErrorsJson()));
        int rejected = job.getRejectedRows() == null ? 0 : job.getRejectedRows();
        if (rejected > sampled.size()) {
            // 历史任务只有被 max_error_samples 截断的样本：静默按样本重试会漏掉失败行，
            // 信息已丢失无法回填，只能拒绝并提示重新导入
            throw new IllegalArgumentException("导入任务 " + job.getId()
                    + " 的失败行清单在历史版本中被截断（可定位 " + sampled.size()
                    + " 行 / 实际失败 " + rejected + " 行），无法安全重试全部失败行，请对该源重新执行导入");
        }
        return sampled;
    }

    private static List<Integer> lineNosFromErrors(List<Map<String, Object>> errors) {
        List<Integer> lineNos = new ArrayList<>();
        for (Map<String, Object> error : errors) {
            Object lineNo = error.get("line_no");
            if (lineNo instanceof Number number) {
                lineNos.add(number.intValue());
            }
        }
        return lineNos;
    }

    private static List<Integer> lineNos(Object value) {
        List<Integer> lineNos = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Number number) {
                    lineNos.add(number.intValue());
                }
            }
        }
        return lineNos;
    }

    private List<Integer> lineNosFromJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Integer>>() {
            });
        } catch (JsonProcessingException exception) {
            log.warn("失败行号解析失败，按空处理", exception);
            return List.of();
        }
    }

    /**
     * 落库前按白名单重建错误清单：只保留定位信息（行号/字段/错误码/摘要），
     * 丢弃任何可能夹带业务明文的自由文本，形成平台库的第二道隐私防线。
     */
    private static List<Map<String, Object>> sanitizeErrors(Object value) {
        List<Map<String, Object>> safe = new ArrayList<>();
        if (!(value instanceof List<?> list)) {
            return safe;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> rawRow)) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            copyAllowed(row, rawRow, "source_sys");
            copyAllowed(row, rawRow, "row_no");
            copyAllowed(row, rawRow, "line_no");
            // raw_digest 是无盐确定性哈希：可跨任务关联同一行、可离线猜低熵行值，不随错误落库
            if (rawRow.get("errors") instanceof List<?> rawErrors) {
                List<Map<String, Object>> safeErrors = new ArrayList<>();
                for (Object rawError : rawErrors) {
                    if (!(rawError instanceof Map<?, ?> detail)) {
                        continue;
                    }
                    Map<String, Object> safeDetail = new LinkedHashMap<>();
                    copyAllowed(safeDetail, detail, "code");
                    copyAllowed(safeDetail, detail, "field");
                    copyAllowed(safeDetail, detail, "source_field");
                    safeErrors.add(safeDetail);
                }
                row.put("errors", safeErrors);
            }
            safe.add(row);
        }
        return safe;
    }

    private static void copyAllowed(Map<String, Object> target, Map<?, ?> source, String key) {
        Object value = source.get(key);
        if (value != null) {
            target.put(key, value);
        }
    }

    private IngestJobView view(IngestJob job) {
        return new IngestJobView(
                job.getId(),
                job.getJobRef(),
                job.getSourceSys(),
                job.getMode(),
                job.getStatus(),
                job.getMappingVersion(),
                job.getMappingSignature(),
                job.getTotalRows(),
                job.getAcceptedRows(),
                job.getRejectedRows(),
                job.getBlocked(),
                job.getBlockReason(),
                readErrors(job.getErrorsJson()),
                job.getCreatedAt(),
                job.getFinishedAt());
    }

    private List<Map<String, Object>> readErrors(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (JsonProcessingException exception) {
            log.warn("错误清单解析失败，按空处理", exception);
            return List.of();
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            log.warn("错误清单序列化失败", exception);
            return "[]";
        }
    }

    private static Integer number(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static String str(Object value, String fallback) {
        return value instanceof String text && !text.isBlank() ? text : fallback;
    }

    /** 供管理端查询最近导入任务（工作台首版列表）。 */
    public List<IngestJobView> recent(String sourceSys, int limit) {
        LambdaQueryWrapper<IngestJob> wrapper = new LambdaQueryWrapper<>();
        if (sourceSys != null && !sourceSys.isBlank()) {
            wrapper.eq(IngestJob::getSourceSys, sourceSys);
        }
        wrapper.orderByDesc(IngestJob::getId).last("limit " + Math.max(1, Math.min(limit, 200)));
        return jobMapper.selectList(wrapper).stream().map(this::view).toList();
    }
}