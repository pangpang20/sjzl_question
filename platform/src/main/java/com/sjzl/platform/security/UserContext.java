package com.sjzl.platform.security;

/** 当前请求登录主体（ThreadLocal；拦截器在 preHandle 写入、afterCompletion 清理）。 */
public final class UserContext {

    private static final ThreadLocal<UserPrincipal> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(UserPrincipal principal) {
        HOLDER.set(principal);
    }

    public static UserPrincipal get() {
        return HOLDER.get();
    }

    public static UserPrincipal require() {
        UserPrincipal principal = HOLDER.get();
        if (principal == null) {
            throw new UnauthorizedException("未登录或会话已过期");
        }
        return principal;
    }

    public static String operatorName() {
        UserPrincipal principal = HOLDER.get();
        return principal == null ? "system" : principal.username();
    }

    public static void clear() {
        HOLDER.remove();
    }
}