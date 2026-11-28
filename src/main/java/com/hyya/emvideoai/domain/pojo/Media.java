package com.hyya.emvideoai.domain.pojo;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("media")
public class Media {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private String mediaName;

    private String objectKey;

    private Long fileSize;

    private String contentType;

    private Long durationMs;

    private String fileHash;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
