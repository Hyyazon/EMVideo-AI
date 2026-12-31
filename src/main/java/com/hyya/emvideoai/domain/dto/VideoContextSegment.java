package com.hyya.emvideoai.domain.dto;

import java.util.List;

public record VideoContextSegment(
        int index,
        long startMs,
        long endMs,
        Integer transcriptIndex,
        String transcript,
        List<OCRFrame> ocrFrames
) {
}