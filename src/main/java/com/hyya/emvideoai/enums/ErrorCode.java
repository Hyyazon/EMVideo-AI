package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum ErrorCode {

    INVALID_REQUEST(
            1000, "请求参数错误", HttpStatus.BAD_REQUEST),

    USER_ALREADY_EXISTS(
            1001, "用户名已存在", HttpStatus.CONFLICT),

    USER_NOT_FOUND(
            1002, "用户不存在", HttpStatus.NOT_FOUND),

    INVALID_CREDENTIALS(
            1003, "用户名或密码错误", HttpStatus.UNAUTHORIZED),

    DATA_CONFLICT(
            1004, "数据已存在", HttpStatus.CONFLICT),

    UNAUTHORIZED(1005, "未授权", HttpStatus.UNAUTHORIZED),

    MEDIA_NOT_AVAILABLE(2001, "当前视频资源不可用", HttpStatus.CONFLICT),

    RESOURCE_NOT_FOUND(
            4004, "请求资源不存在", HttpStatus.NOT_FOUND),

    INTERNAL_SERVER_ERROR(
            5000, "服务器内部错误", HttpStatus.INTERNAL_SERVER_ERROR),

    STORAGE_ERROR(
            5001,"对象存储操作失败",HttpStatus.INTERNAL_SERVER_ERROR);


    private final int code;
    private final String message;
    private final HttpStatus httpStatus;
}
