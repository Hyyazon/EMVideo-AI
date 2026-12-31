package com.hyya.emvideoai.domain.dto;


public record OCRFrame(
        int index,
        long timestampMs,
        String text
) {
}