package com.hyya.emvideoai.mapper;


import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface AnalysisTaskStageMapper
        extends BaseMapper<AnalysisTaskStageRecord> {

    /**
     * 根据任务ID查询全部阶段记录
     * @param taskId 任务ID
     * @return 阶段记录列表
     */
    @Select("""
        SELECT *
        FROM analysis_task_stage
        WHERE task_id = #{taskId}
        ORDER BY stage_code
        """)
    List<AnalysisTaskStageRecord> selectByTaskId(
            @Param("taskId") Long taskId
    );

    /**
     * 获取阶段执行权
      * @param taskId 任务ID
      * @param stageCode 阶段码
      * @param executionVersion 执行版本
      * @param attemptId 尝试ID
     * @return 受影响行数
     */
    @Update("""
        update analysis_task_stage s
        join analysis_task t on s.task_id = t.id
        set s.status = 1,
            s.attempt_count = s.attempt_count + 1,
            s.execution_version = #{executionVersion},
            s.attempt_id = #{attemptId},
            s.start_time = NOW(),
            s.finish_time = null,
            s.error_code = null,
            s.error_message = null
        where s.task_id = #{taskId}
            and s.status in (0, 1, 3)
            and s.stage_code = #{stageCode}
            and s.execution_version < #{executionVersion}
            and t.status = 1
            and t.execution_version = #{executionVersion}
    """)
    int claimStage(
            @Param("taskId") Long taskId,
            @Param("stageCode") Integer stageCode,
            @Param("executionVersion") Integer executionVersion,
            @Param("attemptId") String attemptId
    );


    /**
     * 提交阶段成功结果
     * @param taskId 任务ID
     * @param stageCode 阶段码
     * @param executionVersion 执行版本
     * @param attemptId 尝试ID
     * @param outputObjectKey 输出对象键
     * @param outputSha256 输出SHA256
     * @param outputSize 输出大小
     * @return 受影响行数
     */
    @Update("""
        update analysis_task_stage s
        JOIN analysis_task t ON s.task_id = t.id
        set s.status = 2,
            s.finish_time = NOW(),
            s.error_code = null,
            s.error_message = null,
            s.output_object_key = #{outputObjectKey},
            s.output_sha256 = #{outputSha256},
            s.output_size = #{outputSize},
            s.input_fingerprint = #{inputFingerprint}
        where s.task_id = #{taskId}
            and s.status = 1
            and s.stage_code = #{stageCode}
            and s.execution_version = #{executionVersion}
            and s.attempt_id = #{attemptId}
            and t.status = 1
            and t.execution_version = #{executionVersion}
    """)
    int completeStage(
            @Param("taskId") Long taskId,
            @Param("stageCode") Integer stageCode,
            @Param("executionVersion") Integer executionVersion,
            @Param("attemptId") String attemptId,
            @Param("outputObjectKey") String outputObjectKey,
            @Param("outputSha256") String outputSha256,
            @Param("inputFingerprint") String inputFingerprint,
            @Param("outputSize") Long outputSize
    );

    /**
     * 记录阶段执行失败
     * @param taskId 任务ID
     * @param stageCode 阶段码
     * @param executionVersion 执行版本
     * @param attemptId 尝试ID
     * @param errorCode 错误码
     * @param errorMessage 错误信息
     * @return 受影响行数
     */
    @Update("""
        update analysis_task_stage s
        JOIN analysis_task t ON s.task_id = t.id
        set s.status = 3,
            s.finish_time = NOW(),
            s.error_code = #{errorCode},
            s.error_message = #{errorMessage},
            s.output_object_key = NULL,
            s.output_sha256 = NULL,
            s.output_size = NULL
        where s.task_id = #{taskId}
            and s.status = 1
            and s.stage_code = #{stageCode}
            and s.execution_version = #{executionVersion}
            and s.attempt_id = #{attemptId}
            and t.status = 1
            and t.execution_version = #{executionVersion}
    """)
    int failStage(
            @Param("taskId") Long taskId,
            @Param("stageCode") Integer stageCode,
            @Param("executionVersion") Integer executionVersion,
            @Param("attemptId") String attemptId,
            @Param("errorCode") Integer errorCode,
            @Param("errorMessage") String errorMessage
    );

    /**
     * 让历史成功结果失效
     * @param taskId 任务ID
     * @param stageCode 阶段码
     * @param executionVersion 执行版本
     * @param expectedStageVersion 预期阶段版本
     * @param expectedAttemptId 预期尝试ID
     * @return 受影响行数
     */
    @Update("""
        update analysis_task_stage s
        JOIN analysis_task t ON s.task_id = t.id
        set s.status = 0,
            s.attempt_id = null,
            s.input_fingerprint = null,
            s.output_object_key = null,
            s.output_sha256 = null,
            s.output_size = null,
            s.start_time = null,
            s.finish_time = null,
            s.error_code = null,
            s.error_message = null
        where s.task_id = #{taskId}
            and s.status = 2
            and s.stage_code = #{stageCode}
            and s.execution_version < #{executionVersion}
            and s.execution_version = #{expectedStageVersion}
            and s.attempt_id = #{expectedAttemptId}
            and t.status = 1
            and t.execution_version = #{executionVersion}
    """)
    int invalidateStage(
            @Param("taskId") Long taskId,
            @Param("stageCode") Integer stageCode,
            @Param("executionVersion") Integer executionVersion,
            @Param("expectedStageVersion") Integer expectedStageVersion,
            @Param("expectedAttemptId") String expectedAttemptId
    );

    /**
     * 根据任务ID和阶段码查询阶段记录
     * @param taskId 任务ID
     * @param stageCode 阶段码
     * @return 阶段记录
     */
    @Select("""
    SELECT *
    FROM analysis_task_stage
    WHERE task_id = #{taskId}
      AND stage_code = #{stageCode}
    """)
    AnalysisTaskStageRecord selectByTaskIdAndStageCode(
            @Param("taskId") Long taskId,
            @Param("stageCode") Integer stageCode
    );

}
