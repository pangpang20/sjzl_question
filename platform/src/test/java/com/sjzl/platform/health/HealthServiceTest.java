package com.sjzl.platform.health;

import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.client.AlgoUnavailableException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HealthServiceTest {

    @Test
    void reportsOkWhenAlgoIsReachable() {
        AlgoClient algoClient = mock(AlgoClient.class);
        when(algoClient.health()).thenReturn(Map.of("status", "ok", "service", "sjzl-algo"));
        HealthService service = new HealthService(algoClient);

        Map<String, Object> payload = service.check();

        assertThat(payload.get("status")).isEqualTo("ok");
        assertThat(payload.get("service")).isEqualTo("sjzl-platform");
        List<Map<String, Object>> checks = checks(payload);
        assertThat(checks).extracting(item -> item.get("name")).containsExactly("platform", "algo");
        assertThat(checks.get(1).get("status")).isEqualTo("up");
    }

    @Test
    void degradesInsteadOfFailingWhenAlgoIsDown() {
        AlgoClient algoClient = mock(AlgoClient.class);
        when(algoClient.health()).thenThrow(new AlgoUnavailableException("health", "connection refused"));
        HealthService service = new HealthService(algoClient);

        Map<String, Object> payload = service.check();

        assertThat(payload.get("status")).isEqualTo("degraded");
        List<Map<String, Object>> checks = checks(payload);
        assertThat(checks.get(1).get("status")).isEqualTo("down");
        assertThat(String.valueOf(checks.get(1).get("detail"))).contains("connection refused");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> checks(Map<String, Object> payload) {
        return (List<Map<String, Object>>) payload.get("checks");
    }
}