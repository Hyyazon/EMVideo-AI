package com.hyya.emvideoai.config;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "emvideo.jwt")
public class JwtProperties {

    @ToString.Exclude
    private String secret;

    private Long expiration;

    private String issuer;
}