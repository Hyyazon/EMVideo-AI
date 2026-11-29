package com.hyya.emvideoai.infrastructure.media;

public record MediaMetadata(
        long durationMs,
        String formatName,
        boolean hasVideo,
        boolean hasAudio
) {
}