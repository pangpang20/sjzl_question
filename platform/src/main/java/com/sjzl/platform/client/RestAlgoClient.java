package com.sjzl.platform.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.Map;

/**
 * 基于 Spring RestClient 的算法层实现（超时可配，失败统一转 {@link AlgoUnavailableException}）。
 */
public class RestAlgoClient implements AlgoClient {

    private static final Logger log = LoggerFactory.getLogger(RestAlgoClient.class);

    private final RestClient client;

    public RestAlgoClient(RestClient algoRestClient) {
        this.client = algoRestClient;
    }

    @Override
    public Map<String, Object> ingest(Map<String, Object> body) {
        return post("/api/v1/ingest/run", body, "ingest");
    }

    @Override
    public Map<String, Object> retry(Map<String, Object> body) {
        return post("/api/v1/ingest/retry", body, "retry");
    }

    @Override
    public Map<String, Object> validateMapping(Map<String, Object> body) {
        return post("/api/v1/meta/mappings/validate", body, "validateMapping");
    }

    @Override
    public Map<String, Object> health() {
        try {
            Map<?, ?> payload = client.get().uri("/health").retrieve().body(Map.class);
            return payload == null ? Map.of() : castMap(payload);
        } catch (RestClientException exception) {
            throw new AlgoUnavailableException("health", exception.getMessage(), exception);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, Map<String, Object> body, String operation) {
        log.debug("调用算法层 {} body keys={}", path, body == null ? 0 : body.size());
        try {
            Map<?, ?> payload = client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(Map.class);
            return payload == null ? Map.of() : castMap(payload);
        } catch (RestClientException exception) {
            log.warn("调用算法层 {} 失败: {}", operation, exception.getMessage());
            throw new AlgoUnavailableException(operation, exception.getMessage(), exception);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> payload) {
        return (Map<String, Object>) payload;
    }
}