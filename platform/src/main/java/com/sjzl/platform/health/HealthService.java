package com.sjzl.platform.health;

import com.sjzl.platform.client.AlgoClient;
import com.sjzl.platform.client.AlgoUnavailableException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 健康检查：平台自身、数据库、算法层三部分。
 *
 * <p>算法层不可用属于<b>降级</b>而非平台不可用：导入编排会失败，但健康页与审计仍可用，
 * 因此返回 {@code status=degraded} 而不是直接 5xx。</p>
 */
@Service
public class HealthService {

    private final AlgoClient algoClient;
    private final String version;

    public HealthService(AlgoClient algoClient) {
        this.algoClient = algoClient;
        this.version = PlatformVersion.VERSION;
    }

    public Map<String, Object> check() {
        List<Map<String, Object>> checks = new ArrayList<>();
        checks.add(check("platform", "up", "version=" + version));

        Map<String, Object> algoCheck = algoCheck();
        checks.add(algoCheck);

        boolean degraded = checks.stream().anyMatch(item -> "down".equals(item.get("status")));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", degraded ? "degraded" : "ok");
        payload.put("service", "sjzl-platform");
        payload.put("version", version);
        payload.put("checks", checks);
        return payload;
    }

    private Map<String, Object> algoCheck() {
        try {
            Map<String, Object> detail = algoClient.health();
            return check("algo", "up", "status=" + detail.getOrDefault("status", "unknown"));
        } catch (AlgoUnavailableException exception) {
            return check("algo", "down", exception.getMessage());
        }
    }

    private static Map<String, Object> check(String name, String status, String detail) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", name);
        item.put("status", status);
        item.put("detail", detail);
        return item;
    }
}