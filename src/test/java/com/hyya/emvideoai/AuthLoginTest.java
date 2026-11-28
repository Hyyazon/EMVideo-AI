package com.hyya.emvideoai;

import com.hyya.emvideoai.security.LoginUser;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

@SpringBootTest
public class AuthLoginTest {

    @Autowired
    private AuthenticationManager authenticationManager;

    @Test
    public void testLogin(){
        Authentication authenticate = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(
                        "testuser",
                        "12345678"
                )
        );
        LoginUser loginUser = (LoginUser) authenticate.getPrincipal();
        Long userId = loginUser.getUserId();
        System.out.println(userId);
    }

}
