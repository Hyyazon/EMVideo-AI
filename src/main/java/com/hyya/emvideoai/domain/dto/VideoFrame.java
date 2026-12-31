package com.hyya.emvideoai.domain.dto;

import java.nio.file.Path;

public record VideoFrame(
        int index,
        Path imagePath,
        long timestampMs
) {
}