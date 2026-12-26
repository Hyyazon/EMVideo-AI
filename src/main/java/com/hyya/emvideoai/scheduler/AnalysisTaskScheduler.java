package com.hyya.emvideoai.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.List;

// 调度器只负责三件事：判断线程池容量、查询等待任务、提交任务给工作线程
@Slf4j
@Component
@ConditionalOnProperty(
        prefix = "app.task",
        name = "dispatch-mode",
        havingValue = "database",
        matchIfMissing = true
)
public class AnalysisTaskScheduler {

    public static final int SCHEDULER_INTERVAL = 1000;
    private final AnalysisTaskMapper analysisTaskMapper;

    private final ThreadPoolTaskExecutor analysisExecutor;

    private final AnalysisTaskWorker analysisTaskWorker;

    private final AnalysisSchedulerState schedulerState;

    public AnalysisTaskScheduler(
            AnalysisTaskMapper analysisTaskMapper,
            @Qualifier("analysisExecutor")
            ThreadPoolTaskExecutor analysisExecutor,
            AnalysisTaskWorker analysisTaskWorker, AnalysisSchedulerState schedulerState) {

        this.analysisTaskMapper = analysisTaskMapper;

        this.analysisExecutor = analysisExecutor;
        this.analysisTaskWorker = analysisTaskWorker;
        this.schedulerState = schedulerState;
    }

    // fixedDelay: 上一次调度结束后，等待1秒再开始下一次调度。这里表示每秒调度一次
    // fixedRate: 每x秒调度一次，无论上一次调度是否完成
    @Scheduled(fixedDelay = SCHEDULER_INTERVAL)
    public void dispatchTasks() {

        if (!schedulerState.isReady()) {
            return;
        }

        log.info("开始调度任务");

        // 1. 计算线程池剩余容量
        int availableSlots =
                analysisExecutor.getMaxPoolSize() - analysisExecutor.getActiveCount();

        // 2. 没有容量则直接返回
        if (availableSlots <= 0) {
            return;
        }

        // 3. 查询对应数量的 QUEUED 任务ID
        List<AnalysisTask> analysisTasks = analysisTaskMapper.selectList(new LambdaQueryWrapper<AnalysisTask>()
                .select(AnalysisTask::getId)
                .eq(AnalysisTask::getStatus, AnalysisTaskStatus.QUEUED.getCode())
                .orderByAsc(AnalysisTask::getCreateTime, AnalysisTask::getId)
                .last("limit " + availableSlots));

        log.info("查询到 {} 个等待任务", analysisTasks.size());

        // 4. 循环提交任务
        for (AnalysisTask analysisTask : analysisTasks){
            try {
                analysisExecutor.execute(() -> analysisTaskWorker.executeTask(analysisTask.getId()));
            } catch (TaskRejectedException e) {
                // 5. 处理线程池拒绝异常
                log.debug("线程池暂时无法接受任务: {}", analysisTask.getId());
                break;
            }
        }

    }
}