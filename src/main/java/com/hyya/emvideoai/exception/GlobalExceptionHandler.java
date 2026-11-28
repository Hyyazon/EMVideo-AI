package com.hyya.emvideoai.exception;

import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.enums.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

// 捕获自定义异常
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // 自定义业务异常
    @ExceptionHandler(BusinessException.class) // 	指定当前方法处理哪一种异常
    public ResponseEntity<Result<Void>> handleBusinessException(
            BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(Result.error(errorCode));
    }

    // DTO 参数校验异常
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleValidationException(
            MethodArgumentNotValidException e) {
        return ResponseEntity.badRequest()
                .body(Result.error(ErrorCode.INVALID_REQUEST));
    }

    // 数据库唯一约束异常
    @ExceptionHandler(org.springframework.dao.DuplicateKeyException.class)
    public ResponseEntity<Result<Void>> handleDuplicateKeyException(
            org.springframework.dao.DuplicateKeyException e) {
        return ResponseEntity.status(ErrorCode.DATA_CONFLICT.getHttpStatus())
                .body(Result.error(ErrorCode.DATA_CONFLICT));
    }


    // 请求资源不存在
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Result<Void>> handleNoResourceFoundException(
            NoResourceFoundException e) {

        return ResponseEntity
                .status(ErrorCode.RESOURCE_NOT_FOUND.getHttpStatus())
                .body(Result.error(ErrorCode.RESOURCE_NOT_FOUND));
    }

    // 登录异常
    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Result<Void>> handleBadCredentials(
            BadCredentialsException e) {

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Result.error(ErrorCode.INVALID_CREDENTIALS));
    }

    // 未知系统异常
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleUnknownException(Exception e) {
        log.error("系统发生未知异常", e);
        return ResponseEntity.internalServerError()
                .body(Result.error(ErrorCode.INTERNAL_SERVER_ERROR));
    }

}
