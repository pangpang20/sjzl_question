package com.sjzl.platform.common;

/**
 * 统一错误响应体（前端与平台运维共用，避免 Spring 默认白页/堆栈外泄）。
 *
 * @param error   机器可读错误码
 * @param message 人类可读说明（不含敏感数据）
 * @param detail  可选的定位信息（行号、字段名等）
 */
public record ApiError(String error, String message, String detail) {

    public static ApiError of(String error, String message) {
        return new ApiError(error, message, null);
    }
}