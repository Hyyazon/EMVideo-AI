package com.hyya.emvideoai.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// 自定义接口文档的信息
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("EMVideo-AI 接口文档")
                        .description("AI 视频内容理解与知识整理平台")
                        .version("1.0.0"));
    }

}
