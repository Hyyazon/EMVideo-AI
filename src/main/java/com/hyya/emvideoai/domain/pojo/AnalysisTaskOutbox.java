package com.hyya.emvideoai.domain.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("analysis_task_outbox")
public class AnalysisTaskOutbox {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long taskId;
    private Integer expectedExecutionVersion;
    private Integer status;

    private Integer sendAttemptCount;
    private String sendToken;
    private LocalDateTime leaseExpireTime;
    private LocalDateTime nextSendTime;

    private String lastError;
    private LocalDateTime sendTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

}
