
package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum AnalysisTaskStageCode {

    AUDIO_EXTRACTION(1, "音频提取"),

    ASR(2, "语音转录"),

    LLM_ANALYSIS(3, "内容分析"),

    OCR(4, "画面文字识别");

    private final int code;

    private final String description;
}
