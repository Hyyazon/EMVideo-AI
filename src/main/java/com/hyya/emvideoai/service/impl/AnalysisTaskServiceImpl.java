package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.AnalysisTaskDetailDTO;
import com.hyya.emvideoai.domain.dto.AnalysisTaskPageQueryDTO;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.domain.vo.AnalysisTaskListVO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskVO;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.support.AnalysisTaskOutboxService;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import com.hyya.emvideoai.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskServiceImpl implements AnalysisTaskService {

    private final MediaMapper mediaMapper;

    private final AnalysisTaskMapper analysisTaskMapper;

    private final SiliconFlowProperties properties;

    private final ObjectMapper objectMapper;

    private final static int maxRetryCount = 2;

    private final AnalysisTaskStageMapper analysisTaskStageMapper;

    private final AnalysisTaskOutboxService analysisTaskOutboxService;

    private final TranscriptArtifactReader transcriptArtifactReader;

    /**
     * 提交任务
     * @param mediaId 媒体id
     * @return 任务id
     */
    @Override
    @Transactional(
            isolation = Isolation.READ_COMMITTED,
            rollbackFor = Exception.class
    )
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
        analysisTask.setRecoveryCount(0);
        analysisTask.setExecutionVersion(0);
        analysisTask.setAsrModel(properties.getAsrModel());
        analysisTask.setLlmModel(properties.getLlmModel());

        // 插入数据库
        if(analysisTaskMapper.insert(analysisTask) != 1){
            log.error("存储任务失败: {}", mediaId);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        initializeStages(analysisTask);

        analysisTaskOutboxService.createDispatchEvent(
                analysisTask.getId(),
                analysisTask.getExecutionVersion()
        );

        // 返回任务id
        return analysisTask.getId();

    }

    /**
     * 初始化任务执行阶段表
     * @param analysisTask 任务
     */
    private void initializeStages(AnalysisTask analysisTask){
        Long taskId = analysisTask.getId();

        for(AnalysisTaskStageCode stageCode : AnalysisTaskStageCode.values()){
            AnalysisTaskStageRecord stage = new AnalysisTaskStageRecord();

            // 关联主任务
            stage.setTaskId(taskId);

            // 阶段编号
            stage.setStageCode(stageCode.getCode());

            // 初始状态
            stage.setStatus(
                    AnalysisTaskStageStatus.PENDING.getCode()
            );

            // 初始执行次数
            stage.setAttemptCount(0);

            // 与主任务保持相同的初始执行版本
            stage.setExecutionVersion(
                    analysisTask.getExecutionVersion()
            );

            // 插入阶段记录
            if (analysisTaskStageMapper.insert(stage) != 1) {

                log.error(
                        "初始化任务阶段失败，taskId={}, stageCode={}",
                        taskId,
                        stageCode
                );

                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR
                );
            }

        }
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
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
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
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        Long mediaId = analysisTask.getMediaId();
        Integer executionVersion = analysisTask.getExecutionVersion();

        if (!Objects.equals(
                analysisTask.getStatus(),
                AnalysisTaskStatus.FAILED.getCode())) {
            throw new BusinessException(ErrorCode.TASK_NOT_RETRYABLE);
        }

        // 4. 获取媒体行锁
        Media media = mediaMapper.selectOwnedMediaForUpdate(
                mediaId, userId);

        // 5. 校验媒体资源
        if (media == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!Objects.equals(
                media.getStatus(),
                MediaStatus.AVAILABLE.getCode())) {

            throw new BusinessException(ErrorCode.MEDIA_NOT_AVAILABLE);
        }

        // 6. 获取锁后重新查询任务
        AnalysisTask latestTask = analysisTaskMapper.selectOne(
                new LambdaQueryWrapper<AnalysisTask>()
                        .eq(AnalysisTask::getId, taskId)
                        .eq(AnalysisTask::getUserId, userId)
        );

        if (latestTask == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 7. 校验执行版本
        if (!Objects.equals(
                latestTask.getExecutionVersion(),
                executionVersion)) {

            throw new BusinessException(ErrorCode.TASK_STATE_CONFLICT);
        }

        // 8. 校验任务状态
        if (!Objects.equals(
                latestTask.getStatus(),
                AnalysisTaskStatus.FAILED.getCode())) {

            throw new BusinessException(ErrorCode.TASK_NOT_RETRYABLE);
        }

        // 9. 校验重试次数
        if (latestTask.getRetryCount() >= maxRetryCount) {
            throw new BusinessException(ErrorCode.TASK_RETRY_LIMIT_EXCEEDED);
        }

        // 10. 校验活动任务冲突
        AnalysisTask activeTask =
                analysisTaskMapper.selectActiveTask(mediaId);

        if (activeTask != null) {
            throw new BusinessException(ErrorCode.ACTIVE_TASK_EXISTS);
        }

        // 11. 执行条件更新
        int affectedRows = analysisTaskMapper.retryTask(
                taskId,
                userId,
                executionVersion,
                maxRetryCount
        );

        if (affectedRows != 1) {
            throw new BusinessException(ErrorCode.TASK_STATE_CONFLICT);
        }

        // 创建本次重试对应的 Outbox 派发事件
        analysisTaskOutboxService.createDispatchEvent(
                taskId,
                executionVersion
        );

        log.info(
                "分析任务重新进入队列，taskId={}, mediaId={}, retryCount={}",
                taskId,
                mediaId,
                latestTask.getRetryCount() + 1
        );
    }

    @Override
    public AnalysisTaskVO getTaskDetail(Long taskId) {

        // 1. 校验任务ID
        if (taskId == null || taskId <= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 2. 获取当前登录用户ID
        Long userId = SecurityUtils.getCurrentUserId();

        // 3. 查询任务详情及媒体信息
        AnalysisTaskDetailDTO task = analysisTaskMapper.selectOwnedVisibleTask(taskId, userId);

        // 4. 查询结果为空，抛出 RESOURCE_NOT_FOUND
        if (task == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 5. 创建 AnalysisTaskVO 并复制普通属性
        AnalysisTaskVO vo = new AnalysisTaskVO();
        BeanUtils.copyProperties(task, vo);

        // 6. 计算 retryable
        vo.setRetryable(isRetryable(task));

        // 7. 处理 resultJson 反序列化
        vo.setResult(parseResult(task));

        // 7. 处理 transcript
        vo.setTranscript(loadTaskTranscript(task));

        // 8. 返回 VO
        return vo;
    }

    @Override
    public PageResult<AnalysisTaskListVO> pageQuery(
            AnalysisTaskPageQueryDTO query) {

        // 1. 校验查询对象
        if (query == null) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 2. 默认值兜底
        if (query.getPage() == null) {
            query.setPage(1);
        }

        if (query.getPageSize() == null) {
            query.setPageSize(10);
        }

        // 3. 校验参数合法性
        if (query.getPage() <= 0
                || query.getPageSize() <= 0
                || query.getPageSize() > 100
                || (query.getMediaId() != null
                && query.getMediaId() <= 0)
                || (query.getStatus() != null
                && (query.getStatus() < 0
                || query.getStatus() > 3))) {

            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 4. 获取当前登录用户ID
        Long userId = SecurityUtils.getCurrentUserId();

        // 5. 创建 MyBatis-Plus Page 对象
        Page<AnalysisTaskDetailDTO> page =
                new Page<>(query.getPage(), query.getPageSize());

        // 6. 调用 Mapper 执行分页查询
        IPage<AnalysisTaskDetailDTO> pageResult =
                analysisTaskMapper.selectTaskPage(page, userId, query);

        // 7. 将 DTO 列表转换为 VO 列表
        List<AnalysisTaskDetailDTO> records = pageResult.getRecords();

        List<AnalysisTaskListVO> result = new ArrayList<>();

        for (AnalysisTaskDetailDTO record : records){

            AnalysisTaskListVO vo = new AnalysisTaskListVO();
            BeanUtils.copyProperties(record, vo);
            // 7. 计算每条记录的 retryable
            vo.setRetryable(isRetryable(record));

            result.add(vo);

        }

        // 8. 封装 PageResult 并返回
        return new PageResult<>(
                pageResult.getTotal(),
                pageResult.getCurrent(),
                pageResult.getSize(),
                result);

    }

    private VideoSummary parseResult(AnalysisTask task) {

        // 未成功的任务不返回分析结果
        if (!Objects.equals(task.getStatus(), AnalysisTaskStatus.SUCCESS.getCode())) {
            return null;
        }

        // 获取 JSON
        String resultJson = task.getResultJson();

        // 成功任务必须存在分析结果
        if (resultJson == null || resultJson.isBlank()) {

            log.error("成功任务缺少分析结果，taskId={}", task.getId());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        VideoSummary summary;

        try {

            summary = objectMapper.readerFor(VideoSummary.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(resultJson);

        } catch (JsonProcessingException e) {

            log.error("分析结果反序列化失败，taskId={}", task.getId(), e);

            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        if (!VideoSummary.isValid(summary)) {

            log.error("成功任务的结构化分析结果无效，taskId={}", task.getId());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        return summary;
    }

    private boolean isRetryable(AnalysisTaskDetailDTO task) {

        return Objects.equals(task.getStatus(), AnalysisTaskStatus.FAILED.getCode())
                && task.getRetryCount() < maxRetryCount
                && Objects.equals(task.getMediaStatus(), MediaStatus.AVAILABLE.getCode())
                && Boolean.FALSE.equals(task.getHasActiveTask());
    }

    private String loadTaskTranscript(
            AnalysisTask task
    ) {

        // 判断主任务状态
        if (!Objects.equals(
                task.getStatus(),
                AnalysisTaskStatus.SUCCESS.getCode()
        )) {
            return null;
        }

        // 查询ASR阶段
        AnalysisTaskStageRecord asrStage =
                analysisTaskStageMapper.selectByTaskIdAndStageCode(
                        task.getId(),
                        AnalysisTaskStageCode.ASR.getCode()
                );

        // 兼容历史任务
        if (asrStage == null) {

            String transcript = task.getTranscript();

            return transcript == null || transcript.isBlank()
                    ? null
                    : transcript;
        }

        // 校验ASR阶段状态
        if (!Objects.equals(
                asrStage.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )) {

            log.error(
                    "成功任务的ASR阶段状态异常，taskId={}, stageStatus={}",
                    task.getId(),
                    asrStage.getStatus()
            );

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 校验执行版本，ASR 阶段版本不为空、为正数，并且不能大于当前主任务版本
        Integer stageVersion = asrStage.getExecutionVersion();

        Integer taskVersion = task.getExecutionVersion();

        if (stageVersion == null
                || taskVersion == null
                || stageVersion <= 0
                || stageVersion > taskVersion) {

            log.error(
                    "ASR阶段执行版本异常，taskId={}, taskVersion={}, stageVersion={}",
                    task.getId(),
                    taskVersion,
                    stageVersion
            );

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 检查产物路径
        String objectKey = asrStage.getOutputObjectKey();

        if (objectKey == null || objectKey.isBlank()) {

            log.error(
                    "成功的ASR阶段缺少转录产物，taskId={}",
                    task.getId()
            );

            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

        // 读取转录产物
        try {

            return transcriptArtifactReader.readPlainText(
                    asrStage.getOutputObjectKey()
            );

        } catch (IOException | IllegalArgumentException e) {

            log.error(
                    "读取任务转录产物失败，taskId={}",
                    task.getId(),
                    e
            );

            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

    }


}
