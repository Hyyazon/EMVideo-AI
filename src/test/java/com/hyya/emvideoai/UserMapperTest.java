package com.hyya.emvideoai.mapper;

import com.hyya.emvideoai.domain.pojo.User;
import lombok.RequiredArgsConstructor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@Transactional // 使用测试方法默认回滚数据
public class UserMapperTest {

    @Autowired
    private UserMapper userMapper;

    @Test
    public void testInsertUser() {
        // 测试插入用户
        User user = new User();
        user.setUsername("testuser");
        user.setPassword("password");
        int insert = userMapper.insert(user);
        System.out.println(insert);
        User selectedUser = userMapper.selectById(user.getId());
        System.out.println(selectedUser.getUsername());
    }


}
