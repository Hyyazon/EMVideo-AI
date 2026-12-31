package com.hyya.emvideoai.domain.dto;

import java.util.List;
import java.util.stream.Collectors;

public record OCRDocument(
        int schemaVersion,
        List<OCRFrame> frames
) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    /**
     * 校验OCR文档
     */
    public static boolean isValid(OCRDocument document) {

        // 校验文档基本结构
        if (document == null
                || document.schemaVersion() != CURRENT_SCHEMA_VERSION
                || document.frames() == null
                || document.frames().isEmpty()) {

            return false;
        }

        long previousTimestampMs = -1;

        List<OCRFrame> frames = document.frames();

        for (int i = 0; i < frames.size(); i++) {

            OCRFrame frame = frames.get(i);

            // 校验帧数据
            if (frame == null
                    || frame.index() != i
                    || frame.timestampMs() < 0
                    || frame.timestampMs() <= previousTimestampMs
                    || frame.text() == null) {

                return false;
            }

            // 更新上一帧的时间戳
            previousTimestampMs = frame.timestampMs();
        }

        return true;
    }

    /**
     * 获取纯文本内容
     */
    public String toPlainText() {

        if (!isValid(this)) {
            throw new IllegalStateException("Invalid OCR document");
        }

        return frames.stream()
                .map(OCRFrame::text)
                .filter(text -> !text.isBlank())
                .map(String::strip)
                .collect(Collectors.joining("\n"));

    }

}
