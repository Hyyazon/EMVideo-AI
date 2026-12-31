package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.domain.dto.VideoContextSegment;
import com.hyya.emvideoai.service.impl.VideoContextServiceImpl;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class VideoContextServiceTest {

    private final VideoContextServiceImpl contextService =
            new VideoContextServiceImpl();

    /**
     * 构造ASR文档
     */
    private TranscriptDocument transcript(
            TranscriptSegment... segments
    ) {

        return new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                List.of(segments)
        );
    }

    /**
     * 构造OCR文档
     */
    private OCRDocument ocr(OCRFrame... frames) {

        return new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of(frames)
        );
    }

    /**
     * 校验原始数据没有丢失或重复
     */
    private void assertDataPreserved(
            TranscriptDocument transcriptDocument,
            OCRDocument ocrDocument,
            List<VideoContextSegment> result
    ) {

        // 1. 校验融合后的序号连续
        for (int i = 0; i < result.size(); i++) {

            assertEquals(i, result.get(i).index());
        }

        // 2. 提取所有OCR帧
        List<OCRFrame> actualFrames = result.stream()
                .flatMap(segment -> segment.ocrFrames().stream())
                .toList();

        // 校验内容、顺序及数量完全一致
        assertEquals(
                ocrDocument.frames(),
                actualFrames
        );

        // 3. 还原原始ASR片段
        List<TranscriptSegment> actualSegments = result.stream()
                .filter(segment ->
                        Objects.nonNull(segment.transcriptIndex())
                )
                .map(segment ->
                        new TranscriptSegment(
                                segment.transcriptIndex(),
                                segment.startMs(),
                                segment.endMs(),
                                segment.transcript()
                        )
                )
                .toList();

        assertEquals(
                transcriptDocument.segments(),
                actualSegments
        );
    }

    /**
     * 1. 正常融合多个ASR片段与OCR帧
     */
    @Test
    void shouldFuseContextSuccessfully() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 0L, 10000L, "介绍MySQL"
                ),
                new TranscriptSegment(
                        1, 10000L, 20000L, "介绍事务"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 0L, "MySQL"),
                new OCRFrame(1, 5000L, "数据库"),
                new OCRFrame(2, 10000L, "事务"),
                new OCRFrame(3, 15000L, "ACID")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(2, result.size());

        VideoContextSegment first = result.get(0);

        assertEquals("介绍MySQL", first.transcript());

        assertEquals(
                ocrDocument.frames().subList(0, 2),
                first.ocrFrames()
        );

        VideoContextSegment second = result.get(1);

        assertEquals("介绍事务", second.transcript());

        assertEquals(
                ocrDocument.frames().subList(2, 4),
                second.ocrFrames()
        );

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 2. 验证左闭右开区间
     */
    @Test
    void shouldRespectTimeBoundaries() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 0L, 10048L, "第一段"
                ),
                new TranscriptSegment(
                        1, 10048L, 20032L, "第二段"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 10047L, "A"),
                new OCRFrame(1, 10048L, "B"),
                new OCRFrame(2, 20031L, "C"),
                new OCRFrame(3, 20032L, "D")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(3, result.size());

        // 10047属于第一个ASR片段
        assertEquals(
                List.of(ocrDocument.frames().get(0)),
                result.get(0).ocrFrames()
        );

        // 10048和20031属于第二个ASR片段
        assertEquals(
                List.of(
                        ocrDocument.frames().get(1),
                        ocrDocument.frames().get(2)
                ),
                result.get(1).ocrFrames()
        );

        // 20032不属于第二个ASR片段
        VideoContextSegment standalone = result.get(2);

        assertNull(standalone.transcriptIndex());

        assertEquals("", standalone.transcript());

        assertEquals(20032L, standalone.startMs());

        assertEquals(20032L, standalone.endMs());

        assertEquals(
                List.of(ocrDocument.frames().get(3)),
                standalone.ocrFrames()
        );

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 3. 处理ASR之前、间隔中、之后的多个独立OCR帧
     */
    @Test
    void shouldPreserveMultipleStandaloneFrames() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 10000L, 20000L, "第一段"
                ),
                new TranscriptSegment(
                        1, 30000L, 40000L, "第二段"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 0L, "开场一"),
                new OCRFrame(1, 5000L, "开场二"),
                new OCRFrame(2, 10000L, "第一段画面"),
                new OCRFrame(3, 20000L, "间隔一"),
                new OCRFrame(4, 25000L, "间隔二"),
                new OCRFrame(5, 30000L, "第二段画面"),
                new OCRFrame(6, 40000L, "总结一"),
                new OCRFrame(7, 45000L, "总结二")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(8, result.size());

        // 两个开场独立帧
        assertNull(result.get(0).transcriptIndex());
        assertNull(result.get(1).transcriptIndex());

        // 第一个ASR片段
        assertEquals(
                Integer.valueOf(0),
                result.get(2).transcriptIndex()
        );

        // 两个间隔独立帧
        assertNull(result.get(3).transcriptIndex());
        assertNull(result.get(4).transcriptIndex());

        // 第二个ASR片段
        assertEquals(
                Integer.valueOf(1),
                result.get(5).transcriptIndex()
        );

        // 两个结尾独立帧
        assertNull(result.get(6).transcriptIndex());
        assertNull(result.get(7).transcriptIndex());

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 4. ASR区间内没有任何OCR帧
     */
    @Test
    void shouldPreserveAsrWithoutMatchedOcr() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 10000L, 20000L, "只有语音内容"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 0L, "开场"),
                new OCRFrame(1, 25000L, "结束")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(3, result.size());

        VideoContextSegment asrSegment = result.get(1);

        assertEquals(
                "只有语音内容",
                asrSegment.transcript()
        );

        assertTrue(asrSegment.ocrFrames().isEmpty());

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 5. 保留空白及重复OCR内容
     */
    @Test
    void shouldPreserveBlankAndRepeatedFrames() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 0L, 30000L, "MySQL事务介绍"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 0L, "MySQL"),
                new OCRFrame(1, 5000L, "MySQL"),
                new OCRFrame(2, 10000L, ""),
                new OCRFrame(3, 15000L, "MySQL")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(1, result.size());

        assertEquals(4, result.getFirst().ocrFrames().size());

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 6. 最小合法输入
     */
    @Test
    void shouldFuseSingleSegmentAndFrame() {

        TranscriptDocument transcriptDocument = transcript(
                new TranscriptSegment(
                        0, 0L, 1000L, "测试语音"
                )
        );

        OCRDocument ocrDocument = ocr(
                new OCRFrame(0, 0L, "测试文字")
        );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(1, result.size());

        assertEquals(
                1,
                result.getFirst().ocrFrames().size()
        );

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }

    /**
     * 7. 非法输入文档
     */
    @Test
    void shouldRejectInvalidDocuments() {

        TranscriptDocument validTranscript = transcript(
                new TranscriptSegment(
                        0, 0L, 10000L, "测试"
                )
        );

        OCRDocument validOcr = ocr(
                new OCRFrame(0, 0L, "测试")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> contextService.fuse(null, validOcr)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> contextService.fuse(validTranscript, null)
        );

        TranscriptDocument invalidTranscript =
                new TranscriptDocument(
                        TranscriptDocument.CURRENT_SCHEMA_VERSION,
                        List.of()
                );

        OCRDocument invalidOcr = new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of()
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> contextService.fuse(
                        invalidTranscript,
                        validOcr
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> contextService.fuse(
                        validTranscript,
                        invalidOcr
                )
        );
    }

    /**
     * 8. 不修改原始文档，并保护融合后的OCR列表
     */
    @Test
    void shouldPreserveOriginalDocuments() {

        List<TranscriptSegment> segments =
                new ArrayList<>(List.of(
                        new TranscriptSegment(
                                0, 0L, 10000L, "语音"
                        )
                ));

        List<OCRFrame> frames =
                new ArrayList<>(List.of(
                        new OCRFrame(0, 0L, "文字一"),
                        new OCRFrame(1, 5000L, "文字二")
                ));

        List<TranscriptSegment> originalSegments =
                List.copyOf(segments);

        List<OCRFrame> originalFrames =
                List.copyOf(frames);

        TranscriptDocument transcriptDocument =
                new TranscriptDocument(
                        TranscriptDocument.CURRENT_SCHEMA_VERSION,
                        segments
                );

        OCRDocument ocrDocument =
                new OCRDocument(
                        OCRDocument.CURRENT_SCHEMA_VERSION,
                        frames
                );

        List<VideoContextSegment> result =
                contextService.fuse(
                        transcriptDocument,
                        ocrDocument
                );

        assertEquals(originalSegments, segments);

        assertEquals(originalFrames, frames);

        assertThrows(
                UnsupportedOperationException.class,
                () -> result.getFirst().ocrFrames().clear()
        );

        assertDataPreserved(
                transcriptDocument,
                ocrDocument,
                result
        );
    }
}