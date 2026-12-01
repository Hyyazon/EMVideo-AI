package com.hyya.emvideoai.domain.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;


@Data
@TableName("analysis_task")

public class AnalysisTask {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long mediaId;

    private Long userId;

    private Integer status;

    private Integer stage;

    private Integer retryCount;

    private Integer recoveryCount;

    private Integer executionVersion;

    private String transcript;

    private String resultJson;

    private String asrModel;

    private String llmModel;

    private Integer errorCode;

    private String errorMessage;

    private LocalDateTime startTime;

    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}

