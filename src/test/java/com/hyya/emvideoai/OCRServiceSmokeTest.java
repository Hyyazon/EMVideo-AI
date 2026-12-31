package com.hyya.emvideoai;

import com.hyya.emvideoai.config.SiliconFlowConfig;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.service.impl.OCRServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(
        named = "emvideo.ocr-smoke",
        matches = "true"
)
class OCRServiceSmokeTest {

    @TempDir
    Path tempDirectory;

    private OCRServiceImpl ocrService;

    @BeforeEach
    void setUp() {

        // 1. 获取环境变量
        String apiKey = System.getenv("SILICONFLOW_API_KEY");

        assertTrue(
                apiKey != null && !apiKey.isBlank(),
                "请配置SILICONFLOW_API_KEY"
        );

        // 2. 初始化模型配置
        SiliconFlowProperties properties =
                new SiliconFlowProperties();

        properties.setBaseUrl(
                "https://api.siliconflow.cn/v1"
        );

        properties.setApiKey(apiKey);

        properties.setOcrModel(
                "deepseek-ai/DeepSeek-OCR"
        );

        properties.setOcrMaxTokens(2048);

        properties.setConnectTimeout(
                Duration.ofSeconds(10)
        );

        properties.setReadTimeout(
                Duration.ofSeconds(120)
        );

        // 3. 复用正式业务HTTP客户端
        SiliconFlowConfig config =
                new SiliconFlowConfig(properties);

        RestClient restClient =
                config.siliconFlowRestClient();

        // 4. 创建OCR服务
        ocrService = new OCRServiceImpl(
                restClient,
                properties
        );
    }

    /**
     * 自动生成测试图片
     */
    private Path createTestImage(
            String fileName,
            boolean withText
    ) throws IOException {

        BufferedImage image = new BufferedImage(
                1280,
                720,
                BufferedImage.TYPE_INT_RGB
        );

        Graphics2D graphics = image.createGraphics();

        try {

            // 设置白色背景
            graphics.setColor(Color.WHITE);

            graphics.fillRect(
                    0,
                    0,
                    image.getWidth(),
                    image.getHeight()
            );

            // 绘制文字
            if (withText) {

                graphics.setRenderingHint(
                        RenderingHints.KEY_TEXT_ANTIALIASING,
                        RenderingHints.VALUE_TEXT_ANTIALIAS_ON
                );

                graphics.setColor(Color.BLACK);

                graphics.setFont(
                        new Font("SansSerif", Font.BOLD, 96)
                );

                graphics.drawString("HELLO OCR", 150, 250);

                graphics.drawString("JAVA 2026", 150, 450);
            }

        } finally {
            graphics.dispose();
        }

        Path imagePath = tempDirectory.resolve(fileName);

        assertTrue(
                ImageIO.write(
                        image,
                        "jpg",
                        imagePath.toFile()
                )
        );

        return imagePath;
    }

    /**
     * 1. 测试真实文字识别
     */
    @Test
    void shouldRecognizeRealImage() throws IOException {

        Path imagePath = createTestImage(
                "ocr-text.jpg",
                true
        );

        long startTime = System.nanoTime();

        String result = ocrService.recognize(imagePath);

        long elapsedMs =
                (System.nanoTime() - startTime) / 1_000_000;

        assertNotNull(result);
        assertFalse(result.isBlank());

        // 去掉空白和标点，统一大小写
        // 避免排版差异导致测试失败
        String normalized = result
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]", "");

        assertTrue(
                normalized.contains("HELLOOCR"),
                "未识别到HELLO OCR：" + result
        );

        assertTrue(
                normalized.contains("JAVA2026"),
                "未识别到JAVA 2026：" + result
        );

        System.out.println("OCR识别结果：");
        System.out.println(result);

        System.out.println("识别耗时：" + elapsedMs + "ms");
    }

    /**
     * 2. 观察纯白图片的识别表现
     */
    @Test
    void shouldInspectBlankImage() throws IOException {

        Path imagePath = createTestImage(
                "ocr-blank.jpg",
                false
        );

        long startTime = System.nanoTime();

        String result = ocrService.recognize(imagePath);

        long elapsedMs =
                (System.nanoTime() - startTime) / 1_000_000;

        assertNotNull(result);

        System.out.println("纯白图片识别结果：");

        System.out.println(
                result.isBlank() ? "（空字符串）" : result
        );

        System.out.println(
                "是否为空白：" + result.isBlank()
        );

        System.out.println(
                "识别耗时：" + elapsedMs + "ms"
        );
    }
}