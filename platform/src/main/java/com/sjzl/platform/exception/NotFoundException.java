package com.sjzl.platform.exception;

/** 资源不存在（映射配置、导入任务等）。 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}