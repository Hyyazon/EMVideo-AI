package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.VideoContextSegment;

import java.util.List;

public interface VideoContextService {

    /**
     * 融合视频语音及视觉上下文
     */
    List<VideoContextSegment> fuse(
            TranscriptDocument transcriptDocument,
            OCRDocument ocrDocument
    );
}