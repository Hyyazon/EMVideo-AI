package com.hyya.emvideoai.domain.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Schema(description = "媒体资源信息")
public class MediaVO {

    @Schema(description = "媒体ID")
    private Long id;

    @Schema(description = "媒体名称")
    private String mediaName;

    @Schema(description = "文件大小，单位字节")
    private Long fileSize;

    @Schema(description = "媒体内容类型")
    private String contentType;

    @Schema(description = "视频时长，单位毫秒", nullable = true)
    private Long durationMs;

    @Schema(description = "资源状态")
    private Integer status;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}