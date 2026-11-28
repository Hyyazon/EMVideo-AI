package com.hyya.emvideoai;

import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ObjectStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ObjectStorageServiceTest {

    @Autowired
    private ObjectStorageService storageService;

    @Test
    void testStorageLifecycle() throws Exception {

        String objectKey =
                "test/" + UUID.randomUUID() + ".txt";

        byte[] content =
                "Hello EMVideo-AI"
                        .getBytes(StandardCharsets.UTF_8);

        // 1. 上传
        try (InputStream input =
                     new ByteArrayInputStream(content)) {

            storageService.upload(
                    objectKey,
                    input,
                    content.length,
                    "text/plain"
            );
        }

        try {
            // 2. 下载并验证内容
            try (InputStream input =
                         storageService.download(objectKey)) {

                assertNotNull(input);

                assertArrayEquals(
                        content,
                        input.readAllBytes()
                );
            }

            // 3. 生成签名链接
            String url = storageService.generatePresignedUrl(
                    objectKey, 300);

            assertNotNull(url);
            assertFalse(url.isBlank());

        } finally {
            // 4. 清理测试文件
            storageService.delete(objectKey);
        }

        // 5. 验证文件已无法下载
        assertThrows(BusinessException.class, () -> {
            try (InputStream ignored =
                         storageService.download(objectKey)) {
                // 如果还能下载，说明删除未生效
            }
        });
    }
}