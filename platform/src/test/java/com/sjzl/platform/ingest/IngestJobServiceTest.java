package com.sjzl.platform.ingest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.audit.AuditService;
import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.client.AlgoUnavailableException;
import com.sjzl.platform.ingest.dto.IngestJobView;
import com.sjzl.platform.ingest.dto.IngestRunRequest;
import com.sjzl.platform.ingest.entity.IngestJob;
import com.sjzl.platform.ingest.mapper.IngestJobMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IngestJobServiceTest {

    private AlgoClient algoClient;
    private IngestJobMapper jobMapper;
    private AuditService auditService;
    private IngestJobService service;

    @BeforeEach
    void setUp() {
        algoClient = mock(AlgoClient.class);
        jobMapper = mock(IngestJobMapper.class);
        auditService = mock(AuditService.class);
        service = new IngestJobService(
                algoClient, jobMapper, auditService, new ObjectMapper(), TransactionOperations.withoutTransaction());
    }

    private static IngestRunRequest request(String path) {
        return new IngestRunRequest("customs_declaration", "full", path, null, null, null, null, null, null, false, null);
    }

    private static IngestRunRequest forSource(String sourceSys) {
        return new IngestRunRequest(sourceSys, "full", "/data/customs.csv", null, null, null, null, null, null, false, null);
    }

    @Test
    void runPersistsJobCountsAndAuditTrail() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-abc",
                "source_sys", "customs_declaration",
                "mode", "full",
                "total_rows", 3,
                "accepted_rows", 2,
                "rejected_rows", 1,
                "blocked", false,
                "mapping_version", "1",
                "mapping_signature", "sig-1",
                "errors", List.of(Map.of("row_no", 2, "line_no", 3, "errors", List.of(Map.of("field", "uscc")))))));

        IngestJobView view = service.run(request("/data/customs.csv"), "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
        assertThat(view.acceptedRows()).isEqualTo(2);
        assertThat(view.rejectedRows()).isEqualTo(1);
        assertThat(view.errors()).hasSize(1);
        assertThat(view.errors().get(0).get("line_no")).isEqualTo(3);
        assertThat(view.jobRef()).isEqualTo("ingest-abc");

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(jobMapper).insert(captor.capture());
        assertThat(captor.getValue().getMappingSignature()).isEqualTo("sig-1");
        assertThat(captor.getValue().getSourceRef()).isEqualTo("/data/customs.csv");

        verify(auditService).record(eq("INGEST_RUN"), eq("alice"), anyString(), any(), any());
    }

    @Test
    void runRejectsUnsupportedSourceBeforeCallingAlgo() {
        assertThatThrownBy(() -> service.run(forSource("unknown_sys"), "alice"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持的数据源");
    }

    @Test
    void runRecordsFailedJobAndRethrowsWhenAlgoUnavailable() {
        when(algoClient.ingest(any())).thenThrow(new AlgoUnavailableException("ingest", "connection refused"));

        assertThatThrownBy(() -> service.run(request("/data/customs.csv"), "alice"))
                .isInstanceOf(AlgoUnavailableException.class);

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(jobMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(captor.getValue().getBlockReason()).contains("connection refused");
        verify(auditService).record(eq("INGEST_RUN_FAILED"), eq("system"), anyString(), any(), any());
    }

    @Test
    void blockedBatchIsMarkedBlocked() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-blocked",
                "total_rows", 0,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "blocked", true,
                "block_reason", "读取失败(第 2 行): 列数不一致")));

        IngestJobView view = service.run(request("/data/customs.csv"), "alice");

        assertThat(view.status()).isEqualTo("BLOCKED");
        assertThat(view.blockReason()).contains("第 2 行");
    }

    @Test
    void retrySendsFailedPhysicalLinesToAlgo() {
        IngestJob previous = new IngestJob();
        previous.setId(7L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setMappingVersion("1");
        previous.setErrorsJson("[{\"row_no\":2,\"line_no\":3},{\"row_no\":5,\"line_no\":6}]");
        when(jobMapper.selectById(7L)).thenReturn(previous);

        ArgumentCaptor<Map<String, Object>> bodyCaptor = ArgumentCaptor.forClass(Map.class);
        when(algoClient.retry(bodyCaptor.capture())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-xyz",
                "total_rows", 2,
                "accepted_rows", 2,
                "rejected_rows", 0,
                "blocked", false,
                "mapping_version", "1")));

        IngestJobView view = service.retry(7L, null, "alice");

        assertThat(bodyCaptor.getValue().get("line_nos")).isEqualTo(List.of(3, 6));
        assertThat(bodyCaptor.getValue().get("path")).isEqualTo("/data/customs.csv");
        assertThat(view.status()).isEqualTo("SUCCEEDED");
        verify(auditService).record(eq("INGEST_RETRY"), eq("alice"), anyString(), any(), any());
    }

    @Test
    void retryWithoutFailedRowsIsRejected() {
        IngestJob previous = new IngestJob();
        previous.setId(8L);
        previous.setSourceSys("customs_declaration");
        previous.setErrorsJson("[]");
        when(jobMapper.selectById(8L)).thenReturn(previous);

        assertThatThrownBy(() -> service.retry(8L, null, "alice"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("没有可重试的失败行");
    }

    @Test
    void retryOfInlineSourceRequiresContentResupply() {
        IngestJob previous = new IngestJob();
        previous.setId(9L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef(IngestJobService.INLINE_SOURCE);
        previous.setErrorsJson("[{\"line_no\":3}]");
        when(jobMapper.selectById(9L)).thenReturn(previous);

        assertThatThrownBy(() -> service.retry(9L, null, "alice"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("内联内容");
    }

    @Test
    void missingJobRaisesNotFound() {
        when(jobMapper.selectById(404L)).thenReturn(null);

        assertThatThrownBy(() -> service.get(404L)).hasMessageContaining("导入任务不存在");
    }

    @Test
    void runScrubsPlaintextFromErrorsAndPersistsAllFailedLines() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-pii",
                "source_sys", "customs_declaration",
                "total_rows", 5,
                "accepted_rows", 2,
                "rejected_rows", 3,
                "blocked", false,
                "errors_truncated", true,
                "failed_line_nos", List.of(3, 6, 9),
                "failed_line_digests", Map.of("3", "digest-1", "6", "digest-2", "9", "digest-3"),
                "errors", List.of(Map.of(
                        "source_sys", "customs_declaration",
                        "row_no", 2,
                        "line_no", 3,
                        "raw_digest", "digest-1",
                        "errors", List.of(Map.of(
                                "code", "USCC_INVALID",
                                "field", "uscc",
                                "message", "统一社会信用代码非法: 12345")))))));

        service.run(request("/data/customs.csv"), "alice");

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(jobMapper).insert(captor.capture());
        IngestJob job = captor.getValue();
        // 业务明文「12345」及原始 message 不得落入 errors_json
        assertThat(job.getErrorsJson()).doesNotContain("12345").doesNotContain("message");
        assertThat(job.getErrorsJson()).contains("USCC_INVALID").contains("digest-1");
        // 超过采样上限的失败行号仍完整保留，供按行重试
        assertThat(job.getFailedLineNosJson()).isEqualTo("[3,6,9]");
        // 全量失败行指纹落库：供后续重试校验源行未被改写（不受 errors 采样上限影响）
        assertThat(job.getFailedLineDigestsJson())
                .contains("\"3\":\"digest-1\"")
                .contains("\"9\":\"digest-3\"");
        assertThat(job.getErrorsTruncated()).isTrue();
    }

    @Test
    void getScrubsPlaintextFromLegacyErrorsJsonOnRead() {
        // 模拟写时脱敏上线前落库的存量任务：errors_json 仍携带业务明文 message 与字段值
        IngestJob legacy = new IngestJob();
        legacy.setId(21L);
        legacy.setSourceSys("customs_declaration");
        legacy.setStatus("PARTIAL");
        legacy.setErrorsJson("""
                [{"source_sys":"customs_declaration","row_no":2,"line_no":3,"raw_digest":"digest-1",
                  "errors":[{"code":"USCC_INVALID","field":"uscc","message":"统一社会信用代码非法: 12345"}]}]
                """);
        when(jobMapper.selectById(21L)).thenReturn(legacy);

        IngestJobView view = service.get(21L);

        assertThat(view.errors()).hasSize(1);
        assertThat(view.errors().get(0).get("line_no")).isEqualTo(3);
        assertThat(view.errors().get(0).get("raw_digest")).isEqualTo("digest-1");
        String rendered = view.errors().toString();
        // 存量明文不得经读取路径回显；仅保留错误码/字段/行号/摘要
        assertThat(rendered).doesNotContain("12345").doesNotContain("message").doesNotContain("统一社会信用代码");
        assertThat(rendered).contains("USCC_INVALID").contains("uscc");
    }

    @Test
    void retryFailureIsPersistedAndAudited() {
        IngestJob previous = new IngestJob();
        previous.setId(11L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3}]");
        when(jobMapper.selectById(11L)).thenReturn(previous);
        when(algoClient.retry(any())).thenThrow(new AlgoUnavailableException("retry", "connection refused"));

        assertThatThrownBy(() -> service.retry(11L, null, "alice"))
                .isInstanceOf(AlgoUnavailableException.class);

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(jobMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("FAILED");
        verify(auditService).record(eq("INGEST_RETRY_FAILED"), eq("system"), anyString(), any(), any());
    }

    @Test
    void zeroAcceptedWithoutSkipEvidenceIsPartial() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-noop",
                "total_rows", 1,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "blocked", false)));

        IngestJobView view = service.run(request("/data/customs.csv"), "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
    }

    @Test
    void fullySkippedIncrementalRunIsReportedSuccess() {
        // 增量全部被水印/去重正常跳过 = 无操作的成功，不得误判 PARTIAL
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-skip",
                "mode", "incremental",
                "total_rows", 2,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "skipped_before_watermark_rows", 1,
                "skipped_unchanged_rows", 1,
                "blocked", false)));

        IngestJobView view = service.run(
                new IngestRunRequest("customs_declaration", "incremental", "/data/customs.csv",
                        null, null, null, null, null, null, false, null),
                "alice");

        assertThat(view.status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void retryThatMatchesNoRequestedLineIsFailed() {
        IngestJob previous = new IngestJob();
        previous.setId(12L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3}]");
        when(jobMapper.selectById(12L)).thenReturn(previous);
        // 源文件已变更：请求的物理行不存在，算法层一条也没处理到
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-miss",
                "total_rows", 0,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "skipped_not_retried_rows", 4,
                "blocked", false)));

        IngestJobView view = service.retry(12L, null, "alice");

        assertThat(view.status()).isEqualTo("FAILED");
        assertThat(view.blockReason()).contains("重试未命中任何请求的失败行");
    }

    @Test
    void retrySendsExpectedDigestsForRequestedFailedLines() {
        IngestJob previous = new IngestJob();
        previous.setId(15L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setFailedLineNosJson("[3,6,9]");
        previous.setFailedLineDigestsJson("{\"3\":\"digest-3\",\"6\":\"digest-6\",\"9\":\"digest-9\"}");
        when(jobMapper.selectById(15L)).thenReturn(previous);

        ArgumentCaptor<Map<String, Object>> bodyCaptor = ArgumentCaptor.forClass(Map.class);
        when(algoClient.retry(bodyCaptor.capture())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-digest",
                "total_rows", 2,
                "accepted_rows", 2,
                "rejected_rows", 0,
                "blocked", false)));

        service.retry(15L, null, "alice");

        // 源行指纹随请求下发：算法层据此拒绝「同一物理行内容已改写」的导入
        assertThat(bodyCaptor.getValue().get("expected_digests"))
                .isEqualTo(Map.of("3", "digest-3", "6", "digest-6"));
    }

    @Test
    void repeatedRetryOfAlreadyImportedLineIsSuccessNotPartial() {
        IngestJob previous = new IngestJob();
        previous.setId(16L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setFailedLineNosJson("[3]");
        previous.setFailedLineDigestsJson("{\"3\":\"digest-3\"}");
        when(jobMapper.selectById(16L)).thenReturn(previous);
        // 该行此前已被一次重试成功导入：本次按幂等跳过，不重复输出记录
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-idempotent",
                "total_rows", 1,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "skipped_unchanged_rows", 1,
                "blocked", false)));

        IngestJobView view = service.retry(16L, null, "alice");

        assertThat(view.status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void retryThatOnlyHitsSomeRequestedLinesIsPartial() {
        IngestJob previous = new IngestJob();
        previous.setId(13L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3},{\"line_no\":6},{\"line_no\":9}]");
        when(jobMapper.selectById(13L)).thenReturn(previous);
        // 源文件已变更：请求 3 行，实际只命中 1 行，其余失败行被静默丢弃 → 必须报 PARTIAL
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-partial",
                "total_rows", 1,
                "accepted_rows", 1,
                "rejected_rows", 0,
                "blocked", false)));

        IngestJobView view = service.retry(13L, null, "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
        assertThat(view.blockReason()).contains("重试仅成功处理");
        assertThat(view.blockReason()).contains("1/3");
    }

    @Test
    void retryThatAcceptsFewerThanRequestedLinesIsPartial() {
        IngestJob previous = new IngestJob();
        previous.setId(14L);
        previous.setSourceSys("customs_declaration");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3},{\"line_no\":6},{\"line_no\":9}]");
        when(jobMapper.selectById(14L)).thenReturn(previous);
        // 请求 3 行，total 虽为 3 但仅接受 2 行，且无 rejected 记账 → 静默丢弃 1 行，必须 PARTIAL
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-partial-accepted",
                "total_rows", 3,
                "accepted_rows", 2,
                "rejected_rows", 0,
                "blocked", false)));

        IngestJobView view = service.retry(14L, null, "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
        assertThat(view.blockReason()).contains("重试仅成功处理");
    }
}
