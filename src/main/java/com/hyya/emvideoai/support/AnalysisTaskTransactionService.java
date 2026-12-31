package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.service.VideoOCRService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * @author:  hyya
 * @date:  2026/12/14
 * @description: 任务事务服务类
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisTaskTransactionService {

    private final AnalysisTaskMapper analysisTaskMapper;

    private final AnalysisTaskStageMapper analysisTaskStageMapper;

    /**
     * 主任务执行权管理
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
     * 阶段结果失效管理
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

    /**
     * 完成音频提取阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param attemptId 阶段执行实例
     * @param inputFingerprint 输入指纹
     * @param storageObjectInfo 存储对象信息
     */
    @Transactional(rollbackFor = Exception.class)
    public void completeAudioExtractionStage(
            Long taskId,
            Integer executionVersion,
            String attemptId,
            String inputFingerprint,
            StorageObjectInfo storageObjectInfo
    ){

        if(taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || attemptId == null || attemptId.isBlank()
                || inputFingerprint == null || inputFingerprint.isBlank()
                || storageObjectInfo == null){
            throw new IllegalArgumentException("参数不能为空");
        }

        if (storageObjectInfo.objectKey() == null || storageObjectInfo.objectKey().isBlank()
                || storageObjectInfo.sha256() == null || storageObjectInfo.sha256().isBlank()
                || storageObjectInfo.size() <= 0) {
            throw new IllegalArgumentException("storageObjectInfo 数据不合法");
        }

        int affectedRows = analysisTaskStageMapper.completeStage(
                taskId,
                AnalysisTaskStageCode.AUDIO_EXTRACTION.getCode(),
                executionVersion,
                attemptId,
                storageObjectInfo.objectKey(),
                storageObjectInfo.sha256(),
                inputFingerprint,
                storageObjectInfo.size()
        );
        if (affectedRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }
    }


    /**
     * 完成ASR阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param attemptId 阶段执行实例
     * @param inputFingerprint 输入指纹
     * @param storageObjectInfo 存储对象信息
     */
    @Transactional(rollbackFor = Exception.class)
    public void completeAsrStage(
            Long taskId,
            Integer executionVersion,
            String attemptId,
            String inputFingerprint,
            StorageObjectInfo storageObjectInfo
    ) {
        if (taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || attemptId == null || attemptId.isBlank()
                || inputFingerprint == null || inputFingerprint.isBlank()
                || storageObjectInfo == null) {
            throw new IllegalArgumentException("参数不能为空");
        }

        // 1. 检查 storageObjectInfo 是否有效。
        if (storageObjectInfo.objectKey() == null || storageObjectInfo.objectKey().isBlank()
                || storageObjectInfo.sha256() == null || storageObjectInfo.sha256().isBlank()
                || storageObjectInfo.size() <= 0) {
            throw new IllegalArgumentException("storageObjectInfo 数据不合法");
        }

        // 2. 调用 analysisTaskStageMapper.completeStage()。
        int affectedRows = analysisTaskStageMapper.completeStage(
                taskId,
                AnalysisTaskStageCode.ASR.getCode(),
                executionVersion,
                attemptId,
                storageObjectInfo.objectKey(),
                storageObjectInfo.sha256(),
                inputFingerprint,
                storageObjectInfo.size()
        );
        if (affectedRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

    }

    /**
     * 完成LLM阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param attemptId 阶段执行实例
     * @param inputFingerprint 输入指纹
     * @param resultJson 结果JSON
     */
    @Transactional(rollbackFor = Exception.class)
    public void completeLlmStage(
            Long taskId,
            Integer executionVersion,
            String attemptId,
            String inputFingerprint,
            String resultJson
    ){
        // 1. 参数校验
        if(taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || attemptId == null || attemptId.isBlank()
                || inputFingerprint == null || inputFingerprint.isBlank()
                || resultJson == null || resultJson.isBlank()){
            throw new IllegalArgumentException("参数不能为空");
        }

        // 2. 调用 analysisTaskStageMapper.completeStage()
        int completeStageAffectedRows = analysisTaskStageMapper.completeStage(
                taskId,
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                executionVersion,
                attemptId,
                null,
                null,
                inputFingerprint,
                null
        );



        // 3. 判断受影响行数
        if (completeStageAffectedRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

        // 4. 标记主任务为完成
        int markSucceededAffectRows = analysisTaskMapper.markSucceeded(
                taskId,
                executionVersion,
                resultJson
        );

        if (markSucceededAffectRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

    }

    @Transactional(rollbackFor = Exception.class)
    public void completeLlmStageByReuse(
            Long taskId,
            Integer executionVersion,
            Integer expectedStageVersion,
            String expectedAttemptId,
            String inputFingerprint,
            String resultJson
    ){
        if(taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || expectedStageVersion == null || expectedStageVersion <= 0
                || expectedStageVersion >= executionVersion
                || expectedAttemptId == null || expectedAttemptId.isBlank()
                || inputFingerprint == null || inputFingerprint.isBlank()
                || resultJson == null || resultJson.isBlank()){
            throw new IllegalArgumentException("参数不合法");
        }

        int affectRows = analysisTaskMapper.markSucceededByLlmReuse(
                taskId,
                executionVersion,
                expectedStageVersion,
                expectedAttemptId,
                inputFingerprint,
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                resultJson
        );
        if (affectRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }
    }

    /**
     * 标记执行阶段失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param stageCode 阶段码
     * @param attemptId 阶段执行实例
     * @param errorCode 错误码
     * @param errorMessage 错误信息
     */
    @Transactional(rollbackFor = Exception.class)
    public void failStageExecution(
            Long taskId,
            Integer executionVersion,
            AnalysisTaskStageCode stageCode,
            String attemptId,
            Integer errorCode,
            String errorMessage
    ){

        // 参数校验
        if (taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || stageCode == null
                || attemptId == null || attemptId.isBlank()
                || errorCode == null
                || errorMessage == null || errorMessage.isBlank()) {
            throw new IllegalArgumentException("失败阶段参数不合法");
        }

        int failStageAffectRows = analysisTaskStageMapper.failStage(
                taskId,
                stageCode.getCode(),
                executionVersion,
                attemptId,
                errorCode,
                errorMessage
        );

        if (failStageAffectRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

        int markFailedAffectRows = analysisTaskMapper.markFailed(
                taskId,
                executionVersion,
                errorCode,
                errorMessage
        );

        if (markFailedAffectRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

    }

    /**
     * 根据任务ID和执行版本抢占任务
     * @param taskId 任务ID
     * @param expectedExecutionVersion 预期执行版本
     * @return 抢占成功返回任务信息，否则返回null
     */
    @Transactional(rollbackFor = Exception.class)
    public AnalysisTask claimAndLoadByVersion(
            Long taskId,
            Integer expectedExecutionVersion
    ) {

        // 1. 参数校验
        if (taskId == null || taskId <= 0
                || expectedExecutionVersion == null
                || expectedExecutionVersion < 0) {

            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 2. CAS抢占任务
        int affectedRows = analysisTaskMapper.claimTaskByVersion(
                taskId,
                expectedExecutionVersion
        );

        // 3. 未获得执行资格
        if (affectedRows == 0) {
            return null;
        }

        if (affectedRows != 1) {
            throw new IllegalStateException(
                    "任务抢占结果异常，taskId=" + taskId
            );
        }

        // 4. 查询抢占后的任务
        AnalysisTask task = analysisTaskMapper.selectById(taskId);

        if (task == null) {
            throw new IllegalStateException(
                    "抢占成功后未查询到任务，taskId=" + taskId
            );
        }

        // 5. 校验任务状态及新执行版本
        if (!Objects.equals(
                task.getStatus(),
                AnalysisTaskStatus.RUNNING.getCode()
        ) || !Objects.equals(
                task.getExecutionVersion(),
                expectedExecutionVersion + 1
        )) {

            throw new IllegalStateException(
                    "抢占后的任务状态或版本异常，taskId=" + taskId
            );
        }

        return task;
    }

    /**
     * 完成OCR阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param attemptId 阶段执行实例
     * @param inputFingerprint 输入指纹
     * @param storageObjectInfo 输出存储对象信息
     */
    @Transactional(rollbackFor = Exception.class)
    public void completeOcrStage(
            Long taskId,
            Integer executionVersion,
            String attemptId,
            String inputFingerprint,
            StorageObjectInfo storageObjectInfo
    ) {
        // 参数校验
        if (taskId == null || taskId <= 0
                || executionVersion == null || executionVersion <= 0
                || attemptId == null || attemptId.isBlank()
                || inputFingerprint == null || inputFingerprint.isBlank()
                || storageObjectInfo == null) {
            throw new IllegalArgumentException("参数不合法");
        }

        // 检查storageObjectInfo
        if (storageObjectInfo.objectKey() == null || storageObjectInfo.objectKey().isBlank()
                || storageObjectInfo.sha256() == null || storageObjectInfo.sha256().isBlank()
                || storageObjectInfo.size() <= 0) {
            throw new IllegalArgumentException("storageObjectInfo 数据不合法");
        }

        // 调用completeStage
        int completeStageAffectedRows = analysisTaskStageMapper.completeStage(
                taskId,
                AnalysisTaskStageCode.OCR.getCode(),
                executionVersion,
                attemptId,
                storageObjectInfo.objectKey(),
                storageObjectInfo.sha256(),
                inputFingerprint,
                storageObjectInfo.size()
        );
        if (completeStageAffectedRows != 1) {
            throw new TaskExecutionLostException("任务执行丢失，taskId=" + taskId);
        }

    }



}