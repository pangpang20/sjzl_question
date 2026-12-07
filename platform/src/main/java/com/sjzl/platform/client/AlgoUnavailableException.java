package com.sjzl.platform.client;

/**
 * 算法层不可用（网络错误、超时、非 2xx）。平台层据此把本次编排标记为失败并落审计。
 */
public class AlgoUnavailableException extends RuntimeException {

    private final String operation;

    public AlgoUnavailableException(String operation, String message, Throwable cause) {
        super(operation + " 调用算法层失败: " + message, cause);
        this.operation = operation;
    }

    public AlgoUnavailableException(String operation, String message) {
        this(operation, message, null);
    }

    public String getOperation() {
        return operation;
    }
}