package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TranscriptArtifactReaderTest {

    @Mock
    private ObjectStorageService objectStorageService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private TranscriptArtifactReader reader;

    private static final String TXT_KEY =
            "analysis/100/asr/1/test.txt";

    private static final String JSON_KEY =
            "analysis/100/asr/2/test.json";

    @BeforeEach
    void setUp() {

        reader = new TranscriptArtifactReader(
                objectStorageService,
                objectMapper
        );
    }

    private void mockDownload(
            String objectKey,
            String content
    ) {

        when(objectStorageService.download(objectKey))
                .thenReturn(
                        new ByteArrayInputStream(
                                content.getBytes(StandardCharsets.UTF_8)
                        )
                );
    }

    @Test
    void shouldReadHistoricalTxt() throws IOException {

        mockDownload(TXT_KEY, "学习Java\n学习MySQL");

        String result = reader.readPlainText(TXT_KEY);

        assertEquals("学习Java\n学习MySQL", result);

        verify(objectStorageService).download(TXT_KEY);
    }

    @Test
    void shouldReadStructuredJson() throws Exception {

        TranscriptDocument document = new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new TranscriptSegment(
                                0, 0, 10000, "学习Java"
                        ),
                        new TranscriptSegment(
                                1, 10000, 20000, " "
                        ),
                        new TranscriptSegment(
                                2, 20000, 30000, "学习MySQL"
                        )
                )
        );

        mockDownload(
                JSON_KEY,
                objectMapper.writeValueAsString(document)
        );

        assertEquals(
                "学习Java\n学习MySQL",
                reader.readPlainText(JSON_KEY)
        );
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            " ",
            "test.xml",
            "test.wav"
    })
    void shouldRejectInvalidObjectKey(String objectKey) {

        assertThrows(
                IllegalArgumentException.class,
                () -> reader.readPlainText(objectKey)
        );

        verifyNoInteractions(objectStorageService);
    }

    @Test
    void shouldRejectBlankTxt() {

        mockDownload(TXT_KEY, " \n ");

        assertThrows(
                IllegalArgumentException.class,
                () -> reader.readPlainText(TXT_KEY)
        );
    }

    @Test
    void shouldRejectMalformedJson() {

        mockDownload(JSON_KEY, "invalid-json");

        assertThrows(
                IOException.class,
                () -> reader.readPlainText(JSON_KEY)
        );
    }

    @Test
    void shouldRejectMissingJsonField() {

        mockDownload(JSON_KEY, """
                {
                    "schemaVersion": 1,
                    "segments": [
                        {
                            "startMs": 0,
                            "endMs": 10000,
                            "text": "学习Java"
                        }
                    ]
                }
                """);

        assertThrows(
                IOException.class,
                () -> reader.readPlainText(JSON_KEY)
        );
    }

    @Test
    void shouldRejectInvalidTranscriptDocument() {

        mockDownload(JSON_KEY, """
                {
                    "schemaVersion": 1,
                    "segments": [
                        {
                            "index": 0,
                            "startMs": 10000,
                            "endMs": 5000,
                            "text": "学习Java"
                        }
                    ]
                }
                """);

        assertThrows(
                IllegalArgumentException.class,
                () -> reader.readPlainText(JSON_KEY)
        );
    }

    @Test
    void shouldPropagateStorageFailure() {

        BusinessException expected =
                new BusinessException(ErrorCode.STORAGE_ERROR);

        when(objectStorageService.download(JSON_KEY))
                .thenThrow(expected);

        BusinessException actual = assertThrows(
                BusinessException.class,
                () -> reader.readPlainText(JSON_KEY)
        );

        assertSame(expected, actual);
    }

    @Test
    void shouldCloseInputStream() throws IOException {

        ByteArrayInputStream inputStream = spy(
                new ByteArrayInputStream(
                        "学习Java".getBytes(StandardCharsets.UTF_8)
                )
        );

        when(objectStorageService.download(TXT_KEY))
                .thenReturn(inputStream);

        assertEquals(
                "学习Java",
                reader.readPlainText(TXT_KEY)
        );

        verify(inputStream, atLeastOnce()).close();
    }
}