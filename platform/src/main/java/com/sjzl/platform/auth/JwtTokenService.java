package com.sjzl.platform.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sjzl.platform.security.Role;
import com.sjzl.platform.security.UnauthorizedException;
import com.sjzl.platform.security.UserPrincipal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自建 JWT（HS256）：演示版不对接 SSO，但要求会话可校验、可登出。
 *
 * <p>payload 只携带身份与角色编码，不含任何业务明文；登出以进程内 jti 黑名单实现（演示级）。</p>
 */
@Component
public class JwtTokenService {

    private static final String HEADER = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";

    private final byte[] secret;
    private final long ttlSeconds;
    private final ObjectMapper objectMapper;
    private final Set<String> revokedJti = ConcurrentHashMap.newKeySet();

    public JwtTokenService(@Value("${sjzl.security.jwt-secret:sjzl-demo-dev-secret-change-me}") String secret,
                           @Value("${sjzl.security.token-ttl-seconds:28800}") long ttlSeconds,
                           ObjectMapper objectMapper) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
        this.objectMapper = objectMapper;
    }

    public record TokenClaims(UserPrincipal principal, String jti, long expiresAt) {
    }

    public String issue(UserPrincipal principal) {
        long now = Instant.now().getEpochSecond();
        String jti = UUID.randomUUID().toString();
        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("sub", principal.username());
        payload.put("name", principal.displayName());
        payload.put("role", principal.role().code());
        payload.put("dep", principal.department());
        payload.put("jur", principal.jurisdiction());
        payload.put("iat", now);
        payload.put("exp", now + ttlSeconds);
        payload.put("jti", jti);
        String encodedPayload = encode(payload.toString().getBytes(StandardCharsets.UTF_8));
        String signingInput = encode(HEADER.getBytes(StandardCharsets.UTF_8)) + "." + encodedPayload;
        return signingInput + "." + sign(signingInput);
    }

    public TokenClaims parse(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new UnauthorizedException("凭据格式无效");
        }
        String signingInput = parts[0] + "." + parts[1];
        byte[] expected = sign(signingInput).getBytes(StandardCharsets.UTF_8);
        byte[] actual = parts[2].getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new UnauthorizedException("凭据签名无效");
        }
        try {
            JsonNode payload = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
            long exp = payload.path("exp").asLong();
            if (exp < Instant.now().getEpochSecond()) {
                throw new UnauthorizedException("会话已过期");
            }
            String jti = payload.path("jti").asText();
            if (revokedJti.contains(jti)) {
                throw new UnauthorizedException("会话已登出");
            }
            Role role = Role.fromCode(payload.path("role").asText());
            UserPrincipal principal = new UserPrincipal(
                    payload.path("sub").asText(),
                    payload.path("name").asText(),
                    role,
                    payload.path("dep").asText(),
                    payload.path("jur").asText());
            return new TokenClaims(principal, jti, exp);
        } catch (IOException | IllegalArgumentException exception) {
            throw new UnauthorizedException("凭据内容无效");
        }
    }

    public void revoke(String token) {
        TokenClaims claims = parse(token);
        revokedJti.add(claims.jti());
    }

    private String sign(String signingInput) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("凭据签名不可用", exception);
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}