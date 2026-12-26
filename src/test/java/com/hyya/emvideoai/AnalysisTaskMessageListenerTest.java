package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.AnalysisTaskMessage;
import com.hyya.emvideoai.enums.TaskDispatchResult;
import com.hyya.emvideoai.mq.AnalysisTaskMessageListener;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.common.message.MessageExt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskMessageListenerTest {

    @Mock
    private AnalysisTaskWorker analysisTaskWorker;

    @Mock
    private AnalysisSchedulerState schedulerState;

    private ObjectMapper objectMapper;

    private AnalysisTaskMessageListener listener;

    private static final Long EVENT_ID = 100L;

    private static final Long TASK_ID = 200L;

    private static final Integer EXPECTED_VERSION = 2;

    @BeforeEach
    void setUp() {

        objectMapper = new ObjectMapper();

        listener = new AnalysisTaskMessageListener(
                objectMapper,
                analysisTaskWorker,
                schedulerState
        );
    }

    /**
     * 构造合法的 RocketMQ 消息
     */
    private MessageExt createValidMessage() throws Exception {

        AnalysisTaskMessage message = new AnalysisTaskMessage(
                EVENT_ID,
                TASK_ID,
                EXPECTED_VERSION,
                1
        );

        String json = objectMapper.writeValueAsString(message);

        return createMessage(json);
    }

    /**
     * 将 JSON 包装为 RocketMQ 消息
     */
    private MessageExt createMessage(String json) {

        MessageExt messageExt = new MessageExt();

        messageExt.setMsgId("test-message-001");

        messageExt.setBody(
                json.getBytes(StandardCharsets.UTF_8)
        );

        return messageExt;
    }

    /**
     * 验证 Worker 返回结果与 MQ 消费结果的映射
     */
    @ParameterizedTest
    // 可以让同一个测试方法执行三次，每次传入不同的参数
    @CsvSource({
            "ACCEPTED, CONSUME_SUCCESS",
            "OBSOLETE, CONSUME_SUCCESS",
            "RETRY_LATER, RECONSUME_LATER"
    })
    void shouldMapDispatchResult(
            TaskDispatchResult dispatchResult,
            ConsumeConcurrentlyStatus expectedStatus
    ) throws Exception {

        when(schedulerState.isReady())
                .thenReturn(true);

        when(analysisTaskWorker.executeTaskByMessage(
                TASK_ID,
                EXPECTED_VERSION
        )).thenReturn(dispatchResult);

        ConsumeConcurrentlyStatus result =
                listener.consumeMessage(
                        List.of(createValidMessage()),
                        null
                );

        assertEquals(expectedStatus, result);

        verify(analysisTaskWorker).executeTaskByMessage(
                TASK_ID,
                EXPECTED_VERSION
        );
    }

    /**
     * Worker 执行异常时要求 MQ 重新投递
     */
    @Test
    void shouldRetryWhenWorkerThrowsException() throws Exception {

        when(schedulerState.isReady())
                .thenReturn(true);

        when(analysisTaskWorker.executeTaskByMessage(
                TASK_ID,
                EXPECTED_VERSION
        )).thenThrow(
                new RuntimeException("模拟数据库异常")
        );

        ConsumeConcurrentlyStatus result =
                listener.consumeMessage(
                        List.of(createValidMessage()),
                        null
                );

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                result
        );
    }

    /**
     * 非法消息不允许进入 Worker
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "invalid-json",
            "null",
            "{}",
            """
            {"eventId":0,"taskId":200,
             "expectedExecutionVersion":2,"schemaVersion":1}
            """,
            """
            {"eventId":100,"taskId":0,
             "expectedExecutionVersion":2,"schemaVersion":1}
            """,
            """
            {"eventId":100,"taskId":200,
             "expectedExecutionVersion":-1,"schemaVersion":1}
            """,
            """
            {"eventId":100,"taskId":200,
             "expectedExecutionVersion":2,"schemaVersion":2}
            """,
            """
            {"eventId":100,"taskId":200,
             "expectedExecutionVersion":2}
            """
    })
    void shouldRetryInvalidMessage(String json) {

        when(schedulerState.isReady())
                .thenReturn(true);

        ConsumeConcurrentlyStatus result =
                listener.consumeMessage(
                        List.of(createMessage(json)),
                        null
                );

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                result
        );

        verifyNoInteractions(analysisTaskWorker);
    }

    /**
     * 系统未初始化完成时禁止领取任务
     */
    @Test
    void shouldRetryWhenSchedulerIsNotReady() throws Exception {

        when(schedulerState.isReady())
                .thenReturn(false);

        ConsumeConcurrentlyStatus result =
                listener.consumeMessage(
                        List.of(createValidMessage()),
                        null
                );

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                result
        );

        verifyNoInteractions(analysisTaskWorker);
    }

    /**
     * 验证单条消息消费模式
     */
    @Test
    void shouldRejectInvalidMessageBatch() throws Exception {

        when(schedulerState.isReady())
                .thenReturn(true);

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                listener.consumeMessage(List.of(), null)
        );

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                listener.consumeMessage(null, null)
        );

        assertEquals(
                ConsumeConcurrentlyStatus.RECONSUME_LATER,
                listener.consumeMessage(
                        List.of(
                                createValidMessage(),
                                createValidMessage()
                        ),
                        null
                )
        );

        verifyNoInteractions(analysisTaskWorker);
    }
}