package com.hyya.emvideoai.config;

import com.hyya.emvideoai.mq.AnalysisTaskMessageListener;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.apache.rocketmq.remoting.protocol.heartbeat.MessageModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
@ConditionalOnProperty(
        prefix = "app.rocketmq",
        name = {"enabled", "consumer-enabled"},
        havingValue = "true"
)
public class RocketMqConsumerConfiguration {

    @Bean(destroyMethod = "shutdown")
    public DefaultMQPushConsumer analysisTaskConsumer(

            AnalysisTaskMessageListener listener,

            @Value("${app.rocketmq.name-server:127.0.0.1:19876}")
            String nameServer,

            @Value("${app.rocketmq.topic:emvideo-analysis-task}")
            String topic,

            @Value("${app.rocketmq.consumer-group}")
            String consumerGroup,

            @Value("${app.rocketmq.consume-threads:3}")
            int consumeThreads,

            @Value("${app.rocketmq.max-reconsume-times:5}")
            int maxReconsumeTimes,

            @Value("${app.rocketmq.consume-timeout-minutes:30}")
            long consumeTimeout

    ) throws MQClientException {

        // 1. 创建消费者
        DefaultMQPushConsumer consumer =
                new DefaultMQPushConsumer(consumerGroup);

        // 2. 连接配置
        consumer.setNamesrvAddr(nameServer);
        consumer.setVipChannelEnabled(false);

        // 3. 设置集群消费模式
        consumer.setMessageModel(MessageModel.CLUSTERING);

        // 4. 首次消费位置
        consumer.setConsumeFromWhere(
                ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET
        );

        // 5. 设置消费线程数
        consumer.setConsumeThreadMin(consumeThreads);
        consumer.setConsumeThreadMax(consumeThreads);

        // 6. 单条消息消费
        consumer.setConsumeMessageBatchMaxSize(1);

        // 7. 消费失败重投及消费超时
        consumer.setMaxReconsumeTimes(maxReconsumeTimes);
        consumer.setConsumeTimeout(consumeTimeout);

        // 8. 订阅 Topic 和 Tag
        consumer.subscribe(topic, "ANALYSIS_TASK");

        // 9. 注册消息监听器
        consumer.registerMessageListener(listener);

        return consumer;
    }

    /**
     * 系统初始化完成后启动消费者
     */
    @Bean
    public ApplicationListener<ApplicationReadyEvent>
    rocketMqConsumerStarter(
            DefaultMQPushConsumer analysisTaskConsumer,
            AnalysisSchedulerState schedulerState
    ) {

        return event -> {

            if (!schedulerState.isReady()) {
                throw new IllegalStateException(
                        "任务调度系统尚未完成初始化"
                );
            }

            try {

                analysisTaskConsumer.start();

                log.info("RocketMQ分析任务消费者启动成功");

            } catch (MQClientException e) {

                throw new IllegalStateException(
                        "RocketMQ分析任务消费者启动失败",
                        e
                );
            }
        };
    }
}