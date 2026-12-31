package com.hyya.emvideoai.domain.dto;

public record TranscriptSegment(
        int index,
        long startMs,
        long endMs,
        String text
) {
}