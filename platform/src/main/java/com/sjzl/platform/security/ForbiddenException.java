package com.sjzl.platform.security;

/** 越权（403）：已登录但资源级或属性级（分级/辖区/时间窗）不满足。 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}