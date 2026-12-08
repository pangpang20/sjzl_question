package com.sjzl.platform.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * CORS 允许来源配置（部署可配置，避免把部署来源硬编码进代码）。
 *
 * <p>配置键 {@code app.cors.allowed-origins}，对应环境变量
 * {@code APP_CORS_ALLOWED_ORIGINS}（逗号分隔的 origin pattern，例如
 * {@code http://localhost:*,http://139.159.242.153:5173}）。</p>
 *
 * <p>未注入 / 全部为空白时回落本地开发来源（{@code http://localhost:*}、
 * {@code http://127.0.0.1:*}）；任一有效项出现即完全按注入值生效，不做隐式追加。
 * 凭据模式下（{@code allowCredentials=true}）不允许放开为 {@code *}：该项直接拒绝启动，
 * 否则任意站点的浏览器脚本都可读取含令牌的登录响应。</p>
 *
 * @param allowedOrigins 允许的 origin pattern 列表（逗号分隔注入，逐项去空白）
 */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(List<String> allowedOrigins) {

    /** 本地开发默认来源：任意端口，仅为演示/本地 vite 直连预留。 */
    static final List<String> DEFAULT_ALLOWED_ORIGINS = List.of("http://localhost:*", "http://127.0.0.1:*");

    /** 通配任意来源的写法，凭据模式下一律拒绝。 */
    private static final String WILDCARD_ANY_ORIGIN = "*";

    public CorsProperties {
        List<String> normalized = allowedOrigins == null ? List.of() : allowedOrigins.stream()
                .filter(origin -> origin != null && !origin.isBlank())
                .map(String::trim)
                .toList();
        allowedOrigins = normalized.isEmpty() ? DEFAULT_ALLOWED_ORIGINS : List.copyOf(normalized);
        if (allowedOrigins.contains(WILDCARD_ANY_ORIGIN)) {
            throw new IllegalArgumentException(
                    "app.cors.allowed-origins 不支持 \"" + WILDCARD_ANY_ORIGIN + "\"（凭据模式下任意站点可读取 API 响应）；"
                            + "请列出具体来源或来源模式，例如 http://139.159.242.153:5173");
        }
    }
}