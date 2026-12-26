package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.AnalysisTaskMessage;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.mq.AnalysisTaskMessageProducer;
import com.hyya.emvideoai.scheduler.AnalysisTaskOutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AnalysisTaskOutboxPublisherTest {

    private AnalysisTaskOutboxMapper outboxMapper;

    private AnalysisTaskMessageProducer messageProducer;

    private AnalysisTaskOutboxPublisher publisher;

    @BeforeEach
    void setUp() {

        outboxMapper = mock(AnalysisTaskOutboxMapper.class);

        messageProducer = mock(AnalysisTaskMessageProducer.class);

        publisher = new AnalysisTaskOutboxPublisher(
                outboxMapper,
                messageProducer
        );
    }

    private AnalysisTaskOutbox createEvent() {

        AnalysisTaskOutbox event = new AnalysisTaskOutbox();

        event.setId(100L);
        event.setTaskId(25L);
        event.setExpectedExecutionVersion(2);
        event.setStatus(0);
        event.setSendAttemptCount(0);

        return event;
    }

    private void mockClaimSuccess(AnalysisTaskOutbox event) {

        when(outboxMapper.selectPendingEvents(20, 5))
                .thenReturn(List.of(event));

        when(outboxMapper.claimEvent(
                eq(event.getId()),
                anyString(),
                eq(30),
                eq(5)
        )).thenReturn(1);
    }

    @Test
    void shouldPublishEventSuccessfully() throws Exception {

        AnalysisTaskOutbox event = createEvent();

        mockClaimSuccess(event);

        when(outboxMapper.markSent(eq(100L), anyString()))
                .thenReturn(1);

        publisher.publishPendingEvents();

        // 捕获抢占时使用的令牌
        ArgumentCaptor<String> tokenCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(outboxMapper).claimEvent(
                eq(100L),
                tokenCaptor.capture(),
                eq(30),
                eq(5)
        );

        // 验证实际发送的消息
        verify(messageProducer).send(
                new AnalysisTaskMessage(100L, 25L, 2, 1)
        );

        // 验证成功结算时使用同一个令牌
        verify(outboxMapper).markSent(
                100L,
                tokenCaptor.getValue()
        );
    }

    @Test
    void shouldNotSendWhenClaimFails() {

        AnalysisTaskOutbox event = createEvent();

        when(outboxMapper.selectPendingEvents(20, 5))
                .thenReturn(List.of(event));

        when(outboxMapper.claimEvent(
                eq(100L),
                anyString(),
                eq(30),
                eq(5)
        )).thenReturn(0);

        publisher.publishPendingEvents();

        verifyNoInteractions(messageProducer);

        verify(outboxMapper, never())
                .markSent(anyLong(), anyString());
    }

    @Test
    void shouldRetryWhenSendFails() throws Exception {

        AnalysisTaskOutbox event = createEvent();

        mockClaimSuccess(event);

        when(messageProducer.send(any(AnalysisTaskMessage.class)))
                .thenThrow(new IllegalStateException("模拟发送失败"));

        when(outboxMapper.markRetry(
                eq(100L),
                anyString(),
                eq(10),
                eq(5),
                anyString()
        )).thenReturn(1);

        publisher.publishPendingEvents();

        verify(outboxMapper).markRetry(
                eq(100L),
                anyString(),
                eq(10),
                eq(5),
                anyString()
        );

        verify(outboxMapper, never())
                .markSent(anyLong(), anyString());

        verify(outboxMapper, never()).markDead(
                anyLong(),
                anyString(),
                anyInt(),
                anyString()
        );
    }

    @Test
    void shouldMarkDeadWhenRetryLimitReached() throws Exception {

        AnalysisTaskOutbox event = createEvent();

        event.setSendAttemptCount(4);

        mockClaimSuccess(event);

        when(messageProducer.send(any(AnalysisTaskMessage.class)))
                .thenThrow(new IllegalStateException("模拟发送失败"));

        when(outboxMapper.markRetry(
                eq(100L),
                anyString(),
                eq(10),
                eq(5),
                anyString()
        )).thenReturn(0);

        when(outboxMapper.markDead(
                eq(100L),
                anyString(),
                eq(5),
                anyString()
        )).thenReturn(1);

        publisher.publishPendingEvents();

        verify(outboxMapper).markDead(
                eq(100L),
                anyString(),
                eq(5),
                anyString()
        );

        verify(outboxMapper, never())
                .markSent(anyLong(), anyString());
    }

    @Test
    void shouldNotTreatMarkSentFailureAsSendFailure() throws Exception {

        AnalysisTaskOutbox event = createEvent();

        mockClaimSuccess(event);

        when(outboxMapper.markSent(
                eq(100L),
                anyString()
        )).thenThrow(new RuntimeException("模拟数据库异常"));

        assertDoesNotThrow(
                publisher::publishPendingEvents
        );

        verify(messageProducer).send(
                any(AnalysisTaskMessage.class)
        );

        verify(outboxMapper, never()).markRetry(
                anyLong(),
                anyString(),
                anyInt(),
                anyInt(),
                anyString()
        );

        verify(outboxMapper, never()).markDead(
                anyLong(),
                anyString(),
                anyInt(),
                anyString()
        );
    }

    @Test
    void shouldPreserveInterruptStatus() throws Exception {

        AnalysisTaskOutbox event = createEvent();

        mockClaimSuccess(event);

        when(messageProducer.send(any(AnalysisTaskMessage.class)))
                .thenThrow(new InterruptedException("模拟线程中断"));

        try {

            publisher.publishPendingEvents();

            assertTrue(Thread.currentThread().isInterrupted());

            verify(outboxMapper, never())
                    .markSent(anyLong(), anyString());

        } finally {

            // 清除测试线程的中断状态，避免影响其他测试
            Thread.interrupted();
        }
    }

    @Test
    void shouldRecoverExpiredEvent() {

        AnalysisTaskOutbox event = createEvent();

        event.setStatus(1);
        event.setSendToken("old-send-token");

        when(outboxMapper.selectExpiredEvents(20))
                .thenReturn(List.of(event));

        when(outboxMapper.recoverExpiredEvent(
                100L,
                "old-send-token",
                5,
                10
        )).thenReturn(1);

        publisher.recoverExpiredEvents();

        verify(outboxMapper).recoverExpiredEvent(
                100L,
                "old-send-token",
                5,
                10
        );

        verifyNoInteractions(messageProducer);
    }

}