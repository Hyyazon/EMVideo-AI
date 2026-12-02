package com.hyya.emvideoai.domain.vo;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class AnalysisTaskListVO {

    private Long id;

    private Long mediaId;

    private Integer status;

    private Integer stage;

    private Integer retryCount;

    private Integer recoveryCount;

    private Boolean retryable;

    private Integer errorCode;

    private String errorMessage;

    private LocalDateTime startTime;

    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}