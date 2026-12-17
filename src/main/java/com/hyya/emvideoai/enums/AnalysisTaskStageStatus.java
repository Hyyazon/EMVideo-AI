
package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum AnalysisTaskStageStatus {

    PENDING(0, "等待执行"),

    RUNNING(1, "正在执行"),

    SUCCESS(2, "执行成功"),

    FAILED(3, "执行失败");

    private final int code;

    private final String description;
}
