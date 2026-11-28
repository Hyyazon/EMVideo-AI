package com.hyya.emvideoai;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

class PasswordEncoderTest {

    private final PasswordEncoder passwordEncoder =
            new BCryptPasswordEncoder();

    @Test
    void testPasswordEncoder() {

        String rawPassword = "Test123456";

        String encoded1 = passwordEncoder.encode(rawPassword);
        String encoded2 = passwordEncoder.encode(rawPassword);

        System.out.println(encoded1);
        System.out.println(encoded2);

        // 同一个密码，两次哈希结果不同
        assertNotEquals(encoded1, encoded2);

        // 正确密码可以通过验证
        assertTrue(passwordEncoder.matches(rawPassword, encoded1));
        assertTrue(passwordEncoder.matches(rawPassword, encoded2));

        // 错误密码无法通过验证
        assertFalse(passwordEncoder.matches("wrongPassword", encoded1));
    }
}