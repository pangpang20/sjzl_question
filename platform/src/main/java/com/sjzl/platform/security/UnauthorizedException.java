package com.sjzl.platform.security;

/** 未认证（401）：缺少/无效/过期/已登出凭据。 */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException(String message) {
        super(message);
    }
}