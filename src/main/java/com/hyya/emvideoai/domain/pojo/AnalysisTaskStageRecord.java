
package com.hyya.emvideoai.domain.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("analysis_task_stage")
public class AnalysisTaskStageRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Integer stageCode;

    private Integer status;

    // 执行控制
    private Integer attemptCount;

    private Integer executionVersion;

    private String attemptId;

    // 输入指纹
    private String inputFingerprint;

    // 输出文件
    private String outputObjectKey;

    private String outputSha256;

    private Long outputSize;

    // 异常信息
    private Integer errorCode;

    private String errorMessage;

    // 执行时间
    private LocalDateTime startTime;

    private LocalDateTime finishTime;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
