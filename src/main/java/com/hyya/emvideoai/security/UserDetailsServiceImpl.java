package com.hyya.emvideoai.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.User;
import com.hyya.emvideoai.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
// 从数据库加载用户
public class UserDetailsServiceImpl implements UserDetailsService {

    private final UserMapper userMapper;

    // 根据用户名查询用户，并将用户信息封装成 UserDetails 对象
    @Override
    public UserDetails loadUserByUsername(String username)
            throws UsernameNotFoundException {

        User user = userMapper.selectOne(
                new LambdaQueryWrapper<User>()
                        .eq(User::getUsername, username)
        );

        if (user == null) {
            throw new UsernameNotFoundException("用户不存在");
        }

        return new LoginUser(user);
    }
}