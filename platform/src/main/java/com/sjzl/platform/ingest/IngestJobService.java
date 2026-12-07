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
            transactionOperations.executeWithoutResult(status -> persistFailure(request, "INGEST_RUN_FAILED", exception.getMessage()));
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
        Map<String, String> expectedDigests = failedLineDigests(previous, lineNos);
        if (!expectedDigests.isEmpty()) {
            // 原始失败行的内容指纹：算法层据此校验源行未被改写，防止按行号导入无关记录
            body.put("expected_digests", expectedDigests);
        }

        Map<String, Object> result;
        try {
            result = unwrap(algoClient.retry(body));
        } catch (AlgoUnavailableException exception) {
            // 重试失败同样必须在独立事务留痕，与 run 路径保持一致
            transactionOperations.executeWithoutResult(status -> persistFailure(source, "INGEST_RETRY_FAILED", exception.getMessage()));
            throw exception;
        }

        return transactionOperations.execute(status -> {
            IngestJob job = persist(source, result, source.path() != null ? source.path() : INLINE_SOURCE, lineNos.size());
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

    private IngestJob persist(IngestRunRequest request, Map<String, Object> result, String sourceRef, Integer requestedLines) {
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
        job.setErrorsJson(sanitizeErrorsJson(result.get("errors")));
        job.setErrorsTruncated(Boolean.TRUE.equals(result.get("errors_truncated")));
        job.setFailedLineNosJson(writeFailedLineNos(result.get("failed_line_nos"), result.get("errors")));
        job.setFailedLineDigestsJson(writeFailedLineDigests(result.get("failed_line_digests"), result.get("errors")));
        job.setSourceRef(sourceRef);
        String status = resolveStatus(job, result, requestedLines);
        job.setStatus(status);
        if (requestedLines != null && job.getBlockReason() == null) {
            if ("FAILED".equals(status)) {
                // 重试请求的物理行在源文件中不存在（源已变更）→ 一条也没处理到，必须留痕
                job.setBlockReason("重试未命中任何请求的失败行：源文件中不存在对应物理行");
            } else if ("PARTIAL".equals(status)) {
                int accepted = job.getAcceptedRows() == null ? 0 : job.getAcceptedRows();
                job.setBlockReason("重试仅成功处理 " + accepted + "/" + requestedLines
                        + " 请求的失败行，其余行未成功处理（源变更未命中或被拒绝）");
            }
        }
        job.setCreatedAt(LocalDateTime.now());
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.insert(job);
        log.info("导入任务落库 id={} jobRef={} source={} status={} accepted={} rejected={}",
                job.getId(), job.getJobRef(), job.getSourceSys(), job.getStatus(),
                job.getAcceptedRows(), job.getRejectedRows());
        return job;
    }

    private void persistFailure(IngestRunRequest request, String auditOp, String message) {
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
        job.setErrorsTruncated(Boolean.FALSE);
        job.setFailedLineNosJson("[]");
        job.setFailedLineDigestsJson("{}");
        job.setSourceRef(sourceRefOf(request));
        job.setCreatedAt(LocalDateTime.now());
        job.setFinishedAt(LocalDateTime.now());
        jobMapper.insert(job);
        Map<String, Object> detail = auditDetail(job);
        detail.put("error", message);
        auditService.record(auditOp, "system", "source_sys=" + request.sourceSys(), null, detail);
    }

    private static String sourceRefOf(IngestRunRequest request) {
        return request.path() != null ? request.path() : INLINE_SOURCE;
    }

    /**
     * 任务状态推断。
     *
     * <p>{@code requestedLines} 非空表示本次为失败行重试：重试必须至少真正处理到一条请求行，
     * 否则（源文件已变更、物理行不存在）不能报成功。</p>
     *
     * <p>普通运行中「既无 accepted 又无 rejected，但 total&gt;0」有两种可能：增量水印/去重把
     * 整批行正常跳过（无操作的成功），或行被莫名丢弃（异常，按 PARTIAL 暴露）。用算法层
     * 的跳过计数区分两者，避免把正常增量误判为部分失败。</p>
     */
    private static String resolveStatus(IngestJob job, Map<String, Object> result, Integer requestedLines) {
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
        if (rejected > 0) {
            return "PARTIAL";
        }
        if (requestedLines != null) {
            // 重试请求的失败行一条都没落地（total=0 表示源文件里没有这些物理行）
            if (total <= 0) {
                return "FAILED";
            }
            // 部分命中：请求的失败行没有被全部处理（源变更导致部分物理行缺失或摘要不匹配，或行被静默丢弃），
            // 必须报 PARTIAL 留痕，否则其余失败行会被静默遗忘
            if (total < requestedLines) {
                return "PARTIAL";
            }
            // 已处理 = 本次接受 + 此前已导入而被幂等跳过（重复/重叠重试的无操作成功，不是失败）
            int alreadyProcessed = number(result.get("skipped_unchanged_rows"))
                    + number(result.get("skipped_stale_version_rows"));
            if (accepted + alreadyProcessed >= requestedLines) {
                return "SUCCEEDED";
            }
            return "PARTIAL";
        }
        if (total > 0 && accepted == 0) {
            int skipped = number(result.get("skipped_unchanged_rows"))
                    + number(result.get("skipped_before_watermark_rows"))
                    + number(result.get("skipped_stale_version_rows"));
            // 全部行都被增量水印/去重正常跳过 = 无操作的成功；否则视为静默丢行
            return skipped >= total ? "SUCCEEDED" : "PARTIAL";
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
        List<Integer> full = parseIntList(job.getFailedLineNosJson());
        if (!full.isEmpty()) {
            return full;
        }
        // 兼容历史任务：仅有采样错误清单，仍按行重试采样行
        List<Integer> lineNos = new ArrayList<>();
        for (Map<String, Object> error : readErrors(job.getErrorsJson())) {
            Object lineNo = error.get("line_no");
            if (lineNo instanceof Number number) {
                lineNos.add(number.intValue());
            }
        }
        return lineNos;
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
                sanitizeErrorsOnRead(job.getErrorsJson()),
                job.getErrorsTruncated(),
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

    /**
     * 读取时再脱敏（对存量/legacy 记录兜底）：历史任务落库的 {@code errors_json} 可能早于写时脱敏，
     * 仍携带业务明文字段值。此处按白名单重建后再对外回显，确保即便迁移未回填也不泄露明文。
     */
    private List<Map<String, Object>> sanitizeErrorsOnRead(String json) {
        List<Map<String, Object>> raw = readErrors(json);
        if (raw.isEmpty()) {
            return raw;
        }
        return readErrors(sanitizeErrorsJson(raw));
    }

    private List<Integer> parseIntList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<Integer>>() {
            });
        } catch (JsonProcessingException exception) {
            log.warn("失败行号清单解析失败，按空处理", exception);
            return List.of();
        }
    }

    /**
     * 全部失败行号：优先取算法层 ``failed_line_nos``；缺失时从采样错误清单回退。
     * 保证超过采样上限的失败行仍可被按行重试覆盖。
     */
    private String writeFailedLineNos(Object full, Object samples) {
        List<Integer> lineNos = new ArrayList<>();
        if (full instanceof List<?> list) {
            for (Object value : list) {
                if (value instanceof Number number) {
                    lineNos.add(number.intValue());
                }
            }
        }
        if (lineNos.isEmpty() && samples instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> row && row.get("line_no") instanceof Number number) {
                    lineNos.add(number.intValue());
                }
            }
        }
        return writeJson(lineNos);
    }

    /**
     * 全部失败行的内容指纹：优先取算法层 ``failed_line_digests``；缺失时从采样错误清单回退。
     *
     * <p>重试时据此校验「同一物理行仍是原始失败行」，源文件被改写则拒绝导入，避免按行号
     * 导入无关记录并污染增量状态。</p>
     */
    private String writeFailedLineDigests(Object full, Object samples) {
        Map<String, String> digests = new LinkedHashMap<>();
        if (full instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() instanceof String text && !text.isBlank()) {
                    digests.put(String.valueOf(entry.getKey()), text);
                }
            }
        }
        if (digests.isEmpty() && samples instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> row
                        && row.get("line_no") instanceof Number lineNo
                        && row.get("raw_digest") instanceof String digest
                        && !digest.isBlank()) {
                    digests.put(String.valueOf(lineNo.intValue()), digest);
                }
            }
        }
        return writeJson(digests);
    }

    /** 从历史任务中取本次请求行的内容指纹（优先全量字段，缺失时用采样错误清单兜底）。 */
    private Map<String, String> failedLineDigests(IngestJob job, List<Integer> lineNos) {
        Map<String, String> stored = parseDigestMap(job.getFailedLineDigestsJson());
        if (stored.isEmpty()) {
            for (Map<String, Object> error : readErrors(job.getErrorsJson())) {
                Object lineNo = error.get("line_no");
                Object digest = error.get("raw_digest");
                if (lineNo instanceof Number number && digest instanceof String text && !text.isBlank()) {
                    stored.put(String.valueOf(number.intValue()), text);
                }
            }
        }
        Map<String, String> selected = new LinkedHashMap<>();
        for (Integer lineNo : lineNos) {
            String digest = stored.get(String.valueOf(lineNo));
            if (digest != null) {
                selected.put(String.valueOf(lineNo), digest);
            }
        }
        return selected;
    }

    private Map<String, String> parseDigestMap(String json) {
        Map<String, String> digests = new LinkedHashMap<>();
        if (json == null || json.isBlank()) {
            return digests;
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(json, new TypeReference<Map<String, String>>() {
            });
            if (parsed != null) {
                digests.putAll(parsed);
            }
        } catch (JsonProcessingException exception) {
            log.warn("失败行摘要清单解析失败，按空处理", exception);
        }
        return digests;
    }

    /**
     * 清除错误清单中的业务明文字段值：仅保留行号、字段名、错误码与摘要指纹。
     * 平台层落库前再做一次脱敏（belt-and-suspenders），即使算法层遗漏也不落明文。
     */
    private String sanitizeErrorsJson(Object rawErrors) {
        if (!(rawErrors instanceof List<?> list)) {
            return "[]";
        }
        List<Map<String, Object>> sanitized = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> row)) {
                continue;
            }
            Map<String, Object> clean = new LinkedHashMap<>();
            copyIfPresent(row, clean, "source_sys");
            copyIfPresent(row, clean, "row_no");
            copyIfPresent(row, clean, "line_no");
            copyIfPresent(row, clean, "raw_digest");
            if (row.get("errors") instanceof List<?> fieldErrors) {
                List<Map<String, Object>> cleanFields = new ArrayList<>();
                for (Object field : fieldErrors) {
                    if (!(field instanceof Map<?, ?> fieldMap)) {
                        continue;
                    }
                    Map<String, Object> cleanField = new LinkedHashMap<>();
                    copyIfPresent(fieldMap, cleanField, "code");
                    copyIfPresent(fieldMap, cleanField, "field");
                    copyIfPresent(fieldMap, cleanField, "source_field");
                    cleanFields.add(cleanField);
                }
                clean.put("errors", cleanFields);
            }
            sanitized.add(clean);
        }
        return writeJson(sanitized);
    }

    private static void copyIfPresent(Map<?, ?> source, Map<String, Object> target, String key) {
        Object value = source.get(key);
        if (value != null) {
            target.put(key, value);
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