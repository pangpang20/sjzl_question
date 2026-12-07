package com.sjzl.platform.client;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 算法层连接配置（平台层 -> 算法层 REST 通道）。S2 起同一地址承载 gRPC 通道。
 *
 * @param baseUrl          算法层基址，如 http://algo:8080
 * @param connectTimeoutMs TCP 连接超时
 * @param readTimeoutMs    读超时（批量导入可能较久）
 */
@ConfigurationProperties(prefix = "sjzl.algo")
public record AlgoProperties(String baseUrl, Integer connectTimeoutMs, Integer readTimeoutMs) {

    public AlgoProperties {
        baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "http://localhost:8080" : baseUrl;
        connectTimeoutMs = connectTimeoutMs == null ? 2000 : connectTimeoutMs;
        readTimeoutMs = readTimeoutMs == null ? 30_000 : readTimeoutMs;
    }
}