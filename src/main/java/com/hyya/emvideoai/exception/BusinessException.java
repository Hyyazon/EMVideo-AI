package com.hyya.emvideoai.exception;

import com.hyya.emvideoai.enums.ErrorCode;
import lombok.Getter;

// 自定义异常，能够保存 ErrorCode
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage()); // 调用父类 RuntimeException 的构造方法，将错误描述传递给异常对象
        this.errorCode = errorCode; // 保存完整的业务错误枚举，使异常处理器能够获取业务错误码、HTTP 状态码和错误描述
    }

}
