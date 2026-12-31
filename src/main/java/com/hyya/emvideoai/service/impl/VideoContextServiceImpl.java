package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.domain.dto.VideoContextSegment;
import com.hyya.emvideoai.service.VideoContextService;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class VideoContextServiceImpl
        implements VideoContextService {

    /**
     * 融合视频语音及视觉上下文
     */
    @Override
    public List<VideoContextSegment> fuse(
            TranscriptDocument transcriptDocument,
            OCRDocument ocrDocument
    ) {

        // 1. 校验两个文档
        if (!TranscriptDocument.isValid(transcriptDocument)
                || !OCRDocument.isValid(ocrDocument)) {

            throw new IllegalArgumentException(
                    "上下文文档不合法"
            );
        }

        // 2. 获取数据列表
        List<TranscriptSegment> transcriptSegments =
                transcriptDocument.segments();

        List<OCRFrame> ocrFrames =
                new ArrayList<>(ocrDocument.frames());

        // 3. 构造结果列表
        List<VideoContextSegment> result =
                new ArrayList<>();

        // 4. OCR指针
        int ocrIndex = 0;

        // 5. 遍历ASR片段
        for (TranscriptSegment segment : transcriptSegments) {

            // 处理早于当前ASR起始时间的独立OCR帧
            while (ocrIndex < ocrFrames.size()
                    && ocrFrames.get(ocrIndex).timestampMs() < segment.startMs()){
                result.add(
                        createStandaloneSegment(
                                result.size(),
                                ocrFrames.get(ocrIndex)
                        )
                );
                ocrIndex++;
            }

            // 收集属于当前ASR时间区间的OCR帧
            List<OCRFrame> ocrFramesInSegment = new ArrayList<>();
            while (ocrIndex < ocrFrames.size()
                    && ocrFrames.get(ocrIndex).timestampMs() < segment.endMs()) {
                ocrFramesInSegment.add(ocrFrames.get(ocrIndex));
                ocrIndex++;
            }

            // 构建VideoContextSegment
            result.add(
                    new VideoContextSegment(
                            result.size(),
                            segment.startMs(),
                            segment.endMs(),
                            segment.index(),
                            segment.text(),
                            List.copyOf(ocrFramesInSegment)
                    )
            );

        }

        // 处理剩余没有匹配到ASR区间的OCR帧
        while (ocrIndex < ocrFrames.size()) {
            result.add(
                    createStandaloneSegment(
                            result.size(),
                            ocrFrames.get(ocrIndex)
                    )
            );
            ocrIndex++;
        }

        return result;
    }

    /**
     * 创建独立的视频上下文片段
     */
    private VideoContextSegment createStandaloneSegment(
            int index,
            OCRFrame frame
    ) {

        return new VideoContextSegment(
                index,
                frame.timestampMs(),
                frame.timestampMs(),
                null,
                "",
                List.of(frame)
        );
    }

}