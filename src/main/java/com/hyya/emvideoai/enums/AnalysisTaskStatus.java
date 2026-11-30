package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum AnalysisTaskStatus {
    QUEUED(0, "等待执行"),
    RUNNING(1, "正在执行"),
    FAILED(2, "分析失败"),
    SUCCESS(3, "分析成功");

    private final int code;
    private final String description;

}
