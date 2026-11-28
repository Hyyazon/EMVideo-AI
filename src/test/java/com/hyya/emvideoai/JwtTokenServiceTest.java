package com.hyya.emvideoai;

import com.hyya.emvideoai.security.JwtTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
public class JwtTokenServiceTest {

    @Autowired
    private JwtTokenService jwtTokenService;

    @Test
    void testGenerateAndParseToken() {

        Long userId = 1001L;

        String token =
                jwtTokenService.generateToken(userId);

        Long parsedUserId =
                jwtTokenService.parseUserId(token);

        assertEquals(userId, parsedUserId);
    }

}
