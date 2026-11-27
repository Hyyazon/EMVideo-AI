package com.hyya.emvideoai;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@MapperScan("com.hyya.emvideoai.mapper")
@SpringBootApplication
public class EmVideoAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(EmVideoAiApplication.class, args);
    }

}
