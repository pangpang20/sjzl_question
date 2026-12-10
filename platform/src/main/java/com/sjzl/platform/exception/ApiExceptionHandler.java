package com.sjzl.platform.exception;

import com.sjzl.platform.common.ApiError;
import com.sjzl.platform.client.AlgoUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 统一异常出口：错误码机器可读，且在响应中不打印堆栈与内部路径。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException exception) {
        String detail = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return ResponseEntity.badRequest()
                .body(new ApiError("VALIDATION_FAILED", "请求参数校验未通过", detail));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleBadRequest(IllegalArgumentException exception) {
        return ResponseEntity.badRequest()
                .body(new ApiError("BAD_REQUEST", exception.getMessage(), null));
    }

    @ExceptionHandler(com.sjzl.platform.security.UnauthorizedException.class)
    public ResponseEntity<ApiError> handleUnauthorized(com.sjzl.platform.security.UnauthorizedException exception) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiError.of("UNAUTHORIZED", exception.getMessage()));
    }

    @ExceptionHandler(com.sjzl.platform.security.ForbiddenException.class)
    public ResponseEntity<ApiError> handleForbidden(com.sjzl.platform.security.ForbiddenException exception) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of("FORBIDDEN", exception.getMessage()));
    }

    @ExceptionHandler(NotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(NotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ApiError("NOT_FOUND", exception.getMessage(), null));
    }

    @ExceptionHandler(SampleDataUnavailableException.class)
    public ResponseEntity<ApiError> handleSampleDataUnavailable(SampleDataUnavailableException exception) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(ApiError.of("SAMPLE_DATA_UNAVAILABLE", exception.getMessage()));
    }

    @ExceptionHandler(AlgoUnavailableException.class)
    public ResponseEntity<ApiError> handleAlgoUnavailable(AlgoUnavailableException exception) {
        log.warn("算法层不可用: {}", exception.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiError("ALGO_UNAVAILABLE", "算法层暂不可用，请稍后重试", exception.getOperation()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception) {
        log.error("未处理异常", exception);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiError.of("INTERNAL_ERROR", "服务内部错误"));
    }
}