package com.hyya.emvideoai.config;

import io.minio.MinioClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MinioConfig {

    @Bean
    public MinioClient minioClient(
            MinioProperties properties){

        return MinioClient.builder()
                // 设置MinIO服务的Endpoint
                .endpoint(properties.getEndpoint())
                // 设置访问密钥和秘密密钥
                .credentials(
                        properties.getAccessKey(),
                        properties.getSecretKey()
                )
                .build();
    }

}
