package com.hyya.emvideoai.scheduler;

import com.hyya.emvideoai.support.AnalysisSchedulerState;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "app.rocketmq",
        name = {"enabled", "publisher-enabled"},
        havingValue = "true"
)
public class AnalysisTaskOutboxScheduler {

    private final AnalysisTaskOutboxPublisher publisher;

    private final AnalysisSchedulerState schedulerState;

    /**
     * 定时发布待发送消息
     */
    @Scheduled(
            fixedDelayString =
                    "${app.rocketmq.publish-delay-ms:1000}"
    )
    public void publish() {

        if (!schedulerState.isReady()) {
            return;
        }

        publisher.publishPendingEvents();
    }

    /**
     * 定时恢复租约过期消息
     */
    @Scheduled(
            fixedDelayString =
                    "${app.rocketmq.recover-delay-ms:10000}"
    )
    public void recover() {

        if (!schedulerState.isReady()) {
            return;
        }

        publisher.recoverExpiredEvents();
    }
}