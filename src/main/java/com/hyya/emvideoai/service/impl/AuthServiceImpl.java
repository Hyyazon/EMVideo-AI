package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hyya.emvideoai.domain.dto.UserLoginDTO;
import com.hyya.emvideoai.domain.dto.UserRegisterDTO;
import com.hyya.emvideoai.domain.pojo.User;
import com.hyya.emvideoai.domain.vo.UserLoginVO;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.UserMapper;
import com.hyya.emvideoai.security.JwtTokenService;
import com.hyya.emvideoai.security.LoginUser;
import com.hyya.emvideoai.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl extends ServiceImpl<UserMapper, User> implements AuthService {

    private final PasswordEncoder passwordEncoder;

    private final AuthenticationManager authenticationManager;
    private final JwtTokenService jwtTokenService;

    @Override
    public void register(UserRegisterDTO dto) {
        // BCrypt 密码字节长度校验
        if (dto.getPassword()
                .getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }
        // 检查用户名是否存在
        boolean exists  = lambdaQuery()
                .eq(User::getUsername, dto.getUsername())
                .exists();
        if(exists){
            throw new BusinessException(ErrorCode.USER_ALREADY_EXISTS);
        }

        // 创建用户并生成哈希密码，显式赋值，意外覆盖实体中的敏感字段
        User user = new User();
        user.setUsername(dto.getUsername());
        user.setPassword(
                passwordEncoder.encode(dto.getPassword())
        );

        // 保存用户
        boolean saved = save(user);
        if(!saved){
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

    }

    @Override
    public UserLoginVO login(UserLoginDTO dto) {
        // BCrypt 密码字节长度校验
        if (dto.getPassword()
                .getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 密码匹配
        Authentication authenticate = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        dto.getUsername(),
                        dto.getPassword()
                )
        );

        // 获取用户信息
        LoginUser loginUser = (LoginUser) authenticate.getPrincipal();
        Long userId = loginUser.getUserId();
        String username = loginUser.getUsername();

        // 生成token
        String token = jwtTokenService.generateToken(userId);

        // 构建返回对象并返回
        return UserLoginVO.builder()
                .userId(userId)
                .username(username)
                .token(token)
                .build();
    }

}
