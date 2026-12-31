package com.hyya.emvideoai.domain.dto;

import java.nio.file.Path;

public record AudioSegment(
        int index,
        Path audioPath,
        long startMs,
        long endMs
) {
}