package com.hyya.emvideoai.mq;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.AnalysisTaskMessage;
import org.apache.rocketmq.client.exception.MQBrokerException;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.remoting.exception.RemotingException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@ConditionalOnProperty(
        prefix = "app.rocketmq",
        name = "enabled",
        havingValue = "true"
)
public class AnalysisTaskMessageProducer {

    private final DefaultMQProducer producer;

    private final ObjectMapper objectMapper;

    private final String topic;

    public AnalysisTaskMessageProducer(
            DefaultMQProducer producer,
            ObjectMapper objectMapper,
            @Value("${app.rocketmq.topic}") String topic
    ) {
        this.producer = producer;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }

    public SendResult send(AnalysisTaskMessage taskMessage)
            throws JsonProcessingException,
            MQClientException,
            RemotingException,
            MQBrokerException,
            InterruptedException {

        // 1. 校验消息参数
        if (taskMessage == null
                || taskMessage.eventId() == null
                || taskMessage.eventId() <= 0
                || taskMessage.taskId() == null
                || taskMessage.taskId() <= 0
                || taskMessage.expectedExecutionVersion() == null
                || taskMessage.expectedExecutionVersion() < 0
                || !Objects.equals(taskMessage.schemaVersion(), 1)) {

            throw new IllegalArgumentException("任务消息参数不合法");
        }

        // 2. 将业务消息序列化为字节数组
        byte[] body = objectMapper.writeValueAsBytes(taskMessage);

        // 3. 构造 RocketMQ 消息
        Message message = new Message(
                topic,
                "ANALYSIS_TASK",
                String.valueOf(taskMessage.eventId()),
                body
        );

        // 4. 同步发送消息
        SendResult result = producer.send(message);

        // 5. 校验发送结果
        if (result == null
                || result.getSendStatus() != SendStatus.SEND_OK) {

            throw new IllegalStateException(
                    "任务消息未获得成功发送确认，eventId="
                            + taskMessage.eventId()
            );
        }

        return result;
    }
}