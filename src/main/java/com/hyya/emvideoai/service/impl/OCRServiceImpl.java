package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.OCRResponse;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.OCRService;

import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
public class OCRServiceImpl implements OCRService {

    private final RestClient restClient;

    private final SiliconFlowProperties properties;

    private final Semaphore semaphore = new Semaphore(3);

    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;

    private static final String OCR_PROMPT = "Free OCR.";

    public OCRServiceImpl(
            @Qualifier("siliconFlowRestClient")
            RestClient restClient,
            SiliconFlowProperties properties
    ) {
        this.restClient = restClient;
        this.properties = properties;
    }

    /**
     * 识别图片中的文字
     *
     * @param imagePath 图片路径
     * @return 识别结果
     */
    @Override
    public String recognize(Path imagePath) {

        validateImage(imagePath);

        boolean acquire = semaphore.tryAcquire();
        if (!acquire) {
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        try {
            // 构造请求体
            Map<String, Object> body = buildOcrRequestBody(imagePath);

            // 调用OCR API
            OCRResponse response = restClient.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(OCRResponse.class);

            return parseOcrResponse(response);

        } catch (RestClientResponseException e) {

            int status = e.getStatusCode().value();

            log.warn("OCR服务调用失败，status={}", status);

            ErrorCode errorCode = switch (status) {
                case 429 -> ErrorCode.OCR_RATE_LIMITED;
                case 504 -> ErrorCode.OCR_TIMEOUT;
                default -> ErrorCode.OCR_REQUEST_FAILED;
            };

            throw new BusinessException(errorCode);

        } catch (ResourceAccessException e) {

            if (isTimeout(e)) {
                log.warn("OCR服务调用超时");

                throw new BusinessException(
                        ErrorCode.OCR_TIMEOUT
                );
            }

            log.warn("OCR网络访问异常，exceptionType={}",
                    e.getClass().getSimpleName());

            throw new BusinessException(
                    ErrorCode.OCR_REQUEST_FAILED
            );

        } catch (RestClientException e) {

            log.warn("OCR请求处理异常，exceptionType={}",
                    e.getClass().getSimpleName());

            throw new BusinessException(
                    ErrorCode.OCR_REQUEST_FAILED
            );

        } catch (IOException e) {

            log.warn("OCR图片读取失败，path={}", imagePath);

            throw new BusinessException(
                    ErrorCode.OCR_INVALID_IMAGE
            );

        } finally {
            semaphore.release();
        }
    }

    /**
     * 验证图片
     *
     * @param imagePath 图片路径
     */
    private void validateImage(Path imagePath) {

        if (imagePath == null
        || !Files.exists(imagePath)
        || !Files.isReadable(imagePath)
        || !Files.isRegularFile(imagePath)) {
            throw new BusinessException(ErrorCode.OCR_INVALID_IMAGE);
        }

        try {

            long fileSize = Files.size(imagePath);

            if (fileSize <= 0 || fileSize > MAX_IMAGE_SIZE) {

                throw new BusinessException(
                        ErrorCode.OCR_INVALID_IMAGE
                );
            }

        } catch (IOException e) {

            throw new BusinessException(
                    ErrorCode.OCR_INVALID_IMAGE
            );
        }

    }

    /**
     * 构建 OCR 请求体
     *
     * @param imagePath 图片路径
     * @return 请求体
     * @throws IOException 如果读取图片失败
     */
    private Map<String, Object> buildOcrRequestBody(
            Path imagePath
    ) throws IOException {

        byte[] imageBytes;

        try (InputStream inputStream = Files.newInputStream(imagePath)) {

            imageBytes = inputStream.readNBytes(
                    (int) MAX_IMAGE_SIZE + 1
            );
        }

        if (imageBytes.length == 0
                || imageBytes.length > MAX_IMAGE_SIZE) {
            throw new BusinessException(
                    ErrorCode.OCR_INVALID_IMAGE
            );
        }

        String base64 = Base64.getEncoder()
                .encodeToString(imageBytes);

        String imageUrl = "data:image/jpeg;base64," + base64;

        return Map.of(
                "model", properties.getOcrModel(),

                "messages", List.of(
                        Map.of(
                                "role", "user",
                                "content", List.of(
                                        Map.of(
                                                "type", "image_url",
                                                "image_url", Map.of(
                                                        "url", imageUrl
                                                )
                                        ),
                                        Map.of(
                                                "type", "text",
                                                "text", OCR_PROMPT
                                        )
                                )
                        )
                ),

                "temperature", 0,
                "max_tokens", properties.getOcrMaxTokens(),
                "stream", false
        );
    }

    /**
     * 解析 OCR 响应
     *
     * @param response 响应
     * @return 解析结果
     */
    private String parseOcrResponse(OCRResponse response) {

        // 校验响应
        if (response == null
                || response.choices() == null
                || response.choices().isEmpty()) {

            throw new BusinessException(
                    ErrorCode.OCR_INVALID_RESPONSE
            );
        }

        OCRResponse.Choice choice = response.choices().getFirst();

        // 校验识别结果
        if (choice == null
                || choice.message() == null
                || choice.message().content() == null
                || !"stop".equals(choice.finishReason())) {

            throw new BusinessException(
                    ErrorCode.OCR_INVALID_RESPONSE
            );
        }

        return choice.message().content().strip();
    }

    /**
     * 判断是否超时
     *
     * @param throwable 异常
     * @return 是否超时
     */
    private static boolean isTimeout(Throwable throwable) {

        while (throwable != null) {

            if (throwable instanceof HttpTimeoutException
                    || throwable instanceof SocketTimeoutException) {

                return true;
            }

            throwable = throwable.getCause();
        }

        return false;
    }

}