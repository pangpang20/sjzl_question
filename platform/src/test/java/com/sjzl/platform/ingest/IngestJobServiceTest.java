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
    void retryRecordsFailedJobAndAuditWhenAlgoUnavailable() {
        IngestJob previous = new IngestJob();
        previous.setId(11L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setMappingVersion("1");
        previous.setErrorsJson("[{\"row_no\":2,\"line_no\":3},{\"row_no\":5,\"line_no\":6}]");
        when(jobMapper.selectById(11L)).thenReturn(previous);
        when(algoClient.retry(any())).thenThrow(new AlgoUnavailableException("retry", "connection reset"));

        assertThatThrownBy(() -> service.retry(11L, null, "alice"))
                .isInstanceOf(AlgoUnavailableException.class);

        ArgumentCaptor<IngestJob> captor = ArgumentCaptor.forClass(IngestJob.class);
        verify(jobMapper).insert(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(captor.getValue().getBlockReason()).contains("connection reset");
        verify(auditService).record(eq("INGEST_RETRY_FAILED"), eq("alice"), anyString(), any(), any());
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
    void persistedErrorsStripBusinessValues() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-plain",
                "total_rows", 1,
                "accepted_rows", 0,
                "rejected_rows", 1,
                "blocked", false,
                "errors", List.of(Map.of(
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
        assertThat(captor.getValue().getErrorsJson()).doesNotContain("12345");
        assertThat(captor.getValue().getErrorsJson()).contains("USCC_INVALID");
        // 无盐确定性行哈希可被离线猜测/跨任务关联，不得随错误清单落库
        assertThat(captor.getValue().getErrorsJson()).doesNotContain("digest-1");
        assertThat(captor.getValue().getErrorsJson()).doesNotContain("raw_digest");
    }

    @Test
    void incrementalNoOpImportIsSucceeded() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-noop",
                "total_rows", 2,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "skipped_before_watermark_rows", 1,
                "skipped_unchanged_rows", 1,
                "blocked", false)));

        IngestJobView view = service.run(request("/data/customs.csv"), "alice");

        assertThat(view.status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void retrySkippingRequestedLinesIsPartial() {
        IngestJob previous = new IngestJob();
        previous.setId(21L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("incremental");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3},{\"line_no\":6}]");
        when(jobMapper.selectById(21L)).thenReturn(previous);
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-partial",
                "total_rows", 1,
                "accepted_rows", 1,
                "rejected_rows", 0,
                "skipped_not_retried_rows", 1,
                "blocked", false)));

        IngestJobView view = service.retry(21L, null, "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
    }

    @Test
    void retryCoveringFewerRowsThanRequestedIsPartial() {
        IngestJob previous = new IngestJob();
        previous.setId(22L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3},{\"line_no\":6}]");
        when(jobMapper.selectById(22L)).thenReturn(previous);
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-short",
                "total_rows", 1,
                "accepted_rows", 1,
                "rejected_rows", 0,
                "blocked", false)));

        IngestJobView view = service.retry(22L, null, "alice");

        assertThat(view.status()).isEqualTo("PARTIAL");
    }

    @Test
    void successfulRetryCoveringAllRequestedLinesIsSucceededDespiteSkippedOthers() {
        IngestJob previous = new IngestJob();
        previous.setId(24L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"line_no\":3}]");
        when(jobMapper.selectById(24L)).thenReturn(previous);
        when(algoClient.retry(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-ok",
                "total_rows", 1,
                "accepted_rows", 1,
                "rejected_rows", 0,
                "skipped_not_retried_rows", 2,
                "blocked", false)));

        IngestJobView view = service.retry(24L, null, "alice");

        assertThat(view.status()).isEqualTo("SUCCEEDED");
    }

    @Test
    void legacyJobWithTruncatedErrorSamplesRefusesSilentPartialRetry() {
        IngestJob previous = new IngestJob();
        previous.setId(23L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setRejectedRows(5);
        previous.setErrorsJson("[{\"line_no\":3},{\"line_no\":4}]");
        when(jobMapper.selectById(23L)).thenReturn(previous);

        assertThatThrownBy(() -> service.retry(23L, null, "alice"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("截断");
    }

    @Test
    void retryUsesFullFailedLineListBeyondErrorSamples() {
        IngestJob previous = new IngestJob();
        previous.setId(11L);
        previous.setSourceSys("customs_declaration");
        previous.setMode("full");
        previous.setSourceRef("/data/customs.csv");
        previous.setErrorsJson("[{\"row_no\":2,\"line_no\":3}]");
        previous.setFailedLineNosJson("[3,6,9]");
        when(jobMapper.selectById(11L)).thenReturn(previous);

        ArgumentCaptor<Map<String, Object>> bodyCaptor = ArgumentCaptor.forClass(Map.class);
        when(algoClient.retry(bodyCaptor.capture())).thenReturn(Map.of("result", Map.of(
                "job_ref", "retry-full",
                "total_rows", 3,
                "accepted_rows", 3,
                "rejected_rows", 0,
                "blocked", false,
                "mapping_version", "1")));

        service.retry(11L, null, "alice");

        assertThat(bodyCaptor.getValue().get("line_nos")).isEqualTo(List.of(3, 6, 9));
    }

    @Test
    void noAcceptedAndNoRejectedIsNotReportedAsSucceeded() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-skipped",
                "total_rows", 1,
                "accepted_rows", 0,
                "rejected_rows", 0,
                "blocked", false)));

        IngestJobView view = service.run(request("/data/customs.csv"), "alice");

        assertThat(view.status()).isNotEqualTo("SUCCEEDED");
    }
}