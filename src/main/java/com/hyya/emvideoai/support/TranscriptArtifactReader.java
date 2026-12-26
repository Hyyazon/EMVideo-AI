package com.hyya.emvideoai.support;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ObjectStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

@Slf4j
@Component
@RequiredArgsConstructor
public class TranscriptArtifactReader {

    private final ObjectStorageService objectStorageService;

    private final ObjectMapper objectMapper;

    public String readPlainText(String objectKey) throws IOException {
        // 校验objectKey
        if (objectKey == null || objectKey.isEmpty()) {
            throw new IllegalArgumentException("objectKey is required");
        }
        // 只支持.txt和.json
        if (!objectKey.endsWith(".txt") && !objectKey.endsWith(".json")) {
            throw new IllegalArgumentException("objectKey must be end with .txt or .json");
        }

        try (InputStream inputStream =
                     objectStorageService.download(objectKey)) {

            // 1. 兼容历史TXT产物
            if (objectKey.endsWith(".txt")) {

                String text = IOUtils.toString(
                        inputStream,
                        StandardCharsets.UTF_8
                );

                if (text.isBlank()) {
                    throw new IllegalArgumentException("转录产物不合法");
                }

                return text;
            }

            // 2. 读取新版JSON产物
            TranscriptDocument document = objectMapper
                    .readerFor(TranscriptDocument.class)
                    .with(
                            DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                            DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                            DeserializationFeature.FAIL_ON_TRAILING_TOKENS
                    )
                    .readValue(inputStream);

            // 3. 校验结构化转录文档
            if (!TranscriptDocument.isValid(document)) {
                throw new IllegalArgumentException("转录产物不合法");
            }

            // 4. 转换为LLM所需的纯文本
            return document.toPlainText();
        }

    }
}