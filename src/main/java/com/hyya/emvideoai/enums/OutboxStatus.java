package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

@AllArgsConstructor
@Getter
public enum OutboxStatus {
    WAITING(0, "等待"),
    SENDING(1, "发送中"),
    SENT(2, "已发送"),
    DEAD(3, "死信");

    private final int code;
    private final String description;
}
