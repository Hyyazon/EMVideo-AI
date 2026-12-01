package com.hyya.emvideoai.support;

import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskRecoveryService {

    private final AnalysisTaskMapper analysisTaskMapper;

    private static final int MAX_RECOVERY_COUNT = 1;

    @Transactional(rollbackFor = Exception.class)
    public void recoverOnStartup() {

        // 1. 恢复未达到次数上限的 RUNNING 任务
        int recoverFailedRows = analysisTaskMapper.failInterruptedTasks(
                MAX_RECOVERY_COUNT,
                ErrorCode.TASK_INTERRUPTED.getCode(),
                ErrorCode.TASK_INTERRUPTED.getMessage());

        // 2. 处理达到恢复次数上限的 RUNNING 任务
        int recoverRows = analysisTaskMapper.recoverInterruptedTasks(MAX_RECOVERY_COUNT);

        // 3. 记录标记失败及恢复成功的任务数量
        log.info("标记失败任务数量：{}，恢复成功任务数量：{}", recoverFailedRows, recoverRows);
    }
}