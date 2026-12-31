package com.hyya.emvideoai.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.*;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.*;
import com.hyya.emvideoai.support.*;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.io.IOUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisTaskWorker {

    @Value("${media.ffmpeg-version}")
    private String ffmpegVersion;

    private final AnalysisTaskMapper analysisTaskMapper;

    private final MediaMapper mediaMapper;

    private final MediaProcessingService mediaProcessingService;

    private final SegmentedASRService segmentedASRService;

    private final LLMService llmService;

    private final ObjectMapper objectMapper;

    private final AnalysisTaskTransactionService analysisTaskTransactionService;

    private final AnalysisTaskExecutionRegistry executionRegistry;

    private final ObjectStorageService objectStorageService;

    private final AnalysisTaskStageMapper analysisTaskStageMapper;

    private final MinioClient minioClient;

    private final MinioProperties properties;

    private final SiliconFlowProperties siliconFlowProperties;

    private final TranscriptArtifactReader transcriptArtifactReader;

    private final VideoOCRService videoOCRService;

    private final OCRArtifactReader ocrArtifactReader;

    private final VideoContextService videoContextService;

    private final VideoContextFormatter videoContextFormatter;

    private static final int OCR_INTERVAL_SECONDS = 5;

    private static final int ASR_SEGMENT_SECONDS = 30;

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

    /**
     * 执行分析任务内部逻辑
     * @param taskId 任务ID
     */
    private void doExecuteTask(Long taskId) {

        // 1. 抢占任务
        AnalysisTask task;

        try {
            task = analysisTaskTransactionService.claimAndLoad(taskId);
        } catch (Exception e) {
            log.warn("任务抢占阶段发生异常，taskId={}", taskId, e);
            return;
        }

        if (task == null) {
            return;
        }

        executeClaimedTask(task);

    }

    /**
     * 执行MQ分析任务
     * @param taskId 任务ID
     * @param expectedExecutionVersion 任务执行版本
     * @return 任务执行结果
     */
    public TaskDispatchResult executeTaskByMessage(
            Long taskId,
            Integer expectedExecutionVersion
    ) {

        // 1. 参数校验
        if (taskId == null || taskId <= 0
                || expectedExecutionVersion == null
                || expectedExecutionVersion < 0) {

            throw new IllegalArgumentException("任务消息参数不合法");
        }

        // 2. 获取本地执行资格
        if (!executionRegistry.register(taskId)) {

            return resolveUnclaimedTask(
                    taskId,
                    expectedExecutionVersion
            );
        }

        try {

            // 3. 根据消息版本抢占任务
            AnalysisTask task =
                    analysisTaskTransactionService.claimAndLoadByVersion(
                            taskId,
                            expectedExecutionVersion
                    );

            // 4. 未获得执行资格
            if (task == null) {

                return resolveUnclaimedTask(
                        taskId,
                        expectedExecutionVersion
                );
            }

            // 5. 执行已领取的任务
            executeClaimedTask(task);

            return TaskDispatchResult.ACCEPTED;

        } finally {

            // 6. 释放本地执行资格
            executionRegistry.unregister(taskId);
        }
    }

    /**
     * 解析未抢占的任务
     * @param taskId 任务ID
     * @param expectedExecutionVersion 任务执行版本
     * @return 任务执行结果
     */
    private TaskDispatchResult resolveUnclaimedTask(
            Long taskId,
            Integer expectedExecutionVersion
    ) {

        AnalysisTask latest =
                analysisTaskMapper.selectById(taskId);

        // 1. 任务已不存在
        if (latest == null) {
            return TaskDispatchResult.OBSOLETE;
        }

        Integer currentVersion = latest.getExecutionVersion();

        if (currentVersion == null) {
            throw new IllegalStateException("任务执行版本为空");
        }

        // 2. 历史消息
        if (currentVersion > expectedExecutionVersion) {
            return TaskDispatchResult.OBSOLETE;
        }

        // 3. 消息版本异常地领先于数据库版本
        if (currentVersion < expectedExecutionVersion) {
            return TaskDispatchResult.RETRY_LATER;
        }

        // 4. 已进入终态
        if (Objects.equals(
                latest.getStatus(),
                AnalysisTaskStatus.SUCCESS.getCode()
        ) || Objects.equals(
                latest.getStatus(),
                AnalysisTaskStatus.FAILED.getCode()
        )) {
            return TaskDispatchResult.OBSOLETE;
        }

        // 5. 当前任务可能只是暂时无法领取
        return TaskDispatchResult.RETRY_LATER;
    }

    /**
     * 执行已抢占的任务
     * @param task 任务
     */

    private void executeClaimedTask(AnalysisTask task) {

        Long taskId = task.getId();

        Integer executionVersion = task.getExecutionVersion();

        log.info("开始执行任务，taskId={}, executionVersion={}",
                taskId, executionVersion);

        try {

            // 2. 获取媒体资源
            Media media = getAvailableMedia(task);

            // 3. 加载三个阶段记录
            List<AnalysisTaskStageRecord> analysisTaskStageRecords = loadStageRecords(taskId);
            Map<Integer, AnalysisTaskStageRecord> stageMap =
                    analysisTaskStageRecords.stream()
                            .collect(Collectors.toMap(
                                    AnalysisTaskStageRecord::getStageCode,
                                    Function.identity()
                            ));

            // 4. 执行音频提取阶段
            updateStage(taskId, executionVersion, AnalysisTaskStage.AUDIO_EXTRACTION);
            StorageObjectInfo audioInfo = executeAudioExtractionStage(
                    task,
                    media,
                    executionVersion,
                    stageMap.get(AnalysisTaskStageCode.AUDIO_EXTRACTION.getCode())
            );

            // 5. 执行 ASR 阶段
            updateStage(taskId, executionVersion, AnalysisTaskStage.TRANSCRIBING);
            StorageObjectInfo transcriptInfo = executeAsrStage(
                    task,
                    audioInfo,
                    executionVersion,
                    stageMap.get(AnalysisTaskStageCode.ASR.getCode())
            );

            // 5. 执行 OCR 阶段
            updateStage(
                    taskId,
                    executionVersion,
                    AnalysisTaskStage.OCR_RECOGNIZING
            );

            StorageObjectInfo ocrInfo = executeOcrStage(
                    task,
                    media,
                    executionVersion,
                    stageMap.get(
                            AnalysisTaskStageCode.OCR.getCode()
                    )
            );

            // 7. 执行 LLM 阶段
            updateStage(taskId, executionVersion, AnalysisTaskStage.SUMMARIZING);
            executeLlmStage(
                    task,
                    transcriptInfo,
                    ocrInfo,
                    executionVersion,
                    stageMap.get(AnalysisTaskStageCode.LLM_ANALYSIS.getCode())
            );

            // 8. 记录任务完成日志
            log.info("任务执行完成，taskId={}, executionVersion={}",
                    taskId, executionVersion);
            // 注意：这里不再调用 markSucceeded()

        } catch (TaskExecutionLostException e) {

            // 失去执行权，不再更新任务状态
            log.warn("当前线程已失去任务执行资格，taskId={}", taskId);

        } catch (BusinessException e) {

            // 处理业务异常
            log.warn("处理业务异常，taskId={}, executionVersion={}, errorCode={}",
                    taskId, executionVersion, e.getErrorCode());
            safeMarkFailed(taskId, executionVersion, e.getErrorCode());

        } catch (Exception e) {

            // 处理系统异常
            log.error("处理系统异常，taskId={}, executionVersion={}",
                    taskId, executionVersion, e);
            safeMarkFailed(
                    taskId,
                    executionVersion,
                    ErrorCode.INTERNAL_SERVER_ERROR
            );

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

    /**
     * 安全标记阶段执行失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param stageCode 阶段编码
     * @param attemptId 尝试ID
     * @param errorCode 错误码
     */
    private void safeFailStageExecution(
            Long taskId,
            Integer executionVersion,
            AnalysisTaskStageCode stageCode,
            String attemptId,
            ErrorCode errorCode
    ) {

        try {

            analysisTaskTransactionService.failStageExecution(
                    taskId,
                    executionVersion,
                    stageCode,
                    attemptId,
                    errorCode.getCode(),
                    errorCode.getMessage()
            );

        } catch (TaskExecutionLostException e) {

            throw e;

        }  catch (Exception e) {

            log.error(
                    "阶段失败状态持久化异常，taskId={}, executionVersion={}, stageCode={}, attemptId={}, originalErrorCode={}",
                    taskId,
                    executionVersion,
                    stageCode,
                    attemptId,
                    errorCode.getCode(),
                    e
            );

        }
    }

    /**
     * 读取任务对应的三个阶段的记录
     * @param taskId 任务ID
     * @return 三个阶段的记录
     */
    private List<AnalysisTaskStageRecord> loadStageRecords(Long taskId){
        List<AnalysisTaskStageRecord> records = analysisTaskStageMapper.selectByTaskId(taskId);
        // 获取预期阶段的编码
        Set<Integer> expectedCodes = Arrays.stream(AnalysisTaskStageCode.values())
                .map(AnalysisTaskStageCode::getCode)
                .collect(Collectors.toSet());
        // 获取实际阶段的编码
        Set<Integer> actualCodes = records.stream()
                .map(AnalysisTaskStageRecord::getStageCode)
                .collect(Collectors.toSet());
        // 判断长度以及是否相等，确保记录完整且无重复
        if (records.size() == expectedCodes.size() && expectedCodes.equals(actualCodes)) {
            return records;
        } else {
            throw new IllegalStateException("任务阶段记录不完整");
        }
    }

    /**
     * 验证阶段结果
     * @param task 分析任务
     * @param stageRecord 阶段记录
     * @param expectedFingerprint 输入指纹
     * @return 是否验证通过
     */
    private boolean validateStageResult(
            AnalysisTask task,
            AnalysisTaskStageRecord stageRecord,
            String expectedFingerprint
    ) {
        if (expectedFingerprint == null || expectedFingerprint.isBlank()) {
            throw new IllegalArgumentException("当前输入指纹不能为空");
        }
        // 判断输入和处理配置是否一致
        if(!Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )
        || stageRecord.getInputFingerprint() == null
        || !stageRecord.getInputFingerprint().equals(expectedFingerprint)){
            return false;
        }

        return switch (stageRecord.getStageCode()) {
            case 1, 2, 4 -> validateMinioObject(stageRecord);
            case 3 -> validateLlmResult(task.getResultJson());
            default -> throw new IllegalStateException("未知的任务阶段");
        };
    }

    /**
     * 验证Minio对象
     * @param stageRecord 分析任务阶段记录
     * @return 是否验证通过
     */
    private boolean validateMinioObject(
            AnalysisTaskStageRecord stageRecord
    ){
        if (stageRecord == null
                || stageRecord.getOutputObjectKey() == null
                || stageRecord.getOutputObjectKey().isBlank()
                || stageRecord.getOutputSize() == null
                || stageRecord.getOutputSize() <= 0
                || stageRecord.getOutputSha256() == null
                || stageRecord.getOutputSha256().isBlank()) {
            return false;
        }
        try {
            StatObjectResponse statObjectResponse = minioClient.statObject(
                    StatObjectArgs.builder()
                            .bucket(properties.getBucket())
                            .object(stageRecord.getOutputObjectKey())
                            .build()
            );
            if(statObjectResponse.size() != stageRecord.getOutputSize()){
                return false;
            }
            Map<String, String> metadata = statObjectResponse.userMetadata();
            String objectSha256 = metadata == null
                    ? null
                    : metadata.get("sha256");
            if (!Objects.equals(objectSha256, stageRecord.getOutputSha256())) {
                return false;
            }
        }catch (ErrorResponseException e){
            String errorCode = e.errorResponse().code();

            if ("NoSuchKey".equals(errorCode)) {
                // 记录对象不存在的日志
                log.warn("Minio对象不存在，objectKey={}", stageRecord.getOutputObjectKey());
                return false;
            }

            // 其他 MinIO 服务端错误
            log.error("Minio服务端错误，objectKey={}", stageRecord.getOutputObjectKey(), e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }
        catch (Exception e) {
            log.error("Minio对象验证失败，objectKey={}", stageRecord.getOutputObjectKey(), e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

        return true;
    }

    /**
     * 验证LLM结果
     * @param resultJson LLM结果JSON字符串
     * @return 是否验证通过
     */
    private boolean validateLlmResult(String resultJson){
        if(resultJson == null || resultJson.isBlank()){
            log.error("LLM结果为空");
            return false;
        }
        try {
            VideoSummary summary = objectMapper
                    .readerFor(VideoSummary.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(resultJson);

            return VideoSummary.isValid(summary);
        } catch (JsonProcessingException e) {
            log.error("LLM结果解析失败", e);
            return false;
        }
    }

    /**
     * 生成输入指纹
     * @param inputParameters 输入参数
     * @return 输入指纹
     */
    private String generateInputFingerprint(
            Map<String, String> inputParameters
    ){
        //检查输入 Map 是否为 null、为空，或者包含 null 的键和值
        if(inputParameters == null || inputParameters.isEmpty()){
            throw new IllegalArgumentException("输入指纹参数不能为空");
        }
        for (Map.Entry<String, String> entry : inputParameters.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("输入指纹参数不能包含null");
            }
        }

        Map<String, String> sortedParameters =
                new TreeMap<>(inputParameters);

        try {
            byte[] bytes = objectMapper.writeValueAsBytes(sortedParameters);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(bytes);

            return HexFormat.of().formatHex(hash);

        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            log.error("生成输入指纹失败", e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * 执行音频提取阶段
     * @param task 分析任务
     * @param media 媒体文件
     * @param executionVersion 执行版本
     * @param stageRecord 阶段记录
     * @return 存储对象信息
     */
    private StorageObjectInfo executeAudioExtractionStage(
            AnalysisTask task,
            Media media,
            Integer executionVersion,
            AnalysisTaskStageRecord stageRecord
    ){

        // 参数校验
        if (task == null || media == null || stageRecord == null
                || executionVersion == null) {
            throw new IllegalArgumentException("参数不合法");
        }

        if (!Objects.equals(
                task.getExecutionVersion(),
                executionVersion
        )) {
            throw new TaskExecutionLostException(
                    "任务执行版本不匹配，taskId=" + task.getId()
            );
        }

        if (!Objects.equals(
                task.getId(),
                stageRecord.getTaskId()
        )) {
            throw new IllegalArgumentException("阶段记录所属任务不匹配");
        }

        if (!Objects.equals(
                stageRecord.getStageCode(),
                AnalysisTaskStageCode.AUDIO_EXTRACTION.getCode()
        )) {
            throw new IllegalArgumentException("阶段类型不匹配");
        }

        if (media.getFileHash() == null || media.getFileHash().isBlank()
                || media.getObjectKey() == null || media.getObjectKey().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 1. 根据 media.getFileHash() 和 FFmpeg 配置生成输入指纹。
        String inputFingerprint = generateInputFingerprint(Map.of(
                "sourceSha256", media.getFileHash(),
                "ffmpegVersion", ffmpegVersion,
                "pipelineVersion", "audio-extraction-v2",
                "sampleRate", "16000",
                "channels", "1",
                "codec", "pcm_s16le",
                "format", "wav"
        ));
        // 2. 验证历史阶段结果是否可以复用。
        boolean canReuse = validateStageResult(
                task,
                stageRecord,
                inputFingerprint
        );

        // 3. 如果可以复用，直接返回已有的 StorageObjectInfo。
        if (canReuse) {
            return new StorageObjectInfo(
                    stageRecord.getOutputObjectKey(),
                    stageRecord.getOutputSha256(),
                    stageRecord.getOutputSize()
            );
        }

        if (Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )) {
            // 只有旧版本的 SUCCESS 才允许失效
            Integer stageVersion = stageRecord.getExecutionVersion();

            if (stageVersion == null || stageVersion > executionVersion) {
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }

            if (stageVersion.equals(executionVersion)) {
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }

            // 调用 invalidateStage()
            // 4. 如果不能复用，先处理历史成功结果的失效问题。
            int invalidateStageAffectRows = analysisTaskStageMapper.invalidateStage(
                    task.getId(),
                    stageRecord.getStageCode(),
                    executionVersion,
                    stageRecord.getExecutionVersion(),
                    stageRecord.getAttemptId()
            );
            // affectedRows 必须等于 1
            if(invalidateStageAffectRows != 1){
                throw new TaskExecutionLostException(
                        "阶段失效失败，任务执行权可能已丢失，taskId=" + task.getId()
                );
            }
        }

        // 5. 生成新的 attemptId，调用 claimStage() 获取执行权。
        String attemptId = UUID.randomUUID().toString();
        int claimStageAffectRows = analysisTaskStageMapper.claimStage(
                task.getId(),
                stageRecord.getStageCode(),
                executionVersion,
                attemptId
        );
        if (claimStageAffectRows != 1) {
            throw new TaskExecutionLostException(
                    "任务执行丢失，taskId=" + task.getId()
            );
        }

        // 6. 创建临时 WAV 文件，调用 mediaProcessingService.prepareAudio()。
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("audio-", ".wav");
            mediaProcessingService.prepareAudio(
                    media.getObjectKey(),
                    tempFile
            );
            String objectKey = String.format(
                    "analysis/%d/audio/%d/%s.wav",
                    task.getId(),
                    executionVersion,
                    attemptId
            );
            // 7. 使用 uploadWithChecksum() 上传 MinIO。
            StorageObjectInfo storageObjectInfo = objectStorageService.uploadWithChecksum(
                    objectKey,
                    tempFile,
                    "audio/wav"
            );
            // 8. 调用事务服务提交阶段成功。
            analysisTaskTransactionService.completeAudioExtractionStage(
                    task.getId(),
                    executionVersion,
                    attemptId,
                    inputFingerprint,
                    storageObjectInfo
            );
            return storageObjectInfo;

        }catch (TaskExecutionLostException e) {

            // 当前线程已经失去执行资格
            log.warn(
                    "音频提取阶段执行权丢失，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId
            );

            throw e;

        } catch (BusinessException e) {

            // 业务异常：使用原有错误码和错误信息
            ErrorCode errorCode = e.getErrorCode();

            log.warn(
                    "音频提取阶段业务执行失败，taskId={}, errorCode={}",
                    task.getId(), errorCode.getCode()
            );

            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.AUDIO_EXTRACTION,
                    attemptId,
                    errorCode
            );

            throw e;

        }catch (Exception e) {

            // 系统异常：记录完整异常堆栈
            log.error(
                    "音频提取阶段发生系统异常，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId, e
            );

            ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;

            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.AUDIO_EXTRACTION,
                    attemptId,
                    errorCode
            );

            throw new RuntimeException("音频提取阶段执行失败", e);

        } finally {
            // 9. 清理临时文件。
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException e) {
                    log.warn("临时音频文件清理失败", e);
                }
            }
        }

    }

    /**
     * 执行 ASR 阶段
     * @param task 分析任务
     * @param audioInfo 音频信息
     * @param executionVersion 执行版本
     * @param stageRecord 阶段记录
     * @return 存储对象信息
     */
    private StorageObjectInfo executeAsrStage(
            AnalysisTask task,
            StorageObjectInfo audioInfo,
            Integer executionVersion,
            AnalysisTaskStageRecord stageRecord
    ){

        // 参数校验
        if (task == null || audioInfo == null || stageRecord == null
                || executionVersion == null) {
            throw new IllegalArgumentException("参数不合法");
        }

        if (!Objects.equals(
                task.getExecutionVersion(),
                executionVersion
        )) {
            throw new TaskExecutionLostException(
                    "任务执行版本不匹配，taskId=" + task.getId()
            );
        }

        if (!Objects.equals(
                task.getId(),
                stageRecord.getTaskId()
        )) {
            throw new IllegalArgumentException("阶段记录所属任务不匹配");
        }

        if (!Objects.equals(
                stageRecord.getStageCode(),
                AnalysisTaskStageCode.ASR.getCode()
        )) {
            throw new IllegalArgumentException("阶段类型不匹配");
        }

        if (audioInfo.sha256() == null || audioInfo.sha256().isBlank()
                || audioInfo.objectKey() == null || audioInfo.objectKey().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 生成ASR指纹
        String inputFingerprint = generateInputFingerprint(Map.of(
                "sourceSha256", audioInfo.sha256(),
                "provider", "siliconFlow",
                "baseUrl", siliconFlowProperties.getBaseUrl(),
                "asrModel", siliconFlowProperties.getAsrModel(),
                "pipelineVersion", "asr-v2",
                "schemaVersion", String.valueOf(TranscriptDocument.CURRENT_SCHEMA_VERSION),
                "segmentSeconds", String.valueOf(ASR_SEGMENT_SECONDS),
                "audioTimelineVersion", "timeline-v1"
        ));

        // 检查历史结果能否复用
        boolean canReuse = validateStageResult(
                task,
                stageRecord,
                inputFingerprint
        );

        if (canReuse) {
            return new StorageObjectInfo(
                    stageRecord.getOutputObjectKey(),
                    stageRecord.getOutputSha256(),
                    stageRecord.getOutputSize()
            );
        }

        if (Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )) {
            // 只有旧版本的 SUCCESS 才允许失效
            Integer stageVersion = stageRecord.getExecutionVersion();
            if (stageVersion == null) {
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }
            if (stageVersion.equals(executionVersion)) {
                // 当前执行版本已经成功，但结果不可复用
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }

            if (stageVersion > executionVersion) {
                // 阶段记录版本竟然比当前任务版本还大
                // 属于数据状态异常
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }

            // 调用 invalidateStage()
            // 4. 如果不能复用，先处理历史成功结果的失效问题。
            int invalidateStageAffectRows = analysisTaskStageMapper.invalidateStage(
                    task.getId(),
                    stageRecord.getStageCode(),
                    executionVersion,
                    stageRecord.getExecutionVersion(),
                    stageRecord.getAttemptId()
            );
            // affectedRows 必须等于 1
            if(invalidateStageAffectRows != 1){
                throw new TaskExecutionLostException(
                        "阶段失效失败，任务执行权可能已丢失，taskId=" + task.getId()
                );
            }
        }

        // 获取ASR阶段执行权
        String attemptId = UUID.randomUUID().toString();
        int claimStageAffectRows = analysisTaskStageMapper.claimStage(
                task.getId(),
                stageRecord.getStageCode(),
                executionVersion,
                attemptId
        );

        if (claimStageAffectRows != 1) {
            throw new TaskExecutionLostException(
                    "任务执行丢失，taskId=" + task.getId()
            );
        }

        Path tempFile = null;
        Path tempJson = null;
        // 下载WAV文件

        try {

            tempFile = Files.createTempFile("asr-", ".wav");

            // 下载完成后立即关闭输入流
            try (InputStream audioStream =
                         objectStorageService.download(audioInfo.objectKey())) {

                Files.copy(
                        audioStream,
                        tempFile,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }

            // 调用分段ASR服务
            List<TranscriptSegment> segments =
                    segmentedASRService.transcribe(
                            tempFile,
                            ASR_SEGMENT_SECONDS
                    );

            // 创建结构化转录文档
            TranscriptDocument document = new TranscriptDocument(
                    TranscriptDocument.CURRENT_SCHEMA_VERSION,
                    segments
            );

            if (!TranscriptDocument.isValid(document)) {
                throw new BusinessException(ErrorCode.ASR_INVALID_RESPONSE);
            }

            // 创建临时JSON文件
            tempJson = Files.createTempFile("asr-", ".json");

            objectMapper.writeValue(
                    tempJson.toFile(),
                    document
            );

            // 上传至MinIO
            String objectKey = String.format(
                    "analysis/%d/asr/%d/%s.json",
                    task.getId(),
                    executionVersion,
                    attemptId
            );

            StorageObjectInfo storageObjectInfo =
                    objectStorageService.uploadWithChecksum(
                            objectKey,
                            tempJson,
                            "application/json"
                    );

            // 完成ASR阶段
            analysisTaskTransactionService.completeAsrStage(
                    task.getId(),
                    executionVersion,
                    attemptId,
                    inputFingerprint,
                    storageObjectInfo
            );

            return storageObjectInfo;

        } catch (TaskExecutionLostException e) {

            // 当前线程已经失去执行资格
            log.warn(
                    "ASR阶段执行权丢失，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId
            );

            throw e;

        } catch (BusinessException e) {

            // 业务异常：使用原有错误码和错误信息
            ErrorCode errorCode = e.getErrorCode();

            log.warn(
                    "ASR阶段业务执行失败，taskId={}, errorCode={}",
                    task.getId(), errorCode.getCode()
            );

            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.ASR,
                    attemptId,
                    errorCode
            );

            throw e;

        } catch (Exception e) {

        // 记录系统异常堆栈
        log.error(
                "ASR阶段执行失败，taskId={}, executionVersion={}, attemptId={}",
                task.getId(), executionVersion, attemptId, e
        );

        // 使用通用系统错误码
        ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;

        // 安全标记阶段失败
        safeFailStageExecution(
                task.getId(),
                executionVersion,
                AnalysisTaskStageCode.ASR,
                attemptId,
                errorCode
        );

        throw new RuntimeException("ASR阶段执行失败", e);
    } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException e) {
                    log.warn("临时文件清理失败", e);
                }
            }
            if (tempJson != null) {
                try {
                    Files.deleteIfExists(tempJson);
                } catch (IOException e) {
                    log.warn("临时文件清理失败", e);
                }
            }
        }
    }

    /**
     * 执行LLM阶段
     * @param task 任务
     * @param transcriptInfo 转录结果信息
     * @param executionVersion 执行版本
     * @param stageRecord 阶段记录
     * @return 视频摘要
     */
    private VideoSummary executeLlmStage(
            AnalysisTask task,
            StorageObjectInfo transcriptInfo,
            StorageObjectInfo ocrInfo,
            Integer executionVersion,
            AnalysisTaskStageRecord stageRecord
    ){

        // 参数校验
        if (task == null
                || transcriptInfo == null
                || ocrInfo == null
                || stageRecord == null
                || executionVersion == null
                || executionVersion <= 0) {

            throw new IllegalArgumentException("参数不合法");
        }

        if (!Objects.equals(
                task.getExecutionVersion(),
                executionVersion
        )) {
            throw new TaskExecutionLostException(
                    "任务执行版本不匹配，taskId=" + task.getId()
            );
        }

        if (!Objects.equals(
                task.getId(),
                stageRecord.getTaskId()
        )) {
            throw new IllegalArgumentException("阶段记录所属任务不匹配");
        }

        if (!Objects.equals(
                stageRecord.getStageCode(),
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode()
        )) {
            throw new IllegalArgumentException("阶段类型不匹配");
        }

        if (transcriptInfo.sha256() == null
                || transcriptInfo.sha256().isBlank()
                || transcriptInfo.objectKey() == null
                || transcriptInfo.objectKey().isBlank()
                || transcriptInfo.size() <= 0
                || ocrInfo.sha256() == null
                || ocrInfo.sha256().isBlank()
                || ocrInfo.objectKey() == null
                || ocrInfo.objectKey().isBlank()
                || ocrInfo.size() <= 0) {

            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 生成LLM指纹
        String inputFingerprint = generateInputFingerprint(
                Map.ofEntries(
                        Map.entry(
                                "transcriptSha256",
                                transcriptInfo.sha256()
                        ),
                        Map.entry(
                                "ocrSha256",
                                ocrInfo.sha256()
                        ),
                        Map.entry("provider", "siliconFlow"),
                        Map.entry(
                                "baseUrl",
                                siliconFlowProperties.getBaseUrl()
                        ),
                        Map.entry(
                                "llmModel",
                                siliconFlowProperties.getLlmModel()
                        ),
                        Map.entry(
                                "llmTemperature",
                                String.valueOf(
                                        siliconFlowProperties.getLlmTemperature()
                                )
                        ),
                        Map.entry(
                                "llmMaxTokens",
                                String.valueOf(
                                        siliconFlowProperties.getLlmMaxTokens()
                                )
                        ),
                        Map.entry("promptVersion", "video-summary-v2"),
                        Map.entry("schemaVersion", "video-summary-v1"),
                        Map.entry("fusionVersion", "video-context-v1"),
                        Map.entry("formatterVersion", "context-formatter-v1")
                )
        );

        Integer stageVersion = stageRecord.getExecutionVersion();

        if (stageVersion == null
                || stageVersion < 0
                || stageVersion > executionVersion) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        boolean stageSucceeded = Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        // LLM 成功本应与主任务成功在同一个事务中完成
        if (stageSucceeded
                && (stageVersion <= 0
                || stageVersion.equals(executionVersion)
                || stageRecord.getAttemptId() == null
                || stageRecord.getAttemptId().isBlank())) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 检查历史结果能否服用
        boolean canReuse = validateStageResult(
                task,
                stageRecord,
                inputFingerprint
        );



        if (canReuse){
            try {
                VideoSummary summary = objectMapper.readValue(
                        task.getResultJson(),
                        VideoSummary.class
                );
                if (!VideoSummary.isValid(summary)) {
                    throw new BusinessException(
                            ErrorCode.INTERNAL_SERVER_ERROR
                    );
                }

                analysisTaskTransactionService.completeLlmStageByReuse(
                        task.getId(),
                        executionVersion,
                        stageRecord.getExecutionVersion(),
                        stageRecord.getAttemptId(),
                        inputFingerprint,
                        task.getResultJson()
                );

                return summary;

            } catch (JsonProcessingException e) {
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }
        }

        if (Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )) {
            // 只有旧版本的 SUCCESS 才允许失效
            if (stageVersion.equals(executionVersion)) {
                // 当前执行版本已经成功，但结果不可复用
                throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
            }

            // 调用 invalidateStage()
            // 4. 如果不能复用，先处理历史成功结果的失效问题。
            int invalidateStageAffectRows = analysisTaskStageMapper.invalidateStage(
                    task.getId(),
                    stageRecord.getStageCode(),
                    executionVersion,
                    stageRecord.getExecutionVersion(),
                    stageRecord.getAttemptId()
            );
            // affectedRows 必须等于 1
            if(invalidateStageAffectRows != 1){
                throw new TaskExecutionLostException(
                        "阶段失效失败，任务执行权可能已丢失，taskId=" + task.getId()
                );
            }
        }

        // 生成attemptId
        String attemptId = UUID.randomUUID().toString();
        // 获取LLM阶段执行权
        int claimStageAffectRows = analysisTaskStageMapper.claimStage(
                task.getId(),
                stageRecord.getStageCode(),
                executionVersion,
                attemptId
        );

        if (claimStageAffectRows != 1) {
            throw new TaskExecutionLostException(
                    "任务执行丢失，taskId=" + task.getId()
            );
        }

        // 执行LLM分析
        try {

            TranscriptDocument transcriptDocument;
            OCRDocument ocrDocument;

            try {

                transcriptDocument = transcriptArtifactReader.readDocument(
                        transcriptInfo.objectKey()
                );

                ocrDocument = ocrArtifactReader.readDocument(
                        ocrInfo.objectKey()
                );

            } catch (JsonProcessingException | IllegalArgumentException e) {

                log.warn("LLM输入产物不合法，taskId={}", task.getId(), e);

                throw new BusinessException(ErrorCode.LLM_INVALID_INPUT);
            }

            // 上下文融合
            List<VideoContextSegment> contextSegments =
                    videoContextService.fuse(
                            transcriptDocument,
                            ocrDocument
                    );

            // 上下文格式化
            String context = videoContextFormatter.format(
                    contextSegments
            );

            // 校验上下文
            if (context == null || context.isBlank()) {
                throw new BusinessException(
                        ErrorCode.LLM_INVALID_INPUT
                );
            }

            // 调用大模型
            VideoSummary summary = llmService.summarize(context);

            // 序列化结果
            String resultJson =
                    objectMapper.writeValueAsString(summary);

            // 在同一个事务内完成 LLM 阶段和主任务
            analysisTaskTransactionService.completeLlmStage(
                    task.getId(),
                    executionVersion,
                    attemptId,
                    inputFingerprint,
                    resultJson
            );

            return summary;


        } catch (TaskExecutionLostException e) {
            throw e;
        } catch (BusinessException e) {

            ErrorCode errorCode = e.getErrorCode();
            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.LLM_ANALYSIS,
                    attemptId,
                    errorCode
            );

            throw e;

        }  catch (Exception e) {

            // 记录异常堆栈
            log.error(
                    "LLM阶段执行失败，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId, e
            );

            ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;

            // 安全标记阶段失败
            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.LLM_ANALYSIS,
                    attemptId,
                    errorCode
            );

            throw new RuntimeException("LLM阶段执行失败", e);
        }

    }

    /**
     * 读取转录文本
     * @param transcriptInfo 转录文本信息
     * @return 转录文本内容
     * @throws IOException 读取转录文本内容时发生IO异常
     */
    private String readTranscriptText(
            StorageObjectInfo transcriptInfo
    ) throws IOException {

        try {

            return transcriptArtifactReader.readPlainText(
                    transcriptInfo.objectKey()
            );

        } catch (IllegalArgumentException e) {

            throw new BusinessException(
                    ErrorCode.LLM_INVALID_INPUT
            );
        }

    }

    /**
     * 执行OCR阶段
     * @param task 任务
     * @param media 媒体文件
     * @param executionVersion 执行版本
     * @param stageRecord 阶段记录
     * @return 输出存储对象信息
     */
    private StorageObjectInfo executeOcrStage(
            AnalysisTask task,
            Media media,
            Integer executionVersion,
            AnalysisTaskStageRecord stageRecord
    ) {

        // 参数校验
        if (task == null || media == null || stageRecord == null
                || executionVersion == null) {
            throw new IllegalArgumentException("参数不合法");
        }

        if (!Objects.equals(
                task.getExecutionVersion(),
                executionVersion
        )) {
            throw new TaskExecutionLostException(
                    "任务执行版本不匹配，taskId=" + task.getId()
            );
        }

        if (!Objects.equals(
                task.getId(),
                stageRecord.getTaskId()
        )) {
            throw new IllegalArgumentException("阶段记录所属任务不匹配");
        }

        if (!Objects.equals(
                stageRecord.getStageCode(),
                AnalysisTaskStageCode.OCR.getCode()
        )) {
            throw new IllegalArgumentException("阶段类型不匹配");
        }

        if (media.getFileHash() == null || media.getFileHash().isBlank()
                || media.getObjectKey() == null || media.getObjectKey().isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 生成OCR指纹
        String inputFingerprint = generateInputFingerprint(Map.of(
                "sourceSha256", media.getFileHash(),
                "provider", "siliconFlow",
                "baseUrl", siliconFlowProperties.getBaseUrl(),
                "ocrModel", siliconFlowProperties.getOcrModel(),
                "ocrMaxTokens", String.valueOf(siliconFlowProperties.getOcrMaxTokens()),
                "ffmpegVersion", ffmpegVersion,
                "intervalSeconds", String.valueOf(OCR_INTERVAL_SECONDS),
                "promptVersion", "ocr-prompt-v1",
                "pipelineVersion", "video-ocr-v1",
                "schemaVersion", String.valueOf(OCRDocument.CURRENT_SCHEMA_VERSION)
        ));

        // 阶段版本校验
        Integer stageVersion = stageRecord.getExecutionVersion();

        if (stageVersion == null
                || stageVersion < 0
                || stageVersion > executionVersion) {

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        }

        // 历史结果复用
        boolean canReuse = validateStageResult(
                task,
                stageRecord,
                inputFingerprint
        );

        if (canReuse) {
            return new StorageObjectInfo(
                    stageRecord.getOutputObjectKey(),
                    stageRecord.getOutputSha256(),
                    stageRecord.getOutputSize()
            );
        }

        if (Objects.equals(
                stageRecord.getStatus(),
                AnalysisTaskStageStatus.SUCCESS.getCode()
        )) {
            // 当前版本已经成功，但结果不可复用
            if (stageVersion.equals(executionVersion)) {
                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR
                );
            }
            // 调用 invalidateStage()
            // 如果不能复用，先处理历史成功结果的失效问题。
            int invalidateStageAffectRows = analysisTaskStageMapper.invalidateStage(
                    task.getId(),
                    stageRecord.getStageCode(),
                    executionVersion,
                    stageRecord.getExecutionVersion(),
                    stageRecord.getAttemptId()
            );
            // affectedRows 必须等于 1
            if(invalidateStageAffectRows != 1){
                throw new TaskExecutionLostException(
                        "阶段失效失败，任务执行权可能已丢失，taskId=" + task.getId()
                );
            }
        }

        // 抢占阶段执行权
        String attemptId = UUID.randomUUID().toString();

        int affectedRows = analysisTaskStageMapper.claimStage(
                task.getId(),
                AnalysisTaskStageCode.OCR.getCode(),
                executionVersion,
                attemptId
        );

        if (affectedRows != 1) {
            throw new TaskExecutionLostException(
                    "OCR阶段执行权丢失，taskId=" + task.getId()
            );
        }

        // 核心业务逻辑
        Path tempVideo = null;
        Path tempJson = null;

        try {
            tempVideo = Files.createTempFile("ocr-video-", ".tmp");

            try (InputStream videoStream =
                         objectStorageService.download(media.getObjectKey())) {

                Files.copy(
                        videoStream,
                        tempVideo,
                        StandardCopyOption.REPLACE_EXISTING
                );

            }

            // 执行多帧OCR
            List<OCRFrame> frames = videoOCRService.recognize(
                    tempVideo,
                    OCR_INTERVAL_SECONDS
            );

            // 构造OCRDocument
            OCRDocument document = new OCRDocument(
                    OCRDocument.CURRENT_SCHEMA_VERSION,
                    frames
            );

            if (!OCRDocument.isValid(document)) {
                throw new BusinessException(
                        ErrorCode.OCR_INVALID_RESPONSE
                );
            }

            // 序列化为JSON
            tempJson = Files.createTempFile("ocr-result-", ".json");

            objectMapper.writeValue(
                    tempJson.toFile(),
                    document
            );

            // 上传MinIO
            String objectKey = String.format(
                    Locale.ROOT,
                    "analysis/%d/ocr/%d/%s.json",
                    task.getId(),
                    executionVersion,
                    attemptId
            );

            StorageObjectInfo storageObjectInfo =
                    objectStorageService.uploadWithChecksum(
                            objectKey,
                            tempJson,
                            "application/json"
                    );

            // 提交OCR结果
            analysisTaskTransactionService.completeOcrStage(
                    task.getId(),
                    executionVersion,
                    attemptId,
                    inputFingerprint,
                    storageObjectInfo
            );

            return storageObjectInfo;

        } catch (TaskExecutionLostException e) {

            // 当前线程已经失去执行资格
            log.warn(
                    "OCR阶段执行权丢失，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId
            );

            throw e;

        } catch (BusinessException e) {

            // 业务异常：使用原有错误码和错误信息
            ErrorCode errorCode = e.getErrorCode();

            log.warn(
                    "OCR阶段业务执行失败，taskId={}, errorCode={}",
                    task.getId(), errorCode.getCode()
            );

            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.OCR,
                    attemptId,
                    errorCode
            );

            throw e;

        } catch (Exception e) {

            // 记录系统异常堆栈
            log.error(
                    "OCR阶段执行失败，taskId={}, executionVersion={}, attemptId={}",
                    task.getId(), executionVersion, attemptId, e
            );

            // 使用通用系统错误码
            ErrorCode errorCode = ErrorCode.INTERNAL_SERVER_ERROR;

            // 安全标记阶段失败
            safeFailStageExecution(
                    task.getId(),
                    executionVersion,
                    AnalysisTaskStageCode.OCR,
                    attemptId,
                    errorCode
            );

            throw new RuntimeException("OCR阶段执行失败", e);
        } finally {
            if (tempVideo != null) {
                try {
                    Files.deleteIfExists(tempVideo);
                } catch (IOException e) {
                    log.error("临时文件清理失败{}", tempVideo, e);
                }
            }
            if (tempJson != null) {
                try {
                    Files.deleteIfExists(tempJson);
                } catch (IOException e) {
                    log.error("临时文件清理失败{}", tempJson, e);
                }
            }
        }

    }

}