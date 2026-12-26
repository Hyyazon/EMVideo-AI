package com.hyya.emvideoai.config;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "app.rocketmq",
        name = "enabled",
        havingValue = "true"
)
public class RocketMqConfiguration {

    @Bean(initMethod = "start", destroyMethod = "shutdown")
    public DefaultMQProducer rocketMqProducer(
            @Value("${app.rocketmq.name-server}")
            String nameServer,

            @Value("${app.rocketmq.producer-group}")
            String producerGroup,

            @Value("${app.rocketmq.send-timeout-ms}")
            int sendTimeoutMs
    ) {

        DefaultMQProducer producer =
                new DefaultMQProducer(producerGroup);

        // 设置 NameServer 地址
        producer.setNamesrvAddr(nameServer);

        // 设置同步发送超时时间
        producer.setSendMsgTimeout(sendTimeoutMs);

        // 关闭客户端同步发送自动重试
        producer.setRetryTimesWhenSendFailed(0);

        // 关闭VIP通道，直接访问Broker的普通监听端口
        producer.setVipChannelEnabled(false);

        return producer;
    }
}