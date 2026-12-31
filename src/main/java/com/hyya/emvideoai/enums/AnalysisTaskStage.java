package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum AnalysisTaskStage {

    PENDING(0, "等待处理"),

    AUDIO_EXTRACTION(1, "音频提取"),

    TRANSCRIBING(2, "语音转录"),

    SUMMARIZING(3, "内容分析"),

    COMPLETED(4, "分析完成"),

    OCR_RECOGNIZING(5, "画面文字识别");

    private final int code;

    private final String description;
}
