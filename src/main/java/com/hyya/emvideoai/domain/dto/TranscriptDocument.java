package com.hyya.emvideoai.domain.dto;

import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;

import java.util.List;
import java.util.stream.Collectors;

public record TranscriptDocument(

        int schemaVersion,

        List<TranscriptSegment> segments

) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    /**
     * 校验转换结果
     * @param document 转换结果
     * @return 是否有效
     */
    public static boolean isValid(
            TranscriptDocument document
    ) {
        // 输入校验
        if(document == null
                || document.schemaVersion() != TranscriptDocument.CURRENT_SCHEMA_VERSION
                || document.segments() == null || document.segments().isEmpty()
        ){
            return false;
        }

        // 分段校验
        List<TranscriptSegment> transcriptSegments = document.segments();

        // 前一个分段的结束时间
        long previousEndMs = 0;
        boolean hasText = false;

        for(int i = 0;i < transcriptSegments.size();i++) {
            TranscriptSegment segment = transcriptSegments.get(i);

            // 校验片段基础信息
            if(segment == null
                    || segment.index() != i
                    || segment.startMs() < 0
                    || segment.endMs() < 0
                    || segment.endMs() <= segment.startMs()
                    || segment.text() == null
            ) {
                return false;
            }

            // 校验片段是否相邻
            if (segment.startMs() < previousEndMs) {
                return false;
            }

            // 记录是否存在有效文本
            if (!segment.text().isBlank()) {
                hasText = true;
            }

            // 更新上一个片段的结束时间
            previousEndMs = segment.endMs();

        }

       return hasText;

    }

    /**
     * 转换为纯文本
     * @return 纯文本
     */
    public String toPlainText() {

        if (!isValid(this)) {
            throw new IllegalStateException("转录文档不合法");
        }

        return segments.stream()
                .map(TranscriptSegment::text)
                .filter(text -> !text.isBlank())
                .map(String::strip)
                .collect(Collectors.joining("\n"));
    }

}