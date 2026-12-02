package com.hyya.emvideoai.controller;

import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.domain.dto.UserLoginDTO;
import com.hyya.emvideoai.domain.dto.UserRegisterDTO;
import com.hyya.emvideoai.domain.vo.UserLoginVO;
import com.hyya.emvideoai.security.LoginUser;
import com.hyya.emvideoai.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

@Tag(name = "用户管理", description = "用户相关接口")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "用户注册")
    @PostMapping("/register")
    public Result<Void> register(
            @Valid @RequestBody UserRegisterDTO userRegisterDTO){
        authService.register(userRegisterDTO);
        return Result.success();
    }

    @Operation(summary = "用户登录")
    @PostMapping("/login")
    public Result<UserLoginVO> login(
            @Valid @RequestBody UserLoginDTO dto){
        UserLoginVO userLoginVO = authService.login(dto);
        return Result.success(userLoginVO);
    }

    @Operation(summary = "获取当前用户ID")
    @GetMapping("/me")
    public Result<Long> getCurrentUserId() {

        Authentication authentication =
                SecurityContextHolder.getContext()
                        .getAuthentication();

        LoginUser loginUser =
                (LoginUser) authentication.getPrincipal();

        return Result.success(loginUser.getUserId());
    }

}
