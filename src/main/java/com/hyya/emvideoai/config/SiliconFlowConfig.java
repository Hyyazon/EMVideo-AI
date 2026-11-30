package com.hyya.emvideoai.config;

import com.hyya.emvideoai.ai.VideoAssistant;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Slf4j
@Configuration
@RequiredArgsConstructor
public class SiliconFlowConfig {

    private final SiliconFlowProperties properties;

    @Bean("siliconFlowRestClient")
    public RestClient siliconFlowRestClient() {
        // 1. 获取 API Key
        String apiKey = properties.getApiKey();

        // 2. 创建 HTTP 客户端，强制使用 HTTP/1.1
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(properties.getConnectTimeout())
                .build();

        // 3. 创建 RequestFactory
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());

        // 4. 创建并返回 RestClient
        return RestClient.builder()
                .requestFactory(new BufferingClientHttpRequestFactory(requestFactory))
                .baseUrl(properties.getBaseUrl())
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .build();
    }

    @Bean("siliconFlowChatModel")
    public ChatModel siliconFlowChatModel() {
        return OpenAiChatModel.builder()
                .baseUrl(properties.getBaseUrl())
                .apiKey(properties.getApiKey())
                .modelName(properties.getLlmModel())
                .maxTokens(properties.getLlmMaxTokens())
                .timeout(properties.getLlmTimeout())
                .temperature(properties.getLlmTemperature())
                .maxRetries(0)
                .logRequests(properties.getLlmLogRequests())
                .logResponses(properties.getLlmLogRequests())
                .build();
    }

    @Bean
    public VideoAssistant videoAssistant(
            @Qualifier("siliconFlowChatModel")
            ChatModel chatModel) {

        return AiServices.builder(VideoAssistant.class)
                .chatModel(chatModel)
                .build();
    }

}