package com.hyya.emvideoai.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Data
@Component
@Validated
@ConfigurationProperties(prefix = "ai.siliconflow")
public class SiliconFlowProperties {

    @NotBlank
    private String baseUrl;

    @NotBlank
    @ToString.Exclude
    private String apiKey;

    @NotBlank
    private String asrModel;

    @NotNull
    private Duration connectTimeout;

    @NotNull
    private Duration readTimeout;

    @NotBlank
    private String llmModel;

    @NotNull
    private Double llmTemperature;

    @NotNull
    @Positive
    private Integer llmMaxTokens;

    @NotNull
    private Duration llmTimeout;

    @NotNull
    private Boolean llmLogRequests;

    @NotNull
    private Boolean llmLogResponses;

    @NotBlank
    private String ocrModel = "deepseek-ai/DeepSeek-OCR";

    @Positive
    private int ocrMaxTokens = 2048;

}