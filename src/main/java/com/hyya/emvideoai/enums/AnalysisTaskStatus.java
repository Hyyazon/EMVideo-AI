package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum AnalysisTaskStatus {
    QUEUED(0, "等待执行"),
    RUNNING(1, "正在执行"),
    SUCCESS(2, "分析成功"),
    FAILED(3, "分析失败");

    private final int code;
    private final String description;

}
