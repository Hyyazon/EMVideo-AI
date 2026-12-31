package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.OCRFrame;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class OCRDocumentTest {

    private static final int VERSION =
            OCRDocument.CURRENT_SCHEMA_VERSION;

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    /**
     * 1. 正常文档
     */
    @Test
    void shouldAcceptValidDocument() {

        OCRDocument document = new OCRDocument(
                VERSION,
                List.of(
                        new OCRFrame(0, 0L, "MySQL"),
                        new OCRFrame(1, 5048L, "ACID"),
                        new OCRFrame(2, 10096L, "")
                )
        );

        assertTrue(OCRDocument.isValid(document));

        assertEquals(
                "MySQL\nACID",
                document.toPlainText()
        );
    }

    /**
     * 2. 所有帧均没有文字
     */
    @Test
    void shouldAcceptAllBlankFrames() {

        OCRDocument document = new OCRDocument(
                VERSION,
                List.of(
                        new OCRFrame(0, 0L, ""),
                        new OCRFrame(1, 5000L, "   "),
                        new OCRFrame(2, 10000L, "\t\n")
                )
        );

        assertTrue(OCRDocument.isValid(document));

        assertEquals("", document.toPlainText());

        // 原始记录必须保留
        assertEquals(3, document.frames().size());

        assertEquals(
                "   ",
                document.frames().get(1).text()
        );
    }

    /**
     * 3. 纯文本转换必须保留内部空格
     */
    @Test
    void shouldPreserveInternalWhitespace() {

        OCRDocument document = new OCRDocument(
                VERSION,
                List.of(
                        new OCRFrame(
                                0,
                                0L,
                                "  MySQL Database  "
                        ),
                        new OCRFrame(
                                1,
                                5000L,
                                ""
                        ),
                        new OCRFrame(
                                2,
                                10000L,
                                "  public static void  "
                        )
                )
        );

        String result = document.toPlainText();

        assertEquals(
                "MySQL Database\npublic static void",
                result
        );

        // 确认没有修改原始数据
        assertEquals(
                "  MySQL Database  ",
                document.frames().getFirst().text()
        );
    }

    /**
     * 4. 提供各种非法文档
     */
    private static Stream<Arguments> invalidDocuments() {

        return Stream.of(

                Arguments.of(
                        "文档为null",
                        null
                ),

                Arguments.of(
                        "版本不匹配",
                        new OCRDocument(
                                VERSION + 1,
                                List.of(
                                        new OCRFrame(0, 0L, "text")
                                )
                        )
                ),

                Arguments.of(
                        "帧列表为null",
                        new OCRDocument(VERSION, null)
                ),

                Arguments.of(
                        "帧列表为空",
                        new OCRDocument(VERSION, List.of())
                ),

                Arguments.of(
                        "帧元素为null",
                        new OCRDocument(
                                VERSION,
                                Collections.singletonList(null)
                        )
                ),

                Arguments.of(
                        "第一帧序号非法",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(1, 0L, "text")
                                )
                        )
                ),

                Arguments.of(
                        "序号不连续",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, 0L, "a"),
                                        new OCRFrame(2, 5000L, "b")
                                )
                        )
                ),

                Arguments.of(
                        "第一帧时间戳为负数",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, -1L, "a")
                                )
                        )
                ),

                Arguments.of(
                        "时间戳重复",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, 5000L, "a"),
                                        new OCRFrame(1, 5000L, "b")
                                )
                        )
                ),

                Arguments.of(
                        "时间戳倒退",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, 5000L, "a"),
                                        new OCRFrame(1, 3000L, "b")
                                )
                        )
                ),

                Arguments.of(
                        "第一帧文本为null",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, 0L, null)
                                )
                        )
                ),

                Arguments.of(
                        "后续帧文本为null",
                        new OCRDocument(
                                VERSION,
                                List.of(
                                        new OCRFrame(0, 0L, "a"),
                                        new OCRFrame(1, 5000L, null)
                                )
                        )
                )
        );
    }

    /**
     * 5. 非法文档校验
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidDocuments")
    void shouldRejectInvalidDocument(
            String description,
            OCRDocument document
    ) {

        assertFalse(
                OCRDocument.isValid(document),
                description
        );

        if (document != null) {

            assertThrows(
                    IllegalStateException.class,
                    document::toPlainText
            );
        }
    }

    /**
     * 6. JSON序列化与反序列化
     */
    @Test
    void shouldSerializeAndDeserializeDocument()
            throws Exception {

        OCRDocument original = new OCRDocument(
                VERSION,
                List.of(
                        new OCRFrame(0, 0L, "MySQL事务"),
                        new OCRFrame(1, 5048L, ""),
                        new OCRFrame(2, 10096L, "ACID特性")
                )
        );

        // 序列化
        String json = objectMapper.writeValueAsString(
                original
        );

        JsonNode root = objectMapper.readTree(json);

        assertEquals(
                VERSION,
                root.get("schemaVersion").asInt()
        );

        assertEquals(
                3,
                root.get("frames").size()
        );

        // 不重复保存纯文本
        assertFalse(root.has("plainText"));

        // 反序列化
        OCRDocument restored = objectMapper.readValue(
                json,
                OCRDocument.class
        );

        assertEquals(original, restored);

        assertTrue(OCRDocument.isValid(restored));

        assertEquals(
                original.toPlainText(),
                restored.toPlainText()
        );

        assertEquals(
                "",
                restored.frames().get(1).text()
        );
    }
}