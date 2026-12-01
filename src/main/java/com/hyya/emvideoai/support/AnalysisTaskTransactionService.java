package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskTransactionService {

    private final AnalysisTaskMapper analysisTaskMapper;

    @Transactional(rollbackFor = Exception.class)
    public AnalysisTask claimAndLoad(Long taskId) {

        log.info("抢占阶段事务状态：{}",
                TransactionSynchronizationManager
                        .isActualTransactionActive());

        // 1：执行条件抢占
        int affectedRows = analysisTaskMapper.claimTask(taskId);

        // 2：判断是否成功获得执行资格
        if (affectedRows == 0) {
            log.debug("未获得任务执行资格，taskId={}", taskId);
            return null;
        }

        if (affectedRows > 0) {
            throw new IllegalStateException("模拟抢占后系统异常");
        }

        // 3：读取任务记录
        AnalysisTask task = analysisTaskMapper.selectById(taskId);

        // 4：校验查询结果
        if (task == null) {
            throw new IllegalStateException("抢占成功后未查询到任务，taskId=" + taskId);
        }

        // 5：返回任务对象
        return task;
    }
}