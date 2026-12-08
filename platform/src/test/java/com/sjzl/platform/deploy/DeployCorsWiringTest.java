package com.sjzl.platform.deploy;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 部署接线守卫：MockMvc 用例绕过 nginx 与 docker compose，
 * 因此 CORS 修复的部署侧前提（compose 透传 {@code APP_CORS_ALLOWED_ORIGINS}、
 * nginx 反代保留外部 Host:port）必须由静态断言兜住，避免测试全绿而线上仍 403。
 */
class DeployCorsWiringTest {

    private static final Path REPO_ROOT = Path.of("..").toAbsolutePath().normalize();

    @Test
    void composePassesCorsAllowedOriginsToPlatform() throws IOException {
        String compose = read("deploy/docker-compose.yml");

        assertThat(compose)
                .as("平台服务需透传 CORS 允许来源环境变量")
                .contains("APP_CORS_ALLOWED_ORIGINS:");
    }

    @Test
    void composeCorsDefaultIsNotWildcard() throws IOException {
        String compose = read("deploy/docker-compose.yml");

        assertThat(compose)
                .as("凭据模式下不得放开为 *")
                .doesNotContain("APP_CORS_ALLOWED_ORIGINS:-*}");
    }

    @Test
    void nginxProxyPreservesExternalHostPort() throws IOException {
        String nginx = read("web/nginx.conf");

        assertThat(nginx)
                .as("$host 会丢弃外部端口，致平台层把同源请求当跨源校验")
                .contains("proxy_set_header Host $http_host;");
    }

    @Test
    void envExampleDocumentsCorsSetting() throws IOException {
        String envExample = read("deploy/.env.example");

        assertThat(envExample).contains("APP_CORS_ALLOWED_ORIGINS=");
    }

    private String read(String repoRelativePath) throws IOException {
        return Files.readString(REPO_ROOT.resolve(repoRelativePath), StandardCharsets.UTF_8);
    }
}