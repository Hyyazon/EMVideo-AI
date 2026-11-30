package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskServiceImpl implements AnalysisTaskService {

    private final MediaMapper mediaMapper;

    private final AnalysisTaskMapper analysisTaskMapper;

    private final SiliconFlowProperties properties;

    private final int maxRetryCount = 2;

    /**
     * 提交任务
     * @param mediaId 媒体id
     * @return 任务id
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitTask(Long mediaId) {

        // 校验媒体id
        if(mediaId == null || mediaId <= 0){
            log.error("无效的媒体id: {}", mediaId);
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 获取当前用户
        Long userId = SecurityUtils.getCurrentUserId();

        // 校验媒体是否存在且可用
        Media media = mediaMapper.selectOwnedMediaForUpdate(mediaId, userId);
        if (media == null) {
            log.error("媒体不存在: {}", mediaId);
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!Objects.equals(media.getStatus(), MediaStatus.AVAILABLE.getCode())) {
            log.error("媒体不可用: {}", mediaId);
            throw new BusinessException(ErrorCode.MEDIA_NOT_AVAILABLE);
        }

        // 查询活动任务
        AnalysisTask activeTask =
                analysisTaskMapper.selectActiveTaskForUpdate(mediaId);
        if (activeTask != null) {
            return activeTask.getId();
        }

        // 构造AnalysisTask
        AnalysisTask analysisTask = new AnalysisTask();
        analysisTask.setMediaId(mediaId);
        analysisTask.setUserId(userId);
        analysisTask.setStatus(AnalysisTaskStatus.QUEUED.getCode());
        analysisTask.setStage(AnalysisTaskStage.PENDING.getCode());
        analysisTask.setRetryCount(0);
        analysisTask.setExecutionVersion(0);
        analysisTask.setAsrModel(properties.getAsrModel());
        analysisTask.setLlmModel(properties.getLlmModel());

        // 插入数据库
        if(analysisTaskMapper.insert(analysisTask) != 1){
            log.error("存储任务失败: {}", mediaId);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 返回任务id
        return analysisTask.getId();

    }

    /**
     * 重试任务
     * @param taskId 任务id
     */
    @Override
    @Transactional(
            isolation = Isolation.READ_COMMITTED,
            rollbackFor = Exception.class
    )
    public void retryTask(Long taskId) {

        // 1. 校验任务ID
        if (taskId == null || taskId <= 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 2. 获取当前用户
        Long userId = SecurityUtils.getCurrentUserId();

        // 3. 查询原始任务
        AnalysisTask analysisTask = analysisTaskMapper.selectOne(
                new LambdaQueryWrapper<AnalysisTask>()
                        .eq(AnalysisTask::getId, taskId)
                        .eq(AnalysisTask::getUserId, userId)
        );

        if (analysisTask == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND);
        }

        Long mediaId = analysisTask.getMediaId();
        Integer executionVersion = analysisTask.getExecutionVersion();

        if (!Objects.equals(
                analysisTask.getStatus(),
                AnalysisTaskStatus.FAILED.getCode())) {

            throw new BusinessException(
                    ErrorCode.TASK_NOT_RETRYABLE);
        }

        // 4. 获取媒体行锁
        Media media = mediaMapper.selectOwnedMediaForUpdate(
                mediaId, userId);

        // 5. 校验媒体资源
        if (media == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!Objects.equals(
                media.getStatus(),
                MediaStatus.AVAILABLE.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_NOT_AVAILABLE);
        }

        // 6. 获取锁后重新查询任务
        AnalysisTask latestTask = analysisTaskMapper.selectOne(
                new LambdaQueryWrapper<AnalysisTask>()
                        .eq(AnalysisTask::getId, taskId)
                        .eq(AnalysisTask::getUserId, userId)
        );

        if (latestTask == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 7. 校验执行版本
        if (!Objects.equals(
                latestTask.getExecutionVersion(),
                executionVersion)) {

            throw new BusinessException(
                    ErrorCode.TASK_STATE_CONFLICT);
        }

        // 8. 校验任务状态
        if (!Objects.equals(
                latestTask.getStatus(),
                AnalysisTaskStatus.FAILED.getCode())) {

            throw new BusinessException(
                    ErrorCode.TASK_NOT_RETRYABLE);
        }

        // 9. 校验重试次数
        if (latestTask.getRetryCount() >= maxRetryCount) {
            throw new BusinessException(
                    ErrorCode.TASK_RETRY_LIMIT_EXCEEDED);
        }

        // 10. 校验活动任务冲突
        AnalysisTask activeTask =
                analysisTaskMapper.selectActiveTask(mediaId);

        if (activeTask != null) {
            throw new BusinessException(
                    ErrorCode.ACTIVE_TASK_EXISTS);
        }

        // 11. 执行条件更新
        int affectedRows = analysisTaskMapper.retryTask(
                taskId,
                userId,
                executionVersion,
                maxRetryCount
        );

        if (affectedRows != 1) {
            throw new BusinessException(
                    ErrorCode.TASK_STATE_CONFLICT);
        }

        log.info(
                "分析任务重新进入队列，taskId={}, mediaId={}, retryCount={}",
                taskId,
                mediaId,
                latestTask.getRetryCount() + 1
        );
    }


}
