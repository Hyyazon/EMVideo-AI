package com.hyya.emvideoai.config;

import com.hyya.emvideoai.mapper.UserMapper;
import com.hyya.emvideoai.security.JwtAuthenticationFilter;
import com.hyya.emvideoai.security.JwtTokenService;
import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtTokenService jwtTokenService,
            UserMapper userMapper) throws Exception {

        http
            // 关闭 CSRF 防护
            .csrf(AbstractHttpConfigurer::disable)

            // 关闭默认表单登录
            .formLogin(AbstractHttpConfigurer::disable)

            // 关闭 HTTP Basic 认证
            .httpBasic(AbstractHttpConfigurer::disable)

            // 使用无状态认证
            .sessionManagement(session -> session
                    .sessionCreationPolicy(
                            SessionCreationPolicy.STATELESS));

        http.authorizeHttpRequests(auth -> auth // 配置 HTTP 请求的授权规则
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers( // 匹配指定请求路径
                        "/api/auth/register",
                        "/api/auth/login",
                        "/swagger-ui.html",
                        "/swagger-ui/**",
                        "/v3/api-docs/**"
                ).permitAll() // 允许所有用户访问这些路径
                .anyRequest().authenticated() // 其他请求需要认证
        );

        http.addFilterBefore(
                new JwtAuthenticationFilter(
                        jwtTokenService,
                        userMapper
                ),
                UsernamePasswordAuthenticationFilter.class
        );

        return http.build(); // 构建安全过滤器链
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    // 用于用户名密码认证的组件
    @Bean
    public AuthenticationManager authenticationManager(
            AuthenticationConfiguration configuration) throws Exception {

        return configuration.getAuthenticationManager();
    }

}
