package com.sjzl.platform.demo;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 算法层演示接口客户端（价格分位数、三流比对、候选对）。
 *
 * <p>演示版允许降级：算法层不可用时返回 empty，由平台层用同口径确定性实现兜底，
 * 保证 P0 主线不依赖算法层进程存活。</p>
 */
@Component
public class AlgoDemoClient {

    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final Duration requestTimeout;

    public AlgoDemoClient(@Value("${sjzl.algo.base-url:http://localhost:8080}") String baseUrl,
                          ObjectMapper objectMapper,
                          @Value("${sjzl.algo.read-timeout-ms:120000}") long readTimeoutMs) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.objectMapper = objectMapper;
        this.requestTimeout = Duration.ofMillis(Math.min(readTimeoutMs, 2000));
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(800)).build();
    }

    public Optional<Map<String, Object>> threeFlow(BigDecimal customs, BigDecimal forex, BigDecimal refund) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customs_value", customs == null ? null : customs.toPlainString());
        body.put("forex_value", forex == null ? null : forex.toPlainString());
        body.put("refund_value", refund == null ? null : refund.toPlainString());
        return post("/api/v1/demo/three-flow", body);
    }

    public Optional<Map<String, Object>> priceQuantile(String hsCode, List<BigDecimal> prices) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("hs_code", hsCode);
        body.put("prices", prices.stream().map(BigDecimal::toPlainString).toList());
        return post("/api/v1/demo/price-quantile", body);
    }

    public Optional<List<Map<String, Object>>> candidatePairs(List<String> left, List<String> right) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("left", left);
        body.put("right", right);
        Optional<Map<String, Object>> response = post("/api/v1/demo/candidate-pairs", body);
        if (response.isEmpty()) {
            return Optional.empty();
        }
        Object pairs = response.get().get("pairs");
        if (!(pairs instanceof List<?> list)) {
            return Optional.empty();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                Map<String, Object> typed = new LinkedHashMap<>();
                map.forEach((key, value) -> typed.put(String.valueOf(key), value));
                result.add(typed);
            }
        }
        return Optional.of(result);
    }

    private Optional<Map<String, Object>> post(String path, Map<String, Object> body) {
        try {
            String payload = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(requestTimeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                return Optional.empty();
            }
            return Optional.ofNullable(objectMapper.readValue(response.body(),
                    new TypeReference<Map<String, Object>>() {
                    }));
        } catch (Exception exception) {
            return Optional.empty();
        }
    }
}