package com.hyya.emvideoai.config;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "emvideo.minio")
public class MinioProperties {

    @NotBlank
    private String endpoint; // MinIO API 服务地址

    @NotBlank
    private String accessKey; // 访问身份标识

    @NotBlank
    @ToString.Exclude
    private String secretKey; // 用于请求签名的密钥

    @NotBlank
    private String bucket; // 默认存储桶

}
