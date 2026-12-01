package com.hyya.emvideoai.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.ASRService;
import com.hyya.emvideoai.service.LLMService;
import com.hyya.emvideoai.service.MediaProcessingService;
import com.hyya.emvideoai.support.AnalysisTaskExecutionRegistry;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisTaskWorker {

    private final AnalysisTaskMapper analysisTaskMapper;

    private final MediaMapper mediaMapper;

    private final MediaProcessingService mediaProcessingService;

    private final ASRService asrService;

    private final LLMService llmService;

    private final ObjectMapper objectMapper;

    private final AnalysisTaskTransactionService analysisTaskTransactionService;

    private final AnalysisTaskExecutionRegistry executionRegistry;

    /**
     * 执行分析任务
     * @param taskId 任务ID
     */
    public void executeTask(Long taskId) {

        // 校验任务ID
        if(taskId == null || taskId <= 0){
            log.warn("任务ID为空或无效，taskId={}", taskId);
            return;
        }

        // 注册本地执行记录
        if (!executionRegistry.register(taskId)) {
            log.debug("任务已在本地执行，taskId={}", taskId);
            return;
        }

        try {

            // 抢占任务并读取任务信息
            doExecuteTask(taskId);

        } finally {
            executionRegistry.unregister(taskId);
        }

    }

    private void doExecuteTask(Long taskId) {

        AnalysisTask task;
        try {

            task = analysisTaskTransactionService.claimAndLoad(taskId);

        } catch (Exception  e) {

            log.warn("任务抢占阶段发生异常，taskId={}", taskId);
            return;

        }

        if (task == null) {
            return;
        }

        // 3. 记录本轮执行版本
        int executionVersion = task.getExecutionVersion();

        log.info("开始执行任务，taskId={}, mediaId={}, executionVersion={}",
                taskId, task.getMediaId(), executionVersion);

        try {

            // 获取媒体资源并校验媒体资源
            Media media = getAvailableMedia(task);

            // 尝试获取残留文字提取资源
            String transcript = task.getTranscript();

            if (transcript == null || transcript.isBlank()) {

                // 提取音频并识别
                transcript = doTranscribe(media, taskId, executionVersion);

                // 保存转录结果并更新任务状态
                saveTranscript(taskId, executionVersion, transcript);

            } else {
                // 跳过转录，直接进入总结阶段
                updateStage(taskId, executionVersion, AnalysisTaskStage.SUMMARIZING);
            }

            // LLM 内容总结
            VideoSummary summary = llmService.summarize(transcript);

            // 保存结果，标记 SUCCEEDED
            markSucceeded(taskId, executionVersion, summary);

        } catch (TaskExecutionLostException e){

            log.warn("当前线程已失去任务执行资格，taskId={}", taskId);

        } catch (BusinessException e) {

            log.warn("任务业务执行失败，taskId={}, executionVersion={}, errorCode={}",
                    taskId, executionVersion, e.getErrorCode());
            // 保存业务错误码和原因，标记 FAILED
            safeMarkFailed(taskId, executionVersion, e.getErrorCode());

        } catch (Exception e) {

            // 记录系统异常日志
            log.error("系统异常，taskId={}", taskId, e);
            // 保存通用错误码和原因，标记 FAILED
            safeMarkFailed(taskId, executionVersion, ErrorCode.INTERNAL_SERVER_ERROR);

        }

    }

    /**
     * 根据任务获取可用的媒体资源
     * @param task 任务
     * @return 媒体资源
     */
    private Media getAvailableMedia(AnalysisTask task) {

        // 根据 task 中的 mediaId 和 userId 查询媒体
        Media media = mediaMapper.selectOne(new LambdaQueryWrapper<Media>()
                .eq(Media::getId, task.getMediaId())
                .eq(Media::getUserId, task.getUserId()));

        // 校验媒体是否存在
        if (media == null) {
            log.error("媒体资源不存在，mediaId={}", task.getMediaId());
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 校验媒体状态是否为 AVAILABLE
        if (!media.getStatus().equals(MediaStatus.AVAILABLE.getCode())) {
            log.error("媒体状态异常，mediaId={}, status={}", task.getMediaId(), media.getStatus());
            throw new BusinessException(ErrorCode.MEDIA_NOT_AVAILABLE);
        }

        // 返回媒体对象
        return media;
    }

    /**
     * 对媒体进行转录
     * @param media 媒体资源
     * @return 转录结果
     */
    private String doTranscribe(Media media,
                                Long taskId,
                                Integer executionVersion) {

        Path audioPath = null;
        try {
            // 创建临时 WAV 文件
            audioPath = Files.createTempFile("audio-", ".wav");

            // 更新任务执行阶段为 AUDIO_EXTRACTION
            updateStage(taskId, executionVersion, AnalysisTaskStage.AUDIO_EXTRACTION);

            // 调用 MediaProcessingService
            mediaProcessingService.prepareAudio(media.getObjectKey(), audioPath);

            // 更新任务执行阶段为 TRANSCRIBING
            updateStage(taskId, executionVersion, AnalysisTaskStage.TRANSCRIBING);

            // 调用 ASRService
            return asrService.transcribe(audioPath);

        } catch (IOException e) {

            log.error("创建临时音频文件失败，mediaId={}", media.getId(), e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);

        } finally {
            if (audioPath != null) {
                try {
                    log.info("删除临时文件，path={}", audioPath);
                    Files.deleteIfExists(audioPath);
                } catch (Exception e) {
                    log.warn("删除临时文件失败，path={}", audioPath, e);
                }
            }
        }

    }

    /**
     * 更新任务执行阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param stage 执行阶段
     */
    private void updateStage(
            Long taskId,
            Integer executionVersion,
            AnalysisTaskStage stage) {

        // 1. 调用 Mapper 更新执行阶段
        int affectRows = analysisTaskMapper.updateStage(taskId, executionVersion, stage.getCode());

        // 2. 判断受影响行数
        if (affectRows == 0) {
            log.warn("更新任务执行阶段失败，taskId={}, executionVersion={}, stage={}", taskId, executionVersion, stage);
            // 3. 如果没有更新成功，终止当前执行流程
            throw new TaskExecutionLostException("当前线程已失去任务执行资格");
        }

        // 4. 记录阶段更新日志
        log.info("更新任务执行阶段成功，taskId={}, executionVersion={}, stage={}", taskId, executionVersion, stage);
    }

    /**
     * 保存转录结果
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param transcript 转录结果
     */
    private void saveTranscript(
            Long taskId,
            Integer executionVersion,
            String transcript) {

        // 1. 校验 transcript 是否有效
        if (transcript == null || transcript.isBlank()) {
            log.warn("转录结果无效，taskId={}, executionVersion={}", taskId, executionVersion);
            throw new BusinessException(ErrorCode.NO_VALID_TRANSCRIPT);
        }

        // 2. 调用 Mapper 保存 transcript
        int affectRows = analysisTaskMapper.saveTranscript(taskId, executionVersion, transcript);

        // 3. 判断是否仍拥有执行资格
        if (affectRows == 0) {
            log.warn("保存转录结果失败，taskId={}, executionVersion={}", taskId, executionVersion);
            throw new TaskExecutionLostException("当前线程已失去任务执行资格");
        }

        // 4. 记录日志
        log.info(
                "保存转录结果成功，taskId={}, executionVersion={}, transcriptLength={}",
                taskId, executionVersion, transcript.length()
        );

    }

    /**
     * 标记任务成功
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param summary 内容总结
     */
    private void markSucceeded(
            Long taskId,
            Integer executionVersion,
            VideoSummary summary) {


        // 1. 将 summary 序列化为 JSON
        String summaryJson = null;
        try {

            summaryJson = objectMapper.writeValueAsString(summary);

        } catch (Exception e) {
            log.error("序列化 summary 失败，summary={}", summary, e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 2. 调用 Mapper 更新任务
        int affectRows = analysisTaskMapper.markSucceeded(taskId, executionVersion, summaryJson);

        // 3. 判断受影响行数
        if (affectRows == 0) {
            log.warn("标记任务成功失败，taskId={}, executionVersion={}", taskId, executionVersion);
            throw new TaskExecutionLostException("当前线程已失去任务执行资格");
        }

        // 4. 记录任务成功日志
        log.info("标记任务成功，taskId={}, executionVersion={}", taskId, executionVersion);

    }

    /**
     * 标记任务失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param errorCode 错误码
     */
    private void markFailed(
            Long taskId,
            Integer executionVersion,
            ErrorCode errorCode) {

        // 1. 获取错误码与错误信息
        int errCode = errorCode.getCode();
        String errorMessage = errorCode.getMessage();

        // 2. 调用 Mapper 更新数据库
        int affectRows = analysisTaskMapper.markFailed(taskId, executionVersion, errCode, errorMessage);

        // 3. 判断受影响行数
        if (affectRows == 0) {
            log.warn("标记任务失败失败，taskId={}, executionVersion={}", taskId, executionVersion);
            return;
        }

        // 4. 记录日志
        log.info("标记任务失败，taskId={}, executionVersion={}, errorCode={}, errorMessage={}",
                taskId, executionVersion, errCode, errorMessage);

    }

    /**
     * 安全标记任务失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param errorCode 错误码
     */
    private void safeMarkFailed(
            Long taskId,
            Integer executionVersion,
            ErrorCode errorCode) {

        try {

            markFailed(taskId, executionVersion, errorCode);

        } catch (Exception e) {

            log.error(
                    "任务失败状态持久化异常，taskId={}, executionVersion={}, originalErrorCode={}",
                    taskId, executionVersion, errorCode.getCode(), e
            );

        }
    }

}