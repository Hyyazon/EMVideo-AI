package com.hyya.emvideoai.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.AnalysisTaskMessage;
import com.hyya.emvideoai.enums.TaskDispatchResult;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyContext;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.common.message.MessageExt;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/**
 * 分析任务消息监听器：解析消息、调用 Worker、返回消费结果
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisTaskMessageListener
        implements MessageListenerConcurrently {

    private final ObjectMapper objectMapper;

    private final AnalysisTaskWorker analysisTaskWorker;

    private final AnalysisSchedulerState schedulerState;

    private static final Integer SUPPORTED_SCHEMA_VERSION = 1;

    @Override
    public ConsumeConcurrentlyStatus consumeMessage(
            List<MessageExt> messages,
            ConsumeConcurrentlyContext context
    ) {

        // 1. 检查系统是否已经完成初始化
        if (!schedulerState.isReady()) {
            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
        }

        // 2. 当前采用单条消息消费模式
        if (messages == null || messages.size() != 1
                || messages.get(0) == null) {

            log.warn("消费消息批次不合法");

            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
        }

        MessageExt messageExt = messages.get(0);

        try {

            // 3. JSON 反序列化
            AnalysisTaskMessage message =
                    objectMapper.readValue(
                            messageExt.getBody(),
                            AnalysisTaskMessage.class
                    );

            // 4. 校验消息
            validateMessage(message);

            // 5. 执行任务
            TaskDispatchResult result =
                    analysisTaskWorker.executeTaskByMessage(
                            message.taskId(),
                            message.expectedExecutionVersion()
                    );

            // 记录消息消费结果，便于链路追踪和问题排查
            log.info(
                    "消息消费结果，msgId={}, eventId={}, taskId={}, " +
                            "expectedExecutionVersion={}, result={}",
                    messageExt.getMsgId(),
                    message.eventId(),
                    message.taskId(),
                    message.expectedExecutionVersion(),
                    result
            );

            // 6. 根据执行结果决定消费结果
            return switch (result) {

                case ACCEPTED, OBSOLETE ->
                        ConsumeConcurrentlyStatus.CONSUME_SUCCESS;

                case RETRY_LATER ->
                        ConsumeConcurrentlyStatus.RECONSUME_LATER;
            };

        } catch (Exception e) {

            log.error(
                    "分析任务消息消费异常，msgId={}, reconsumeTimes={}",
                    messageExt.getMsgId(),
                    messageExt.getReconsumeTimes(),
                    e
            );

            return ConsumeConcurrentlyStatus.RECONSUME_LATER;
        }
    }

    /**
     * 校验分析任务消息
     */
    private void validateMessage(AnalysisTaskMessage message) {

        if (message == null
                || message.eventId() == null
                || message.eventId() <= 0
                || message.taskId() == null
                || message.taskId() <= 0
                || message.expectedExecutionVersion() == null
                || message.expectedExecutionVersion() < 0) {

            throw new IllegalArgumentException("分析任务消息参数不合法");
        }

        if (!Objects.equals(
                message.schemaVersion(),
                SUPPORTED_SCHEMA_VERSION
        )) {

            throw new IllegalArgumentException("不支持的消息结构版本");
        }
    }
}