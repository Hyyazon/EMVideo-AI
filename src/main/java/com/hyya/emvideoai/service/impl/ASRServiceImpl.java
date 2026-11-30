package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.ASRResponse;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ASRService;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
public class ASRServiceImpl implements ASRService {

    private final RestClient restClient;

    private final SiliconFlowProperties properties;

    private final Semaphore semaphore = new Semaphore(3);

    private static final long MAX_AUDIO_SIZE = 10L * 1024 * 1024;

    public ASRServiceImpl(
            @Qualifier("siliconFlowRestClient")
            RestClient restClient,
            SiliconFlowProperties properties) {

        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public String transcribe(Path audioPath) {
        // 校验音频文件属性
        validateAudio(audioPath);

        // 获取semaphore许可
        if(!semaphore.tryAcquire()){
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }
        // 成功获取资源后，应当立即进入负责释放该资源的 try-finally 范围
        // 尝试发送请求
        try {
            // 构建请求体
            MultiValueMap<String, Object> body = buildAsrRequestBody(audioPath);
            // 发送请求并获取响应
//            ASRResponse response = restClient.post()
//                    .uri("/audio/transcriptions")
//                    .contentType(MediaType.MULTIPART_FORM_DATA)
//                    .body(body)
//                    .retrieve()
//                    .body(ASRResponse.class);

            ASRResponse response = restClient.post()
                    .uri("/audio/transcriptions")
                    // 临时显式添加 API Key
                    .headers(headers ->
                            headers.setBearerAuth(properties.getApiKey()))
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(ASRResponse.class);

            // 处理响应并返回
            if (response == null || response.text() == null) {
                throw new BusinessException(
                        ErrorCode.ASR_INVALID_RESPONSE);
            }
            return response.text().strip();

        } catch (RestClientResponseException e) {

            int status = e.getStatusCode().value();

            log.warn("ASR服务调用失败，status={}", status);

            ErrorCode errorCode = switch (status) {
                case 429 -> ErrorCode.ASR_RATE_LIMITED;
                case 504 -> ErrorCode.ASR_TIMEOUT;
                default -> ErrorCode.ASR_REQUEST_FAILED;
            };

            throw new BusinessException(errorCode);

        } catch (ResourceAccessException e) {

            log.error("ASR网络访问异常", e);

            if (isTimeout(e)) {

                throw new BusinessException(
                        ErrorCode.ASR_TIMEOUT);
            }

            throw new BusinessException(
                    ErrorCode.ASR_REQUEST_FAILED);

        } catch (RestClientException e) {

            log.error("ASR请求处理或响应解析异常", e);

            throw new BusinessException(
                    ErrorCode.ASR_REQUEST_FAILED);

        } finally {
            semaphore.release();
        }

    }

    private @NonNull MultiValueMap<String, Object> buildAsrRequestBody(Path audioPath) {
        // 构建multipart请求体
        MultiValueMap<String, Object> body =
                new LinkedMultiValueMap<>();

        // 添加调用模型
        body.add("model", properties.getAsrModel());

        // 添加音频文件
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.parseMediaType("audio/wav"));
        HttpEntity<FileSystemResource> fileEntity =
                new HttpEntity<>(new FileSystemResource(audioPath), fileHeaders);
        body.add("file", fileEntity);
        return body;
    }

    private void validateAudio(Path audioPath) {
        // 校验音频文件是否存在
        if (audioPath == null
                || !Files.isRegularFile(audioPath)) {
            throw new BusinessException(
                    ErrorCode.ASR_INVALID_AUDIO);
        }

        // 校验音频文件大小
        try {

            long fileSize = Files.size(audioPath);
            if (fileSize <= 0) {
                throw new BusinessException(ErrorCode.ASR_INVALID_AUDIO);
            }

            if (fileSize > MAX_AUDIO_SIZE) {
                throw new BusinessException(ErrorCode.INVALID_FILE_SIZE);
            }

        } catch (IOException e) {

            log.error("音频文件读取失败，path={}", audioPath, e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

    }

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
