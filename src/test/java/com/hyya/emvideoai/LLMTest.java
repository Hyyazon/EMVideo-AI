package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.ai.VideoAssistant;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class LLMTest {

    @Test
    void testChatModel() {

        String apiKey =
                System.getenv("SILICONFLOW_API_KEY");

        assertNotNull(apiKey);
        assertFalse(apiKey.isBlank());

        ChatModel chatModel = OpenAiChatModel.builder()
                .baseUrl("https://api.siliconflow.cn/v1")
                .apiKey(apiKey)
                .modelName("deepseek-ai/DeepSeek-V4.1-Flash")
                .temperature(0.3)
                .maxTokens(1024)
                .timeout(Duration.ofSeconds(120))
                .maxRetries(0)
                .build();

        SystemMessage systemMessage = SystemMessage.from("""
        你是一个专业的视频内容分析助手。
        请根据用户提供的视频转录文本生成摘要。
        不要编造原文中不存在的信息。
        输出内容不超过100字。
        """);

        UserMessage userMessage = UserMessage.from("""
        今天我们学习Redis分布式锁。
        Redis可以通过SET NX实现互斥访问，
        Redisson提供了看门狗机制，
        用于在满足条件时自动续期锁。
        """);

        ChatResponse response = chatModel.chat(
                systemMessage,
                userMessage
        );

        System.out.println(response.aiMessage().text());

        System.out.println(response.tokenUsage());

        System.out.println(response.finishReason());

        assertNotNull(response);

        System.out.println(response);
    }

    @Test
    void testStructuredOutput() {

        String apiKey =
                System.getenv("SILICONFLOW_API_KEY");

        assertNotNull(apiKey);
        assertFalse(apiKey.isBlank());
        ChatModel chatModel = OpenAiChatModel.builder()
                .baseUrl("https://api.siliconflow.cn/v1")
                .apiKey(apiKey)
                .modelName("deepseek-ai/DeepSeek-V4.1-Flash")
                .temperature(0.3)
                .maxTokens(1024)
                .timeout(Duration.ofSeconds(120))
                .maxRetries(0)
                .build();

        VideoAssistant assistant =
                AiServices.builder(VideoAssistant.class)
                        .chatModel(chatModel)
                        .build();

        String transcript = """
            今天我们来学习Redis分布式锁。
            在分布式系统中，多个服务实例可能同时访问共享资源。
            Redis可以通过SET NX实现互斥访问。
            为了防止锁长期无法释放，需要设置过期时间。
            Redisson还提供了看门狗机制，
            在满足条件时自动延长锁的有效期。
            """;

            VideoSummary result = assistant.summarize(transcript);

        assertNotNull(result);
        assertNotNull(result.summary());
        assertNotNull(result.keywords());
        assertNotNull(result.keyPoints());

        System.out.println(result.summary());
        System.out.println(result.keywords());
        System.out.println(result.keyPoints());
    }

}