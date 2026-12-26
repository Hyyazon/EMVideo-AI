package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class TranscriptDocumentTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private TranscriptDocument createValidDocument() {
        return new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new TranscriptSegment(
                                0, 0, 10048, "学习MySQL"
                        ),
                        new TranscriptSegment(
                                1, 10048, 20032, "学习事务"
                        ),
                        new TranscriptSegment(
                                2, 20032, 30000, "学习索引"
                        )
                )
        );
    }

    private static TranscriptDocument createDocument(
            List<TranscriptSegment> segments
    ) {
        return new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                segments
        );
    }

    @Test
    void shouldAcceptValidDocument() {

        assertTrue(
                TranscriptDocument.isValid(createValidDocument())
        );
    }

    @Test
    void shouldRejectUnsupportedSchemaVersion() {

        TranscriptDocument document = new TranscriptDocument(
                999,
                createValidDocument().segments()
        );

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldRejectNullDocument() {
        assertFalse(TranscriptDocument.isValid(null));
    }

    @Test
    void shouldRejectNullSegments() {

        TranscriptDocument document = createDocument(null);

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldRejectEmptySegments() {

        TranscriptDocument document = createDocument(List.of());

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldRejectNullSegment() {

        TranscriptDocument document = createDocument(
                Arrays.asList(
                        new TranscriptSegment(0, 0, 10000, "内容"),
                        null
                )
        );

        assertFalse(TranscriptDocument.isValid(document));
    }

    /**
     * 参数化测试：非法片段
     */
    static Stream<TranscriptSegment> invalidSegments() {

        return Stream.of(

                // 序号错误
                new TranscriptSegment(1, 0, 10000, "内容"),

                // 负数序号
                new TranscriptSegment(-1, 0, 10000, "内容"),

                // 开始时间为负数
                new TranscriptSegment(0, -1, 10000, "内容"),

                // 结束时间小于开始时间
                new TranscriptSegment(0, 10000, 5000, "内容"),

                // 片段时长为0
                new TranscriptSegment(0, 10000, 10000, "内容"),

                // 文本为null
                new TranscriptSegment(0, 0, 10000, null)
        );
    }

    @ParameterizedTest
    @MethodSource("invalidSegments")
    void shouldRejectInvalidSegment(TranscriptSegment segment) {

        TranscriptDocument document = createDocument(
                List.of(segment)
        );

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldRejectOverlappingSegments() {

        TranscriptDocument document = createDocument(
                List.of(
                        new TranscriptSegment(0, 0, 10000, "第一段"),
                        new TranscriptSegment(1, 10000, 20000, "第二段"),
                        new TranscriptSegment(2, 15000, 30000, "第三段")
                )
        );

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldAcceptGapBetweenSegments() {

        TranscriptDocument document = createDocument(
                List.of(
                        new TranscriptSegment(0, 0, 10000, "第一段"),
                        new TranscriptSegment(1, 12000, 20000, "第二段")
                )
        );

        assertTrue(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldAcceptBlankSegment() {

        TranscriptDocument document = createDocument(
                List.of(
                        new TranscriptSegment(0, 0, 10000, "第一段"),
                        new TranscriptSegment(1, 10000, 20000, " "),
                        new TranscriptSegment(2, 20000, 30000, "第三段")
                )
        );

        assertTrue(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldRejectAllBlankSegments() {

        TranscriptDocument document = createDocument(
                List.of(
                        new TranscriptSegment(0, 0, 10000, ""),
                        new TranscriptSegment(1, 10000, 20000, " ")
                )
        );

        assertFalse(TranscriptDocument.isValid(document));
    }

    @Test
    void shouldConvertToPlainText() {

        TranscriptDocument document = createDocument(
                List.of(
                        new TranscriptSegment(0, 0, 10000, " 学习MySQL "),
                        new TranscriptSegment(1, 10000, 20000, " "),
                        new TranscriptSegment(2, 20000, 30000, "学习索引")
                )
        );

        assertEquals(
                "学习MySQL\n学习索引",
                document.toPlainText()
        );
    }

    @Test
    void shouldRejectInvalidDocumentWhenConvertingToPlainText() {

        TranscriptDocument document = createDocument(List.of());

        assertThrows(
                IllegalStateException.class,
                document::toPlainText
        );
    }

    @Test
    void shouldSerializeDocumentToJson() throws Exception {

        TranscriptDocument document = createValidDocument();

        String json = objectMapper.writeValueAsString(document);

        JsonNode root = objectMapper.readTree(json);

        assertEquals(1, root.get("schemaVersion").asInt());

        JsonNode segments = root.get("segments");

        assertTrue(segments.isArray());
        assertEquals(3, segments.size());

        JsonNode first = segments.get(0);

        assertEquals(0, first.get("index").asInt());
        assertEquals(0, first.get("startMs").asLong());
        assertEquals(10048, first.get("endMs").asLong());
        assertEquals("学习MySQL", first.get("text").asText());

        // 不应重复保存纯文本
        assertFalse(root.has("plainText"));
        assertFalse(root.has("toPlainText"));

        assertEquals(2, root.size());
    }

    @Test
    void shouldRestoreDocumentFromJson() throws Exception {

        TranscriptDocument original = createValidDocument();

        String json = objectMapper.writeValueAsString(original);

        TranscriptDocument restored = objectMapper.readValue(
                json,
                TranscriptDocument.class
        );

        assertTrue(TranscriptDocument.isValid(restored));

        assertEquals(original, restored);

        assertEquals(
                original.toPlainText(),
                restored.toPlainText()
        );
    }
}