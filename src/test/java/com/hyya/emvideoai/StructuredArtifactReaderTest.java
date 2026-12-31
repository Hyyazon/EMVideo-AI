package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.support.OCRArtifactReader;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StructuredArtifactReaderTest {

    private static final String OBJECT_KEY =
            "analysis/1001/result.json";

    @Mock
    private ObjectStorageService objectStorageService;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private TranscriptArtifactReader transcriptArtifactReader;

    @InjectMocks
    private OCRArtifactReader ocrArtifactReader;

    /**
     * 支持的产物类型
     */
    enum ArtifactType {
        ASR,
        OCR
    }

    /**
     * 根据产物类型调用不同的 Reader
     */
    private Object read(
            ArtifactType type,
            String objectKey
    ) throws IOException {

        return switch (type) {

            case ASR ->
                    transcriptArtifactReader.readDocument(objectKey);

            case OCR ->
                    ocrArtifactReader.readDocument(objectKey);
        };
    }

    /**
     * 根据类型构造合法文档
     */
    private Object validDocument(ArtifactType type) {

        return switch (type) {

            case ASR -> new TranscriptDocument(
                    TranscriptDocument.CURRENT_SCHEMA_VERSION,
                    List.of(
                            new TranscriptSegment(
                                    0,
                                    0,
                                    30000,
                                    "今天介绍MySQL事务"
                            )
                    )
            );

            case OCR -> new OCRDocument(
                    OCRDocument.CURRENT_SCHEMA_VERSION,
                    List.of(
                            new OCRFrame(0, 0, "MySQL事务"),
                            new OCRFrame(1, 5048, "ACID")
                    )
            );
        };
    }

    /**
     * 创建可以检查关闭状态的输入流
     */
    private static class TrackingInputStream
            extends ByteArrayInputStream {

        private boolean closed;

        TrackingInputStream(byte[] bytes) {
            super(bytes);
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    /**
     * 模拟 MinIO 下载 JSON 文件
     */
    private TrackingInputStream mockDownload(String json)
            throws Exception {

        TrackingInputStream stream =
                new TrackingInputStream(
                        json.getBytes(StandardCharsets.UTF_8)
                );

        when(objectStorageService.download(OBJECT_KEY))
                .thenReturn(stream);

        return stream;
    }

    /**
     * 1. 正常读取合法文档
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldReadValidDocument(ArtifactType type)
            throws Exception {

        Object expected = validDocument(type);

        String json = objectMapper.writeValueAsString(expected);

        TrackingInputStream stream = mockDownload(json);

        Object actual = read(type, OBJECT_KEY);

        assertEquals(expected, actual);
        assertTrue(stream.closed);

        verify(objectStorageService).download(OBJECT_KEY);
    }

    /**
     * 2. 拒绝非法对象路径
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectInvalidObjectKey(ArtifactType type) {

        String[] invalidKeys = {
                null,
                "",
                "   ",
                "transcript.txt",
                "result.jpg"
        };

        for (String key : invalidKeys) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> read(type, key)
            );
        }

        verifyNoInteractions(objectStorageService);
    }

    /**
     * 3. 拒绝非法 schemaVersion
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectInvalidSchemaVersion(ArtifactType type)
            throws Exception {

        Object invalidDocument = switch (type) {

            case ASR -> new TranscriptDocument(
                    -1,
                    List.of(
                            new TranscriptSegment(
                                    0, 0, 30000, "语音"
                            )
                    )
            );

            case OCR -> new OCRDocument(
                    -1,
                    List.of(
                            new OCRFrame(0, 0, "画面文字")
                    )
            );
        };

        String json = objectMapper.writeValueAsString(
                invalidDocument
        );

        TrackingInputStream stream = mockDownload(json);

        assertThrows(
                IllegalArgumentException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertTrue(stream.closed);
    }

    /**
     * 4. 拒绝空列表文档
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectEmptyDocument(ArtifactType type)
            throws Exception {

        Object invalidDocument = switch (type) {

            case ASR -> new TranscriptDocument(
                    TranscriptDocument.CURRENT_SCHEMA_VERSION,
                    List.of()
            );

            case OCR -> new OCRDocument(
                    OCRDocument.CURRENT_SCHEMA_VERSION,
                    List.of()
            );
        };

        String json = objectMapper.writeValueAsString(
                invalidDocument
        );

        TrackingInputStream stream = mockDownload(json);

        assertThrows(
                IllegalArgumentException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertTrue(stream.closed);
    }

    /**
     * 5. 拒绝损坏的 JSON
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectMalformedJson(ArtifactType type)
            throws Exception {

        TrackingInputStream stream = mockDownload(
                "{\"schemaVersion\":"
        );

        assertThrows(
                IOException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertTrue(stream.closed);
    }

    /**
     * 6. 拒绝 JSON 后面的额外内容
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectTrailingTokens(ArtifactType type)
            throws Exception {

        String json = objectMapper.writeValueAsString(
                validDocument(type)
        );

        // 在合法文档后追加第二个 JSON 对象
        String invalidJson = json + " {}";

        TrackingInputStream stream = mockDownload(invalidJson);

        assertThrows(
                IOException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertTrue(stream.closed);
    }

    /**
     * 7. 拒绝 null JSON
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldRejectNullDocument(ArtifactType type)
            throws Exception {

        TrackingInputStream stream = mockDownload("null");

        assertThrows(
                IllegalArgumentException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertTrue(stream.closed);
    }

    /**
     * 8. MinIO 下载失败时，异常正确传播
     */
    @ParameterizedTest
    @EnumSource(ArtifactType.class)
    void shouldPropagateStorageException(ArtifactType type)
            throws Exception {

        BusinessException expected =
                new BusinessException(ErrorCode.STORAGE_ERROR);

        when(objectStorageService.download(OBJECT_KEY))
                .thenThrow(expected);

        BusinessException actual = assertThrows(
                BusinessException.class,
                () -> read(type, OBJECT_KEY)
        );

        assertSame(expected, actual);
    }

    /**
     * 9. 全空文字的 OCR 文档仍然有效
     */
    @Test
    void shouldReadOcrDocumentWithBlankText()
            throws Exception {

        OCRDocument expected = new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new OCRFrame(0, 0, ""),
                        new OCRFrame(1, 5000, "")
                )
        );

        String json = objectMapper.writeValueAsString(
                expected
        );

        TrackingInputStream stream = mockDownload(json);

        OCRDocument actual =
                ocrArtifactReader.readDocument(OBJECT_KEY);

        assertEquals(expected, actual);
        assertTrue(stream.closed);

    }

}