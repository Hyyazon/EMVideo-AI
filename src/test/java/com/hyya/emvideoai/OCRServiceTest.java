package com.hyya.emvideoai;

import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.impl.OCRServiceImpl;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class OCRServiceTest {

    private static final String BASE_URL =
            "https://example.test/v1";

    private static final String OCR_URL =
            BASE_URL + "/chat/completions";

    private static final String MODEL =
            "deepseek-ai/DeepSeek-OCR";

    private static final String SUCCESS_RESPONSE = """
            {
                "choices": [
                    {
                        "message": {
                            "role": "assistant",
                            "content": "  MySQL事务  "
                        },
                        "finish_reason": "stop"
                    }
                ],
                "usage": {
                    "prompt_tokens": 100,
                    "completion_tokens": 10
                }
            }
            """;

    @TempDir
    Path tempDirectory;

    private Path imagePath;

    private MockRestServiceServer mockServer;

    private OCRServiceImpl ocrService;

    @BeforeEach
    void setUp() throws IOException {

        // 1. 创建真实JPEG图片
        imagePath = tempDirectory.resolve("frame-000.jpg");

        BufferedImage image = new BufferedImage(
                100,
                100,
                BufferedImage.TYPE_INT_RGB
        );

        assertTrue(
                ImageIO.write(image, "jpg", imagePath.toFile())
        );

        // 2. 配置模型参数
        SiliconFlowProperties properties =
                new SiliconFlowProperties();

        properties.setOcrModel(MODEL);
        properties.setOcrMaxTokens(2048);
        properties.setApiKey("test-api-key");

        // 3. 创建真实RestClient Builder
        RestClient.Builder builder = RestClient.builder()
                .baseUrl(BASE_URL)
                .defaultHeader(
                        "Authorization",
                        "Bearer test-api-key"
                );

        // 4. 绑定模拟HTTP服务
        mockServer = MockRestServiceServer.bindTo(builder)
                .build();

        // 5. 创建真实OCR服务
        ocrService = new OCRServiceImpl(
                builder.build(),
                properties
        );
    }

    @AfterEach
    void tearDown() {

        // 确认所有预期请求均已发生
        mockServer.verify();
    }

    private void assertBusinessError(
            ErrorCode expectedErrorCode,
            Path path
    ) {

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ocrService.recognize(path)
        );

        assertEquals(
                expectedErrorCode,
                exception.getErrorCode()
        );
    }

    /**
     * 1. 正常识别图片，并校验请求体
     */
    @Test
    void shouldRecognizeImageSuccessfully()
            throws IOException {

        String expectedBase64 = Base64.getEncoder()
                .encodeToString(
                        Files.readAllBytes(imagePath)
                );

        mockServer.expect(requestTo(OCR_URL))

                .andExpect(method(HttpMethod.POST))

                .andExpect(header(
                        "Authorization",
                        "Bearer test-api-key"
                ))

                .andExpect(content().contentTypeCompatibleWith(
                        MediaType.APPLICATION_JSON
                ))

                .andExpect(jsonPath("$.model").value(MODEL))

                .andExpect(jsonPath(
                        "$.messages[0].role"
                ).value("user"))

                .andExpect(jsonPath(
                        "$.messages[0].content[0].type"
                ).value("image_url"))

                .andExpect(jsonPath(
                        "$.messages[0].content[0].image_url.url"
                ).value(
                        "data:image/jpeg;base64," + expectedBase64
                ))

                .andExpect(jsonPath(
                        "$.messages[0].content[1].type"
                ).value("text"))

                .andExpect(jsonPath(
                        "$.messages[0].content[1].text"
                ).value("Free OCR."))

                .andExpect(jsonPath("$.temperature").value(0))

                .andExpect(jsonPath("$.max_tokens").value(2048))

                .andExpect(jsonPath("$.stream").value(false))

                .andRespond(withSuccess(
                        SUCCESS_RESPONSE,
                        MediaType.APPLICATION_JSON
                ));

        String result = ocrService.recognize(imagePath);

        assertEquals("MySQL事务", result);
    }

    /**
     * 2. 允许图片识别结果为空白
     */
    @Test
    void shouldAllowBlankText() {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(withSuccess(
                        """
                        {
                            "choices": [
                                {
                                    "message": {
                                        "content": "   "
                                    },
                                    "finish_reason": "stop"
                                }
                            ]
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        assertEquals(
                "",
                ocrService.recognize(imagePath)
        );
    }

    /**
     * 3. 非法响应结构
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{}",

            "{\"choices\":null}",

            "{\"choices\":[]}",

            "{\"choices\":[null]}",

            """
            {
                "choices":[{
                    "message":null,
                    "finish_reason":"stop"
                }]
            }
            """,

            """
            {
                "choices":[{
                    "message":{"content":null},
                    "finish_reason":"stop"
                }]
            }
            """,

            """
            {
                "choices":[{
                    "message":{"content":"文本"}
                }]
            }
            """,

            """
            {
                "choices":[{
                    "message":{"content":"不完整的文本"},
                    "finish_reason":"length"
                }]
            }
            """
    })
    void shouldRejectInvalidResponse(String response) {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(withSuccess(
                        response,
                        MediaType.APPLICATION_JSON
                ));

        assertBusinessError(
                ErrorCode.OCR_INVALID_RESPONSE,
                imagePath
        );
    }

    /**
     * 4. HTTP响应没有响应体
     */
    @Test
    void shouldRejectEmptyResponseBody() {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(withStatus(HttpStatus.NO_CONTENT));

        assertBusinessError(
                ErrorCode.OCR_INVALID_RESPONSE,
                imagePath
        );
    }

    /**
     * 5. HTTP异常分类
     */
    @ParameterizedTest
    @CsvSource({
            "429, OCR_RATE_LIMITED",
            "504, OCR_TIMEOUT",
            "500, OCR_REQUEST_FAILED",
            "401, OCR_REQUEST_FAILED"
    })
    void shouldHandleHttpErrors(
            int status,
            ErrorCode expectedErrorCode
    ) {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(
                        withStatus(HttpStatus.valueOf(status))
                );

        assertBusinessError(
                expectedErrorCode,
                imagePath
        );
    }

    /**
     * 6. 模拟网络超时
     */
    @Test
    void shouldHandleNetworkTimeout() {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(request -> {
                    throw new SocketTimeoutException(
                            "模拟网络超时"
                    );
                });

        assertBusinessError(
                ErrorCode.OCR_TIMEOUT,
                imagePath
        );
    }

    /**
     * 7. 模拟普通网络异常
     */
    @Test
    void shouldHandleNetworkException() {

        mockServer.expect(requestTo(OCR_URL))
                .andRespond(request -> {
                    throw new IOException(
                            "模拟网络连接失败"
                    );
                });

        assertBusinessError(
                ErrorCode.OCR_REQUEST_FAILED,
                imagePath
        );
    }

    /**
     * 8. 非法图片参数
     */
    @Test
    void shouldRejectInvalidImages() throws IOException {

        // null
        assertBusinessError(
                ErrorCode.OCR_INVALID_IMAGE,
                null
        );

        // 文件不存在
        assertBusinessError(
                ErrorCode.OCR_INVALID_IMAGE,
                tempDirectory.resolve("missing.jpg")
        );

        // 传入目录
        assertBusinessError(
                ErrorCode.OCR_INVALID_IMAGE,
                tempDirectory
        );

        // 空文件
        Path emptyImage = Files.createFile(
                tempDirectory.resolve("empty.jpg")
        );

        assertBusinessError(
                ErrorCode.OCR_INVALID_IMAGE,
                emptyImage
        );

        // 超过5MiB大小限制
        Path oversizedImage = tempDirectory.resolve(
                "oversized.jpg"
        );

        Files.write(
                oversizedImage,
                new byte[5 * 1024 * 1024 + 1]
        );

        assertBusinessError(
                ErrorCode.OCR_INVALID_IMAGE,
                oversizedImage
        );
    }

    /**
     * 9. 异常之后必须释放Semaphore
     */
    @Test
    void shouldReleasePermitAfterFailure() {

        // 连续4次请求失败
        mockServer.expect(times(4), requestTo(OCR_URL))
                .andRespond(
                        withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                );

        // 第5次请求恢复成功
        mockServer.expect(requestTo(OCR_URL))
                .andRespond(withSuccess(
                        SUCCESS_RESPONSE,
                        MediaType.APPLICATION_JSON
                ));

        for (int i = 0; i < 4; i++) {

            assertBusinessError(
                    ErrorCode.OCR_REQUEST_FAILED,
                    imagePath
            );
        }

        // 当前Semaphore只有3个许可证
        // 如果前面没有释放，第4次就会出现SERVER_BUSY
        String result = ocrService.recognize(imagePath);

        assertEquals("MySQL事务", result);
    }
}