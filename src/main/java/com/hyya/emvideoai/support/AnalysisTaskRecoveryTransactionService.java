package com.hyya.emvideoai.support;

import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AnalysisTaskRecoveryTransactionService {

    private final AnalysisTaskMapper analysisTaskMapper;

    private final AnalysisTaskOutboxService analysisTaskOutboxService;

    /**
     * 恢复超时任务并创建派发事件
     */
    @Transactional(rollbackFor = Exception.class)
    public int recoverTimeoutTaskAndDispatch(
            Long taskId,
            Integer executionVersion,
            int timeoutMinutes,
            int maxRecoveryCount
    ) {

        // 1. 尝试恢复超时任务
        int affectedRows = analysisTaskMapper.recoverTimeoutTask(
                taskId,
                executionVersion,
                timeoutMinutes,
                maxRecoveryCount
        );

        // 2. CAS 未命中，不创建消息
        if (affectedRows == 0) {
            return 0;
        }

        // 3. 校验更新结果
        if (affectedRows != 1) {
            throw new IllegalStateException("超时任务恢复结果异常");
        }

        // 4. 创建新版本对应的派发事件
        analysisTaskOutboxService.createDispatchEvent(
                taskId,
                executionVersion + 1
        );

        return 1;
    }

    /**
     * 恢复启动时的中断任务，并创建派发事件
     */
    @Transactional(
            propagation = Propagation.MANDATORY,
            rollbackFor = Exception.class
    )
    public void recoverInterruptedTaskAndDispatch(
            Long taskId,
            Integer executionVersion,
            int maxRecoveryCount
    ) {

        int affectedRows = analysisTaskMapper.recoverInterruptedTask(
                taskId,
                executionVersion,
                maxRecoveryCount
        );

        if (affectedRows != 1) {
            throw new IllegalStateException(
                    "中断任务恢复失败，taskId=" + taskId
            );
        }

        analysisTaskOutboxService.createDispatchEvent(
                taskId,
                executionVersion
        );
    }

}