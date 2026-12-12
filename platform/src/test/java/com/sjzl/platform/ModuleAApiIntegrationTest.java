package com.sjzl.platform;

import com.sjzl.platform.audit.entity.AuditLog;
import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.client.AlgoUnavailableException;
import com.sjzl.platform.ingest.IngestJobService;
import com.sjzl.platform.ingest.dto.IngestJobView;
import com.sjzl.platform.ingest.entity.FieldMappingDoc;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 模块 A 端到端集成测试：真实 Spring 上下文 + H2 + MyBatis-Plus，算法层用替身。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ModuleAApiIntegrationTest {

    @MockBean
    AlgoClient algoClient;

    @Autowired
    TestRestTemplate rest;

    @Test
    void ingestJobRoundTripPersistsAndAudits() {
        when(algoClient.ingest(any())).thenReturn(Map.of("result", Map.of(
                "job_ref", "ingest-it-1",
                "source_sys", "customs_declaration",
                "mode", "full",
                "total_rows", 3,
                "accepted_rows", 2,
                "rejected_rows", 1,
                "blocked", false,
                "mapping_version", "1",
                "mapping_signature", "sig-it",
                "errors", List.of(Map.of(
                        "source_sys", "customs_declaration",
                        "row_no", 2,
                        "line_no", 3,
                        "errors", List.of(Map.of("code", "USCC_INVALID", "field", "uscc")))))));

        ResponseEntity<IngestJobView> created = rest.postForEntity("/api/v1/ingest/jobs",
                jsonEntity(Map.of("source_sys", "customs_declaration", "content", "报关单号\nCUS1\n")),
                IngestJobView.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        IngestJobView view = created.getBody();
        assertThat(view).isNotNull();
        assertThat(view.status()).isEqualTo("PARTIAL");
        assertThat(view.errors()).hasSize(1);
        assertThat(view.errors().get(0).get("line_no")).isEqualTo(3);

        ResponseEntity<IngestJobView> fetched = rest.getForEntity("/api/v1/ingest/jobs/" + view.id(), IngestJobView.class);
        assertThat(fetched.getBody()).isNotNull();
        assertThat(fetched.getBody().mappingSignature()).isEqualTo("sig-it");

        AuditLog[] audit = rest.getForObject("/api/v1/audit?op=INGEST_RUN", AuditLog[].class);
        assertThat(audit).isNotEmpty();
        assertThat(audit[0].getTarget()).isEqualTo("source_sys=customs_declaration");
    }

    @Test
    void invalidRequestIsRejectedWithStructuredError() {
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/ingest/jobs",
                jsonEntity(Map.of("source_sys", "customs_declaration", "path", "/a.csv", "content", "a\n")),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) response.getBody().get("error")).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void unsupportedSourceIsRejected() {
        ResponseEntity<Map> response = rest.postForEntity("/api/v1/ingest/jobs",
                jsonEntity(Map.of("source_sys", "no_such_sys", "content", "a\n")),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) response.getBody().get("message")).contains("no_such_sys");
    }

    @Test
    void algoOutageReturns503AndJobIsMarkedFailed() {
        when(algoClient.ingest(any())).thenThrow(new AlgoUnavailableException("ingest", "connection refused"));

        ResponseEntity<Map> response = rest.postForEntity("/api/v1/ingest/jobs",
                jsonEntity(Map.of("source_sys", "tax_declaration", "content", "a\n")),
                Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat((String) response.getBody().get("error")).isEqualTo("ALGO_UNAVAILABLE");

        IngestJobView[] jobs = rest.getForObject("/api/v1/ingest/jobs?source_sys=tax_declaration", IngestJobView[].class);
        assertThat(jobs).isNotEmpty();
        assertThat(jobs[0].status()).isEqualTo("FAILED");
    }

    @Test
    void mappingSaveValidatesThroughAlgoThenPersistsVersions() {
        when(algoClient.validateMapping(any())).thenReturn(Map.of(
                "valid", true,
                "source_sys", "customs_declaration",
                "version", "1",
                "signature", "mapping-sig-1",
                "rules_count", 3,
                "problems", List.of()));

        Map<String, Object> mapping = Map.of(
                "source_sys", "customs_declaration",
                "version", "1",
                "natural_key", List.of("source_sys", "source_record_key"),
                "rules", List.of(Map.of("target", "source_record_key", "sources", List.of("报关单号"))));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<FieldMappingDoc> saved = rest.exchange("/api/v1/mappings/customs_declaration",
                org.springframework.http.HttpMethod.PUT, new HttpEntity<>(mapping, headers), FieldMappingDoc.class);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(saved.getBody().getSignature()).isEqualTo("mapping-sig-1");

        FieldMappingDoc latest = rest.getForObject("/api/v1/mappings/customs_declaration", FieldMappingDoc.class);
        assertThat(latest).isNotNull();
        assertThat(latest.getVersion()).isEqualTo("1");
    }

    @Test
    void invalidMappingIsRejectedBeforePersistence() {
        when(algoClient.validateMapping(any())).thenReturn(Map.of(
                "valid", false,
                "source_sys", "customs_declaration",
                "version", "1",
                "problems", List.of("缺少 source_sys")));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<Map> saved = rest.exchange("/api/v1/mappings/customs_declaration",
                org.springframework.http.HttpMethod.PUT,
                new HttpEntity<>(Map.of("source_sys", "customs_declaration", "version", "1"), headers), Map.class);

        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat((String) saved.getBody().get("message")).contains("映射配置非法");
    }

    @Test
    void healthEndpointReportsPlatformAndAlgoStatus() {
        when(algoClient.health()).thenReturn(Map.of("status", "ok"));

        Map<?, ?> payload = rest.getForObject("/api/v1/health", Map.class);

        assertThat(payload.get("status")).isEqualTo("ok");
        assertThat((List<?>) payload.get("checks")).hasSize(2);
    }

    @Test
    void qualityReportExposesSixDimensions() {
        Map<?, ?> report = rest.getForObject("/api/v1/a/quality-reports/501", Map.class);

        assertThat(report.get("status")).isEqualTo("通过");
        List<?> dimensions = (List<?>) report.get("dimensions");
        assertThat(dimensions).hasSize(6);
        List<String> names = dimensions.stream().map(item -> (String) ((Map<?, ?>) item).get("name")).toList();
        assertThat(names).containsExactly("completeness", "validity", "accuracy", "uniqueness", "consistency",
                "timeliness");
    }

    private HttpEntity<Map<String, Object>> jsonEntity(Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }
}