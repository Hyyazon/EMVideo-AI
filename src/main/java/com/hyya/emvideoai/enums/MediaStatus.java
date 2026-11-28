package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public enum MediaStatus {

    UPLOADING(0, "上传中"),
    AVAILABLE(1, "可用"),
    FAILED(2, "上传失败"),
    DELETING(3, "删除中");

    private final int code;
    private final String message;

}
