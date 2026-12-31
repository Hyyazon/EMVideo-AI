package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.VideoContextSegment;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public class VideoContextFormatter {

    public String format(List<VideoContextSegment> segments) {

        // 1. 校验参数
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("片段列表不能为空");
        }

        StringBuilder result = new StringBuilder();

        // 2. 遍历上下文片段
        for (VideoContextSegment segment : segments) {

            // 3. 校验片段结构
            if (segment == null
                    || segment.startMs() < 0
                    || segment.endMs() < segment.startMs()
                    || segment.transcript() == null
                    || segment.ocrFrames() == null) {

                throw new IllegalArgumentException("上下文片段不合法");
            }

            // 判断是否为独立 OCR 片段
            boolean standalone = segment.transcriptIndex() == null;

            if (standalone) {

                if (segment.startMs() != segment.endMs()
                        || !segment.transcript().isBlank()
                        || segment.ocrFrames().size() != 1) {

                    throw new IllegalArgumentException("独立OCR片段不合法");
                }

            } else {

                if (segment.transcriptIndex() < 0
                        || segment.endMs() <= segment.startMs()) {

                    throw new IllegalArgumentException("ASR片段不合法");
                }
            }

            // 4. 判断是否包含有效语音
            boolean hasTranscript = !segment.transcript().isBlank();

            // 5. 对当前片段中的 OCR 文本进行分组
            Map<String, List<Long>> ocrTextMap =
                    new LinkedHashMap<>();

            for (OCRFrame frame : segment.ocrFrames()) {

                // 校验 OCR 帧
                if (frame == null
                        || frame.index() < 0
                        || frame.timestampMs() < 0
                        || frame.text() == null) {

                    throw new IllegalArgumentException("OCR帧不合法");
                }

                // 校验 OCR 帧是否属于当前时间区间
                if (standalone) {

                    if (frame.timestampMs() != segment.startMs()) {
                        throw new IllegalArgumentException("OCR时间戳不匹配");
                    }

                } else {

                    if (frame.timestampMs() < segment.startMs()
                            || frame.timestampMs() >= segment.endMs()) {

                        throw new IllegalArgumentException("OCR帧超出片段范围");
                    }
                }

                String text = frame.text().strip();

                if (text.isBlank()) {
                    continue;
                }

                ocrTextMap
                        .computeIfAbsent(text, key -> new ArrayList<>())
                        .add(frame.timestampMs());
            }

            // 6. 只有语音和画面文字都为空时才跳过
            if (!hasTranscript && ocrTextMap.isEmpty()) {
                continue;
            }

            // 7. 拼接时间标题
            if (!result.isEmpty()) {
                result.append("\n\n");
            }

            result.append("[")
                    .append(formatTimestamp(segment.startMs()));

            if (!standalone) {

                result.append(" - ")
                        .append(formatTimestamp(segment.endMs()));
            }

            result.append("]\n");

            // 8. 拼接语音
            if (hasTranscript) {

                result.append("语音：\n")
                        .append(segment.transcript().strip())
                        .append("\n");
            }

            // 9. 拼接 OCR 文本及对应时间
            if (!ocrTextMap.isEmpty()) {

                if (hasTranscript) {
                    result.append("\n");
                }

                result.append("画面文字：\n");

                for (Map.Entry<String, List<Long>> entry
                        : ocrTextMap.entrySet()) {

                    StringJoiner timestamps = new StringJoiner(", ");

                    for (Long timestamp : entry.getValue()) {
                        timestamps.add(formatTimestamp(timestamp));
                    }

                    result.append("[")
                            .append(timestamps)
                            .append("] ")
                            .append(entry.getKey())
                            .append("\n");
                }
            }

            // 移除当前片段末尾添加的换行符
            result.setLength(result.length() - 1);
        }

        // 10. 返回完整的视频上下文文本
        return result.toString();
    }

    private String formatTimestamp(long timestampMs) {

        if (timestampMs < 0) {
            throw new IllegalArgumentException("时间戳不能为负数");
        }

        long hours = timestampMs / 3_600_000;
        long minutes = timestampMs / 60_000 % 60;
        long seconds = timestampMs / 1_000 % 60;
        long millis = timestampMs % 1_000;

        return String.format(
                Locale.ROOT,
                "%02d:%02d:%02d.%03d",
                hours,
                minutes,
                seconds,
                millis
        );
    }

}