package com.hyya.emvideoai.common;

import com.hyya.emvideoai.enums.ErrorCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor // 给所有参数添加构造函数
public class Result<T> {

    private Integer code;
    private String message;
    private T data;

    public static <T> Result<T> success(T data) {
        return new Result<>(200, "Success", data);
    }

    public static Result<Void> success(){
        return new Result<>(200, "Success", null);
    }

    public static Result<Void> error(ErrorCode errorCode) {
        return new Result<>(
                errorCode.getCode(),
                errorCode.getMessage(),
                null
        );
    }

}
