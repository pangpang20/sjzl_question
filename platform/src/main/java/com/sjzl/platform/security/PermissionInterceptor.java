package com.sjzl.platform.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sjzl.platform.auth.JwtTokenService;
import com.sjzl.platform.common.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Set;

/**
 * 统一权限中间件：认证（401）+ 资源级（403）+ 行级/列级所需的登录主体注入。
 *
 * <p>演示/兼容模式（{@code sjzl.security.enabled=false}）下注入系统主体，使既有模块 A 集成测试
 * 保持无令牌可调；生产与鉴权测试（enabled=true）走完整 401/403 语义。</p>
 */
@Component
public class PermissionInterceptor implements HandlerInterceptor {

    private static final Set<String> ANONYMOUS_PATHS = Set.of("/api/v1/auth/login", "/api/v1/health");

    private final JwtTokenService tokenService;
    private final PermissionEvaluator evaluator;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public PermissionInterceptor(JwtTokenService tokenService,
                                 PermissionEvaluator evaluator,
                                 ObjectMapper objectMapper,
                                 @Value("${sjzl.security.enabled:true}") boolean enabled) {
        this.tokenService = tokenService;
        this.evaluator = evaluator;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if (!enabled) {
            UserContext.set(UserPrincipal.system());
            return true;
        }
        String path = request.getRequestURI();
        if (ANONYMOUS_PATHS.contains(path)) {
            return true;
        }
        String token = bearerToken(request);
        if (token == null) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED,
                    ApiError.of("UNAUTHORIZED", "未登录或凭据已失效"));
        }
        UserPrincipal principal;
        try {
            principal = tokenService.parse(token).principal();
        } catch (UnauthorizedException exception) {
            return reject(response, HttpServletResponse.SC_UNAUTHORIZED,
                    ApiError.of("UNAUTHORIZED", exception.getMessage()));
        }
        UserContext.set(principal);

        RequiresPermission required = requiredPermission(handler);
        if (required != null && !evaluator.allows(principal, required.value())) {
            return reject(response, HttpServletResponse.SC_FORBIDDEN,
                    new ApiError("FORBIDDEN", "无权限访问资源 " + required.value(), required.value()));
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception exception) {
        UserContext.clear();
    }

    private static RequiresPermission requiredPermission(Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return null;
        }
        RequiresPermission annotation = method.getMethodAnnotation(RequiresPermission.class);
        return annotation != null ? annotation : method.getBeanType().getAnnotation(RequiresPermission.class);
    }

    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            return null;
        }
        String token = header.substring("Bearer ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    private boolean reject(HttpServletResponse response, int status, ApiError error) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(error));
        return false;
    }
}