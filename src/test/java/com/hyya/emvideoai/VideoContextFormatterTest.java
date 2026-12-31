package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.VideoContextSegment;
import com.hyya.emvideoai.support.VideoContextFormatter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VideoContextFormatterTest {

    private final VideoContextFormatter formatter =
            new VideoContextFormatter();

    /**
     * 正常格式化 ASR 和 OCR
     */
    @Test
    void shouldFormatAsrAndOcrTogether() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "今天介绍MySQL事务",
                List.of(
                        new OCRFrame(0, 0, "MySQL事务"),
                        new OCRFrame(1, 5000, "ACID")
                )
        );

        String result = formatter.format(List.of(segment));

        String expected = """
                [00:00:00.000 - 00:00:30.000]
                语音：
                今天介绍MySQL事务

                画面文字：
                [00:00:00.000] MySQL事务
                [00:00:05.000] ACID
                """.stripTrailing();

        assertEquals(expected, result);
    }

    /**
     * 只有 ASR，没有 OCR
     */
    @Test
    void shouldFormatTranscriptOnly() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "今天介绍事务",
                List.of()
        );

        String result = formatter.format(List.of(segment));

        assertEquals("""
                [00:00:00.000 - 00:00:30.000]
                语音：
                今天介绍事务
                """.stripTrailing(), result);

        assertFalse(result.contains("画面文字："));
    }

    /**
     * 保留独立 OCR 片段
     */
    @Test
    void shouldFormatStandaloneOcr() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                65000,
                65000,
                null,
                "",
                List.of(
                        new OCRFrame(0, 65000, "课程总结")
                )
        );

        String result = formatter.format(List.of(segment));

        assertEquals("""
                [00:01:05.000]
                画面文字：
                [00:01:05.000] 课程总结
                """.stripTrailing(), result);

        assertFalse(result.contains("语音："));
    }

    /**
     * 同一片段内重复 OCR 去重，
     * 同时保留所有采样时间
     */
    @Test
    void shouldDeduplicateOcrWithinSameSegment() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "介绍MySQL事务",
                List.of(
                        new OCRFrame(0, 0, "MySQL事务"),
                        new OCRFrame(1, 5000, "MySQL事务"),
                        new OCRFrame(2, 10000, "MySQL事务"),
                        new OCRFrame(3, 15000, "ACID")
                )
        );

        String result = formatter.format(List.of(segment));

        assertEquals("""
                [00:00:00.000 - 00:00:30.000]
                语音：
                介绍MySQL事务

                画面文字：
                [00:00:00.000, 00:00:05.000, 00:00:10.000] MySQL事务
                [00:00:15.000] ACID
                """.stripTrailing(), result);
    }

    /**
     * 不允许跨片段去重
     */
    @Test
    void shouldNotDeduplicateAcrossSegments() {

        VideoContextSegment first = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "第一部分",
                List.of(
                        new OCRFrame(0, 5000, "MySQL事务")
                )
        );

        VideoContextSegment second = new VideoContextSegment(
                1,
                30000,
                60000,
                1,
                "第二部分",
                List.of(
                        new OCRFrame(1, 35000, "MySQL事务")
                )
        );

        String result = formatter.format(
                List.of(first, second)
        );

        assertEquals("""
                [00:00:00.000 - 00:00:30.000]
                语音：
                第一部分

                画面文字：
                [00:00:05.000] MySQL事务

                [00:00:30.000 - 00:01:00.000]
                语音：
                第二部分

                画面文字：
                [00:00:35.000] MySQL事务
                """.stripTrailing(), result);
    }

    /**
     * 保留有效 OCR，过滤空白语音和空白 OCR
     */
    @Test
    void shouldIgnoreBlankText() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "   \n",
                List.of(
                        new OCRFrame(0, 0, ""),
                        new OCRFrame(1, 5000, "  "),
                        new OCRFrame(2, 10000, "  ACID  ")
                )
        );

        String result = formatter.format(List.of(segment));

        assertEquals("""
                [00:00:00.000 - 00:00:30.000]
                画面文字：
                [00:00:10.000] ACID
                """.stripTrailing(), result);

        assertFalse(result.contains("语音："));
        assertFalse(result.contains("[00:00:05.000]"));
    }

    /**
     * 所有内容均为空白
     */
    @Test
    void shouldReturnEmptyStringWhenAllTextBlank() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                " ",
                List.of(
                        new OCRFrame(0, 0, ""),
                        new OCRFrame(1, 5000, " ")
                )
        );

        assertEquals(
                "",
                formatter.format(List.of(segment))
        );
    }

    /**
     * 去除首尾空白，但保留内部空格与换行
     */
    @Test
    void shouldPreserveInternalWhitespace() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "  第一行\n第二行  ",
                List.of(
                        new OCRFrame(
                                0,
                                5000,
                                "  SELECT  *\nFROM users  "
                        )
                )
        );

        String result = formatter.format(List.of(segment));

        assertTrue(result.contains("第一行\n第二行"));
        assertTrue(result.contains("SELECT  *\nFROM users"));
    }

    /**
     * 支持非整秒以及超过一小时的时间戳
     */
    @Test
    void shouldFormatLongTimestampCorrectly() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                3661234,
                3661234,
                null,
                "",
                List.of(
                        new OCRFrame(0, 3661234, "课程总结")
                )
        );

        String result = formatter.format(List.of(segment));

        assertEquals("""
                [01:01:01.234]
                画面文字：
                [01:01:01.234] 课程总结
                """.stripTrailing(), result);
    }

    /**
     * 拒绝非法片段列表
     */
    @Test
    void shouldRejectInvalidSegmentList() {

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(List.of())
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(
                        Arrays.asList((VideoContextSegment) null)
                )
        );
    }

    /**
     * 拒绝非法片段结构
     */
    @Test
    void shouldRejectInvalidSegmentStructure() {

        List<VideoContextSegment> invalidSegments = List.of(

                // 负数时间戳
                new VideoContextSegment(
                        0, -1, 30000, 0, "语音", List.of()
                ),

                // 结束时间小于起始时间
                new VideoContextSegment(
                        0, 30000, 10000, 0, "语音", List.of()
                ),

                // ASR 持续时间为 0
                new VideoContextSegment(
                        0, 10000, 10000, 0, "语音", List.of()
                ),

                // 语音为 null
                new VideoContextSegment(
                        0, 0, 30000, 0, null, List.of()
                ),

                // OCR 列表为 null
                new VideoContextSegment(
                        0, 0, 30000, 0, "语音", null
                )
        );

        for (VideoContextSegment segment : invalidSegments) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> formatter.format(List.of(segment))
            );
        }
    }

    /**
     * 拒绝越界的 OCR 时间戳
     */
    @Test
    void shouldRejectOcrOutsideAsrRange() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "语音内容",
                List.of(
                        new OCRFrame(0, 30000, "ACID")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(List.of(segment))
        );
    }

    /**
     * 拒绝非法 OCR 帧
     */
    @Test
    void shouldRejectInvalidOcrFrame() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "语音内容",
                List.of(
                        new OCRFrame(0, 5000, null)
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(List.of(segment))
        );
    }

    /**
     * 拒绝独立 OCR 时间戳不匹配
     */
    @Test
    void shouldRejectInvalidStandaloneSegment() {

        VideoContextSegment segment = new VideoContextSegment(
                0,
                35000,
                35000,
                null,
                "",
                List.of(
                        new OCRFrame(0, 36000, "ACID")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> formatter.format(List.of(segment))
        );
    }

    /**
     * 格式化不应该修改原始数据
     */
    @Test
    void shouldNotModifyOriginalData() {

        List<OCRFrame> frames = new ArrayList<>(List.of(
                new OCRFrame(0, 0, "  MySQL事务  "),
                new OCRFrame(1, 5000, "MySQL事务"),
                new OCRFrame(2, 10000, "")
        ));

        List<OCRFrame> originalFrames = List.copyOf(frames);

        VideoContextSegment segment = new VideoContextSegment(
                0,
                0,
                30000,
                0,
                "  介绍MySQL事务  ",
                frames
        );

        List<VideoContextSegment> segments =
                new ArrayList<>(List.of(segment));

        String first = formatter.format(segments);
        String second = formatter.format(segments);

        // 多次调用结果一致
        assertEquals(first, second);

        // 原始数据不变
        assertEquals(originalFrames, frames);
        assertEquals(1, segments.size());
        assertEquals("  介绍MySQL事务  ", segment.transcript());
        assertEquals("  MySQL事务  ", frames.get(0).text());

        // 格式化结果正确去重
        assertTrue(first.contains(
                "[00:00:00.000, 00:00:05.000] MySQL事务"
        ));
    }
}