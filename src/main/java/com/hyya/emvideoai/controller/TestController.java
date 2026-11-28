package com.hyya.emvideoai.controller;

import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "系统测试", description = "公共组件功能测试")
@RestController
@RequestMapping("/test")
public class TestController {

    @Operation(summary = "测试成功响应")
    @GetMapping("/success")
    public Result<Void> testSuccess() {
        return Result.success();
    }

    @Operation(summary = "测试业务异常响应")
    @GetMapping("/business-error")
    public Result<Void> testBusinessError() {
        throw new BusinessException(ErrorCode.USER_ALREADY_EXISTS);
    }

    @Operation(summary = "测试系统异常响应")
    @GetMapping("/system-error")
    public Result<Void> testSystemError() {
        throw new RuntimeException("系统异常");
    }

}
