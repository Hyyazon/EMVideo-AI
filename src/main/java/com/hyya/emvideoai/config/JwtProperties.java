package com.hyya.emvideoai.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "emvideo.jwt")
public class JwtProperties {

    @NotBlank
    @ToString.Exclude
    private String secret;

    @NotBlank
    private Long expiration;

    @NotBlank
    private String issuer;
}