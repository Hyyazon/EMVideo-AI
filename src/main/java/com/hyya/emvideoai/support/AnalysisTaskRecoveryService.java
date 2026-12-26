package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskRecoveryService {

    private final AnalysisTaskMapper analysisTaskMapper;

    private final AnalysisTaskExecutionRegistry executionRegistry;

    private final AnalysisSchedulerState schedulerState;

    private final AnalysisTaskRecoveryTransactionService
            recoveryTransactionService;

    private static final int MAX_RECOVERY_COUNT = 1;

    private static final int TASK_TIMEOUT_MINUTES = 10;

    private static final long SCAN_INTERVAL_MS = 60_000;

    @Transactional(rollbackFor = Exception.class)
    public void recoverOnStartup() {

        // 1. 标记达到恢复次数上限的任务为失败
        int recoverFailedRows = analysisTaskMapper.failInterruptedTasks(
                MAX_RECOVERY_COUNT,
                ErrorCode.TASK_INTERRUPTED.getCode(),
                ErrorCode.TASK_INTERRUPTED.getMessage()
        );

        // 2. 查询可以恢复的中断任务
        List<AnalysisTask> interruptedTasks =
                analysisTaskMapper.selectRecoverableInterruptedTasks(
                        MAX_RECOVERY_COUNT
                );

        int recoverRows = 0;

        // 3. 逐个恢复任务并创建Outbox消息
        for (AnalysisTask task : interruptedTasks) {

            recoveryTransactionService
                    .recoverInterruptedTaskAndDispatch(
                            task.getId(),
                            task.getExecutionVersion(),
                            MAX_RECOVERY_COUNT
                    );

            recoverRows++;
        }

        // 4. 记录恢复结果
        log.info(
                "标记失败任务数量：{}，恢复成功任务数量：{}",
                recoverFailedRows,
                recoverRows
        );
    }

    @Scheduled(fixedDelay = SCAN_INTERVAL_MS)
    public void recoverTimeoutTasks() {

        // 1. 检查 Scheduler 是否已经就绪
        if (!schedulerState.isReady()) {
            return;
        }

        // 2. 使用数据库时间查询超时任务
        List<AnalysisTask> timeoutTasks = analysisTaskMapper.selectTimeoutTasks(TASK_TIMEOUT_MINUTES);

        // 3. 遍历超时任务
        for (AnalysisTask task : timeoutTasks) {
            try {
                recoverSingleTimeoutTask(task);
            } catch (Exception e) {
                log.error("恢复超时任务发生异常，taskId={}", task.getId(), e);
            }

        }

    }

    private void recoverSingleTimeoutTask(AnalysisTask task) {

        Long taskId = task.getId();

        // 1. 获取本地恢复资格
        if (!executionRegistry.register(taskId)) {
            log.warn(
                    "任务已超时，但本地仍存在执行或恢复记录，taskId={}",
                    taskId
            );
            return;
        }

        try {

            int affectedRows;

            // 2. 判断是否达到恢复次数上限
            if (task.getRecoveryCount() < MAX_RECOVERY_COUNT) {

                // 恢复主任务，并在同一事务内创建 Outbox 消息
                affectedRows = recoveryTransactionService
                        .recoverTimeoutTaskAndDispatch(
                                taskId,
                                task.getExecutionVersion(),
                                TASK_TIMEOUT_MINUTES,
                                MAX_RECOVERY_COUNT
                        );

                if (affectedRows == 1) {
                    log.info(
                            "超时任务重新入队成功，taskId={}",
                            taskId
                    );
                }

            } else {

                // 达到恢复次数上限，直接标记任务失败
                affectedRows = analysisTaskMapper.failTimeoutTask(
                        taskId,
                        task.getExecutionVersion(),
                        TASK_TIMEOUT_MINUTES,
                        MAX_RECOVERY_COUNT,
                        ErrorCode.TASK_EXECUTION_TIMEOUT.getCode(),
                        ErrorCode.TASK_EXECUTION_TIMEOUT.getMessage()
                );

                if (affectedRows == 1) {
                    log.warn(
                            "超时任务达到恢复次数上限，taskId={}",
                            taskId
                    );
                }
            }

            // 3. 条件更新未命中
            if (affectedRows == 0) {
                log.debug(
                        "任务已不满足恢复条件，taskId={}",
                        taskId
                );
            }

        } finally {

            // 4. 释放本地恢复资格
            executionRegistry.unregister(taskId);
        }
    }

}
