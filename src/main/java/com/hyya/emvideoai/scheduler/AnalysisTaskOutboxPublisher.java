package com.hyya.emvideoai.scheduler;

import com.hyya.emvideoai.domain.dto.AnalysisTaskMessage;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.mq.AnalysisTaskMessageProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 消息发布器
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "app.rocketmq",
        name = {"enabled", "publisher-enabled"},
        havingValue = "true"
)
public class AnalysisTaskOutboxPublisher {

    private final AnalysisTaskOutboxMapper outboxMapper;

    private final AnalysisTaskMessageProducer messageProducer;

    private static final int BATCH_SIZE = 20;

    private static final int MAX_SEND_ATTEMPTS = 5;

    private static final int LEASE_SECONDS = 30;

    private static final int RETRY_DELAY_SECONDS = 10;

    /**
     * 扫描待发送消息
     */
    public void publishPendingEvents() {
        // 扫描待发送消息
        List<AnalysisTaskOutbox> analysisTaskOutboxes = outboxMapper.selectPendingEvents(
                BATCH_SIZE,
                MAX_SEND_ATTEMPTS
        );

        // 遍历待发送消息
        for (AnalysisTaskOutbox event : analysisTaskOutboxes) {
            // 抢占单条消息发送权
            try {
                publishSingleEvent(event);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;

            } catch (Exception e) {
                log.error("发布消息异常，eventId={}", event.getId(), e);
            }
        }

    }

    /**
     * 发布单条消息
     * @param event 消息
     * @throws InterruptedException 中断异常
     */
    private void publishSingleEvent (AnalysisTaskOutbox event) throws InterruptedException {
        Long eventId = event.getId();
        // 使用UUID生成token
        String sendToken = java.util.UUID.randomUUID().toString();

        // 抢占
        int affectedRows = outboxMapper.claimEvent(
                eventId,
                sendToken,
                LEASE_SECONDS,
                MAX_SEND_ATTEMPTS
        );

        // 如果抢占失败，返回
        if (affectedRows == 0) {
            return;
        }
        // 如果抢占结果异常，抛出异常
        if (affectedRows != 1) {
            throw new IllegalStateException("消息抢占结果异常");
        }

        // 抢占成功，构造消息
        AnalysisTaskMessage message = new AnalysisTaskMessage(
                eventId,
                event.getTaskId(),
                event.getExpectedExecutionVersion(),
                1
        );

        try {
            messageProducer.send(message);

        } catch (InterruptedException e) {

            throw e;

        } catch (Exception e) {

            log.error("消息发送失败，eventId={}", eventId, e);

            handleSendFailure(eventId, sendToken, e);

            return;
        }

        // 只有获得发送成功确认，才执行下面的操作
        int sentRows = outboxMapper.markSent(
                eventId,
                sendToken
        );

        if (sentRows == 0) {
            log.warn("消息发送成功，但发送权已丢失，eventId={}", eventId);
            return;
        }

        if (sentRows != 1) {
            throw new IllegalStateException("消息发送状态更新异常");
        }

        log.info("消息发送成功，eventId={}", eventId);

    }

    /**
     * 处理发送失败
     * @param eventId 消息ID
     * @param sendToken 发送令牌
     * @param e 异常信息
     */
    private void handleSendFailure(
            Long eventId,
            String sendToken,
            Exception e
    ) {

        // 简化持久化的异常信息
        String lastError = e.getClass().getSimpleName();

        // 1. 尝试将消息重新标记为等待发送
        int retryRows = outboxMapper.markRetry(
                eventId,
                sendToken,
                RETRY_DELAY_SECONDS,
                MAX_SEND_ATTEMPTS,
                lastError
        );

        if (retryRows == 1) {
            log.warn("消息等待重试，eventId={}", eventId);
            return;
        }

        if (retryRows != 0) {
            throw new IllegalStateException("消息重试状态更新异常");
        }

        // 2. 尝试标记死信
        int deadRows = outboxMapper.markDead(
                eventId,
                sendToken,
                MAX_SEND_ATTEMPTS,
                lastError
        );

        if (deadRows == 1) {
            log.error("消息达到最大发送次数，eventId={}", eventId);
            return;
        }

        if (deadRows != 0) {
            throw new IllegalStateException("消息死信状态更新异常");
        }

        // 3. 两次CAS均未命中
        log.warn("消息发送权可能已丢失，eventId={}", eventId);
    }

    /**
     * 恢复过期消息
     */
    public void recoverExpiredEvents() {
        // 查询过期消息
        List<AnalysisTaskOutbox> analysisTaskOutboxes = outboxMapper.selectExpiredEvents(BATCH_SIZE);

        for (AnalysisTaskOutbox event : analysisTaskOutboxes) {
            // 尝试恢复消息
            try {
                Long eventId = event.getId();
                String sendToken = event.getSendToken();

                int affectRows = outboxMapper.recoverExpiredEvent(
                        eventId,
                        sendToken,
                        MAX_SEND_ATTEMPTS,
                        RETRY_DELAY_SECONDS
                );

                // 4. 判断恢复结果
                if (affectRows == 0) {
                    log.debug(
                            "消息已不满足恢复条件，eventId={}",
                            eventId
                    );
                    continue;
                }

                if (affectRows != 1) {
                    throw new IllegalStateException("消息恢复结果异常");
                }

                log.info("过期消息恢复成功，eventId={}", eventId);

            }catch (Exception e){
                log.error("消息恢复异常，eventId={}", event.getId(), e);
            }
        }

    }

}