package com.hyya.emvideoai;

import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.VideoAnalysisResult;
import com.hyya.emvideoai.service.AnalysisService;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@SpringBootTest
class AnalysisServiceTest {

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private SiliconFlowProperties properties;

    @Test
    @EnabledIfSystemProperty(
            named = "emvideo.manual-smoke",
            matches = "true"
    )
    void testAnalyzeMedia() {

        try (MockedStatic<SecurityUtils> securityUtils =
                     Mockito.mockStatic(SecurityUtils.class)) {

            securityUtils.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(3L);

            VideoAnalysisResult result =
                    analysisService.analyzeMedia(5L);

            assertNotNull(result);
            assertFalse(result.transcript().isBlank());
            assertNotNull(result.summary());
            assertFalse(result.summary().summary().isBlank());
            assertNotNull(result.summary().keywords());
            assertNotNull(result.summary().keyPoints());

            System.out.println("媒体ID：" + result.mediaId());

            System.out.println("原始转录：");
            System.out.println(result.transcript());

            System.out.println("视频摘要：");
            System.out.println(result.summary().summary());

            System.out.println("关键词：");
            System.out.println(result.summary().keywords());

            System.out.println("知识点：");
            System.out.println(result.summary().keyPoints());
        }
    }

    @Test
    @EnabledIfSystemProperty(
            named = "emvideo.manual-smoke",
            matches = "true"
    )
    void testTranscribeMedia() {

        String envKey = System.getenv("SILICONFLOW_API_KEY");
        String configKey = properties.getApiKey();

        System.out.println("环境变量已配置：" +
                (envKey != null && !envKey.isBlank()));

        System.out.println("Properties已绑定：" +
                (configKey != null && !configKey.isBlank()));

        System.out.println("环境变量密钥长度：" +
                (envKey == null ? 0 : envKey.length()));

        System.out.println("配置密钥长度：" +
                (configKey == null ? 0 : configKey.length()));

        System.out.println("两个密钥是否一致：" +
                Objects.equals(envKey, configKey));

        try (MockedStatic<SecurityUtils> securityUtils =
                     Mockito.mockStatic(SecurityUtils.class)) {

            // 替换为实际的视频所属用户 ID
            securityUtils.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(3L);

            // 替换为真实存在的视频 ID
            String text =
                    analysisService.transcribeMedia(5L);

            assertNotNull(text);

            System.out.println("语音识别结果：");
            System.out.println(text);
        }
    }
}