package com.hyya.emvideoai.scheduler;

import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "app.task",
        name = "dispatch-mode",
        havingValue = "rocketmq"
)
public class AnalysisTaskOutboxReconciliationScheduler {

    private final AnalysisTaskOutboxMapper outboxMapper;

    private final AnalysisSchedulerState schedulerState;

    private static final int BATCH_SIZE = 100;

    private static final int DISPATCH_TIMEOUT_MINUTES = 30;

    /**
     * 补偿缺少 Outbox 消息的等待任务
     */
    @Scheduled(
            fixedDelayString =
                    "${app.rocketmq.reconcile-delay-ms:60000}"
    )
    public void reconcileMissingEvents() {

        // 1. 检查调度系统是否就绪
        if (!schedulerState.isReady()) {
            return;
        }

        try {

            // 2. 补建缺失的消息
            int affectedRows =
                    outboxMapper.backfillMissingEvents(
                            BATCH_SIZE
                    );

            // 3. 记录补偿结果
            if (affectedRows > 0) {

                log.warn(
                        "检测到缺失的任务调度消息，已补偿{}条",
                        affectedRows
                );
            }

        } catch (Exception e) {

            // 4. 异常隔离，等待下一轮补偿
            log.error("任务Outbox消息补偿失败", e);
        }
    }

    /**
     * 巡检异常调度消息
     */
    @Scheduled(
            fixedDelayString =
                    "${app.rocketmq.inspect-delay-ms:60000}"
    )
    public void inspectDispatchAnomalies() {

        if (!schedulerState.isReady()) {
            return;
        }

        try {

            List<AnalysisTaskOutbox> events =
                    outboxMapper.selectDispatchAnomalies(
                            DISPATCH_TIMEOUT_MINUTES,
                            BATCH_SIZE
                    );

            for (AnalysisTaskOutbox event : events) {

                log.warn(
                        "发现异常调度消息，eventId={}, taskId={}, " +
                                "expectedExecutionVersion={}, status={}, " +
                                "sendAttemptCount={}, sendTime={}",
                        event.getId(),
                        event.getTaskId(),
                        event.getExpectedExecutionVersion(),
                        event.getStatus(),
                        event.getSendAttemptCount(),
                        event.getSendTime()
                );
            }

        } catch (Exception e) {

            log.error("异常调度消息巡检失败", e);
        }
    }

}