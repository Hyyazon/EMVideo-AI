package com.hyya.emvideoai.security;

import com.hyya.emvideoai.domain.pojo.User;
import com.hyya.emvideoai.mapper.UserMapper;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@RequiredArgsConstructor
public class JwtAuthenticationFilter
        extends OncePerRequestFilter {

    private final JwtTokenService jwtTokenService;

    private final UserMapper userMapper;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {

        // 1. 获取请求头
        String authorization =
                request.getHeader(HttpHeaders.AUTHORIZATION);

        // 2. 没有携带 Bearer Token，交给后续过滤器处理
        if (authorization == null
                || !authorization.startsWith("Bearer ")) {

            filterChain.doFilter(request, response);
            return;
        }

        // 3. 提取 JWT
        String token = authorization.substring(7);

        // 4. 验证 JWT 并解析用户 ID
        Long userId;

        try {
            userId = jwtTokenService.parseUserId(token);
        } catch (JwtException | IllegalArgumentException e) {

            SecurityContextHolder.clearContext();

            response.setStatus(
                    HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        // 5. 查询用户并检查账号状态
        User user = userMapper.selectById(userId);

        if (user == null) {
            response.setStatus(
                    HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        LoginUser loginUser = new LoginUser(user);

        if (!loginUser.isEnabled()) {
            response.setStatus(
                    HttpServletResponse.SC_FORBIDDEN);
            return;
        }

        // 6. 构建已认证的 Authentication
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(
                        loginUser,
                        null,
                        loginUser.getAuthorities()
                );

        // 7. 保存当前请求的认证信息
        SecurityContextHolder.getContext()
                .setAuthentication(authentication);

        // 8. 继续执行后续过滤器
        filterChain.doFilter(request, response);
    }
}