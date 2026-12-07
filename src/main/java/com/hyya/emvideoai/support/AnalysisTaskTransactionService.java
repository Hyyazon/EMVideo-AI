package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskTransactionService {

    private final AnalysisTaskMapper analysisTaskMapper;

    private final AnalysisTaskStageMapper analysisTaskStageMapper;

    /**
     * 抢占任务
     * @param taskId 任务ID
     * @return 任务对象
     */
    @Transactional(rollbackFor = Exception.class)
    public AnalysisTask claimAndLoad(Long taskId) {

        // 1：执行条件抢占
        int affectedRows = analysisTaskMapper.claimTask(taskId);

        // 2：判断是否成功获得执行资格
        if (affectedRows == 0) {
            log.debug("未获得任务执行资格，taskId={}", taskId);
            return null;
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

    /**
     * 作废下游阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param invalidStageCode 作废阶段码
     * @param stageRecords 阶段记录
     */
    @Transactional(rollbackFor = Exception.class)
    public void invalidateDownstreamStages(
            Long taskId,
            Integer executionVersion,
            Integer invalidStageCode,
            List<AnalysisTaskStageRecord> stageRecords
    ){
        for (AnalysisTaskStageRecord record : stageRecords) {
            if (record.getStageCode() < invalidStageCode) {
                continue;
            }
            // 后续判断
            if (record.getExecutionVersion() >= executionVersion) {
                throw new IllegalStateException("不能失效当前或更新版本的阶段");
            }
            if (!Objects.equals(
                    record.getStatus(),
                    AnalysisTaskStageStatus.SUCCESS.getCode()
            )) {
                continue;
            }
            int affectedRows = analysisTaskStageMapper.invalidateStage(
                    taskId,
                    record.getStageCode(),
                    executionVersion,
                    record.getExecutionVersion(),
                    record.getAttemptId()
            );
            if (affectedRows != 1) {
                // 抛出 TaskExecutionLostException
                throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
            }
        }
    }

}