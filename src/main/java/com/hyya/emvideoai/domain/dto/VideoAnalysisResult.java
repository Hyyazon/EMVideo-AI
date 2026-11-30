package com.hyya.emvideoai.domain.dto;

public record VideoAnalysisResult(
        Long mediaId,
        String transcript,
        VideoSummary summary
) {
}