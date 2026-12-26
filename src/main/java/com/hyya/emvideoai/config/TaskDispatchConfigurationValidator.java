package com.hyya.emvideoai.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TaskDispatchConfigurationValidator {

    public TaskDispatchConfigurationValidator(

            @Value("${app.task.dispatch-mode:database}")
            String dispatchMode,

            @Value("${app.rocketmq.enabled:false}")
            boolean rocketMqEnabled,

            @Value("${app.rocketmq.publisher-enabled:false}")
            boolean publisherEnabled,

            @Value("${app.rocketmq.consumer-enabled:false}")
            boolean consumerEnabled,

            @Value("${app.scheduling.enabled:true}")
            boolean schedulingEnabled

    ) {

        // 1. 检查调度模式
        if (!"database".equals(dispatchMode)
                && !"rocketmq".equals(dispatchMode)) {

            throw new IllegalStateException(
                    "不支持的任务调度模式：" + dispatchMode
            );
        }

        // 2. 检查数据库轮询模式
        if ("database".equals(dispatchMode)) {

            if (publisherEnabled || consumerEnabled) {

                throw new IllegalStateException(
                        "数据库调度模式下禁止开启MQ业务发布器或消费者"
                );
            }

            return;
        }

        // 3. 检查 RocketMQ 模式
        if (!rocketMqEnabled
                || !publisherEnabled
                || !consumerEnabled) {

            throw new IllegalStateException(
                    "RocketMQ调度模式要求开启MQ、Publisher和Consumer"
            );
        }

        // 4. 检查全局定时任务配置
        if (!schedulingEnabled) {

            throw new IllegalStateException(
                    "RocketMQ调度模式要求开启全局定时任务"
            );
        }
    }
}