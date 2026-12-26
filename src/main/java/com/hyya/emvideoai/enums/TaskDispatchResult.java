package com.hyya.emvideoai.enums;

public enum TaskDispatchResult {

    // 任务已被领取并由业务执行机制接管
    ACCEPTED,

    // 历史消息、重复消息或任务已不存在
    OBSOLETE,

    // 暂时无法处理，需要重新投递
    RETRY_LATER

}