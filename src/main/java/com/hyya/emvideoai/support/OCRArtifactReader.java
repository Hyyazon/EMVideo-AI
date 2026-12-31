package com.hyya.emvideoai.support;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.service.ObjectStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

@Component
@RequiredArgsConstructor
public class OCRArtifactReader {

    private final ObjectStorageService objectStorageService;

    private final ObjectMapper objectMapper;

    /**
     * 读取OCR产物
     *
     * @param objectKey 产物在对象存储中的路径
     * @return OCR产物
     * @throws IOException 如果读取失败
     */
    public OCRDocument readDocument(
            String objectKey
    ) throws IOException {
        // 校验对象路径非空且为.json
        if (objectKey == null || !objectKey.endsWith(".json")) {
            throw new IllegalArgumentException("Invalid object key");
        }
        // 下载MinIO产物
        try (InputStream inputStream = objectStorageService.download(objectKey)) {
            // 解析JSON
            OCRDocument ocrDocument = objectMapper
                    .readerFor(OCRDocument.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(inputStream);

            // 校验结果
            if (!OCRDocument.isValid(ocrDocument)) {
                throw new IllegalArgumentException("Invalid OCR document");
            }

            return ocrDocument;
        }
    }

}