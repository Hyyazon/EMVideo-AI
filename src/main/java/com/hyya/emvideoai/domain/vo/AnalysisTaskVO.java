package com.hyya.emvideoai.domain.vo;

import com.hyya.emvideoai.domain.dto.VideoSummary;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class AnalysisTaskVO {

    private Long id;

    private Long mediaId;

    private Integer status;

    private Integer stage;

    private Integer retryCount;

    private Integer recoveryCount;

    private Boolean retryable;

    private String transcript;

    private VideoSummary result;

    private Integer errorCode;

    private String errorMessage;

    private String asrModel;

    private String llmModel;

    private LocalDateTime startTime;

    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
