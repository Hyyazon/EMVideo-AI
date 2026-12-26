package com.hyya.emvideoai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hyya.emvideoai.domain.dto.AnalysisTaskDetailDTO;
import com.hyya.emvideoai.domain.dto.AnalysisTaskPageQueryDTO;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import org.apache.ibatis.annotations.*;

import java.util.List;


@Mapper
public interface AnalysisTaskMapper extends BaseMapper<AnalysisTask> {

    /**
     * 根据媒体ID查询活动任务，并进行行级锁
     * @param mediaId 媒体ID
     * @return 活动任务
     */
    @Select("""
        SELECT *
        FROM analysis_task
        WHERE active_media_id = #{mediaId}
        FOR UPDATE
        """)
    AnalysisTask selectActiveTaskForUpdate(
            @Param("mediaId") Long mediaId
    );

    /**
     * 抢占分析任务，即更新任务状态为进行中
     * @param taskId 任务ID
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 1,
            start_time = NOW(),
            finish_time = NULL,
            execution_version = execution_version + 1
        WHERE id = #{taskId}
          AND status = 0
        """)
    int claimTask(@Param("taskId") Long taskId);

    /**
     * 更新任务阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param stage 阶段
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET stage = #{stage}
        WHERE id = #{taskId}
          AND status = 1
          AND execution_version = #{executionVersion}
        """)
    int updateStage(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("stage") Integer stage
    );

    /**
     * 保存转录文本并转为总结阶段
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param transcript 转录文本
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET transcript = #{transcript},
            stage = 3
        WHERE id = #{taskId}
          AND status = 1
          AND execution_version = #{executionVersion}
        """)
    int saveTranscript(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("transcript") String transcript
    );

    /**
     * 标记任务为成功
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param resultJson 结果JSON
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 2,
            stage = 4,
            finish_time = NOW(),
            result_json = #{resultJson},
            error_code = null,
            error_message = null
        WHERE id = #{taskId}
          AND status = 1
          AND execution_version = #{executionVersion}
        """)
    int markSucceeded(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("resultJson") String resultJson
    );

    /**
     * 标记任务为成功（LLM重用）
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param expectedStageVersion 阶段版本
     * @param expectedAttemptId 尝试ID
     * @param inputFingerprint 输入指纹
     * @param resultJson 结果JSON
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task t
        SET
            t.status = 2,
            t.stage = 4,
            t.finish_time = NOW(),
            t.result_json = #{resultJson},
            t.error_code = NULL,
            t.error_message = NULL
        WHERE t.id = #{taskId}
          AND t.status = 1
          AND t.execution_version = #{executionVersion}
          AND EXISTS (
              SELECT 1
              FROM analysis_task_stage s
              WHERE s.task_id = t.id
                AND s.stage_code = #{stageCode}
                AND s.status = 2
                AND s.execution_version = #{expectedStageVersion}
                AND s.execution_version < #{executionVersion}
                AND s.attempt_id = #{expectedAttemptId}
                AND s.input_fingerprint = #{inputFingerprint}
          )
    """)
    int markSucceededByLlmReuse(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("expectedStageVersion") Integer expectedStageVersion,
            @Param("expectedAttemptId") String expectedAttemptId,
            @Param("inputFingerprint") String inputFingerprint,
            @Param("stageCode") int stageCode,
            @Param("resultJson") String resultJson
    );

    /**
     * 标记任务为失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param errorCode 错误码
     * @param errorMessage 错误信息
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 3,
            finish_time = NOW(),
            error_code = #{errorCode},
            error_message = #{errorMessage}
        WHERE id = #{taskId}
          AND status = 1
          AND execution_version = #{executionVersion}
        """)
    int markFailed(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("errorCode") Integer errorCode,
            @Param("errorMessage") String errorMessage
    );

    /**
     * 重试任务
     * @param taskId 任务ID
     * @param userId 用户ID
     * @param executionVersion 执行版本
     * @param maxRetryCount 最大重试次数
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 0,
            stage = 0,
            retry_count = retry_count + 1,
            execution_version = execution_version,
            result_json = null,
            error_code = null,
            error_message = null,
            start_time = null,
            finish_time = null
        WHERE id = #{taskId}
          AND status = 3
          AND user_id = #{userId}
          AND execution_version = #{executionVersion}
          AND retry_count < #{maxRetryCount}
        """)
    int retryTask(
            @Param("taskId") Long taskId,
            @Param("userId") Long userId,
            @Param("executionVersion") Integer executionVersion,
            @Param("maxRetryCount") Integer maxRetryCount
    );

    /**
     * 查询指定媒体当前的活动分析任务
     *
     * @param mediaId 媒体ID
     * @return 活动任务，不存在则返回 null
     */
    @Select("""
        SELECT *
        FROM analysis_task
        WHERE active_media_id = #{mediaId}
        """)
    AnalysisTask selectActiveTask(@Param("mediaId") Long mediaId);

    /**
     * 恢复未达到恢复次数上限的任务
      * @param maxRecoveryCount 恢复次数上限
      * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 0,
            stage = 0,
            recovery_count = recovery_count + 1,
            result_json = null,
            error_code = null,
            error_message = null,
            start_time = null,
            finish_time = null
        WHERE status = 1
          AND recovery_count < #{maxRecoveryCount}
        """)
    int recoverInterruptedTasks(
            @Param("maxRecoveryCount") int maxRecoveryCount
    );

    /**
     * 标记达到恢复次数上限的任务为失败
     * @param maxRecoveryCount 恢复次数上限
     * @param errorCode 错误码
     * @param errorMessage 错误信息
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 3,
            finish_time = NOW(),
            error_code = #{errorCode},
            error_message = #{errorMessage}
        WHERE status = 1
          AND recovery_count >= #{maxRecoveryCount}
        """)
    int failInterruptedTasks(
            @Param("maxRecoveryCount") int maxRecoveryCount,
            @Param("errorCode") int errorCode,
            @Param("errorMessage") String errorMessage
    );


    /**
     * 查询超时任务
     * @param timeoutMinutes 超时分钟数
     * @return 任务列表
     */
    @Select("""
        SELECT id,
               execution_version,
               recovery_count,
               start_time
        FROM analysis_task
        WHERE status = 1
          AND start_time <= DATE_SUB(NOW(), INTERVAL #{timeoutMinutes} MINUTE)
        ORDER BY start_time , id
        LIMIT 100
        """)
    List<AnalysisTask> selectTimeoutTasks(
            @Param("timeoutMinutes") int timeoutMinutes
    );

    /**
     * 恢复超时任务
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param timeoutMinutes 超时分钟数
     * @param maxRecoveryCount 恢复次数上限
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 0,
            stage = 0,
            recovery_count = recovery_count + 1,
            execution_version = execution_version + 1,
            result_json = null,
            error_code = null,
            error_message = null,
            start_time = null,
            finish_time = null
        WHERE id = #{taskId}
          AND status = 1
          AND start_time <= DATE_SUB(NOW(), INTERVAL #{timeoutMinutes} MINUTE)
          AND recovery_count < #{maxRecoveryCount}
          AND execution_version = #{executionVersion}
        """)
    int recoverTimeoutTask(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("timeoutMinutes") int timeoutMinutes,
            @Param("maxRecoveryCount") int maxRecoveryCount
    );

    /**
     * 标记超时任务为失败
     * @param taskId 任务ID
     * @param executionVersion 执行版本
     * @param timeoutMinutes 超时分钟数
     * @param maxRecoveryCount 恢复次数上限
     * @param errorCode 错误码
     * @param errorMessage 错误信息
     * @return 受影响行数
     */
    @Update("""
        UPDATE analysis_task
        SET status = 3,
            finish_time = NOW(),
            error_code = #{errorCode},
            error_message = #{errorMessage}
        WHERE id = #{taskId}
          AND status = 1
          AND start_time <= DATE_SUB(NOW(), INTERVAL #{timeoutMinutes} MINUTE)
          AND recovery_count >= #{maxRecoveryCount}
          AND execution_version = #{executionVersion}
        """)
    int failTimeoutTask(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("timeoutMinutes") int timeoutMinutes,
            @Param("maxRecoveryCount") int maxRecoveryCount,
            @Param("errorCode") int errorCode,
            @Param("errorMessage") String errorMessage
    );

    /**
     * 根据媒体ID删除分析任务
     * @param mediaId 媒体ID
     * @return 受影响行数
     */
    @Delete("""
        DELETE FROM analysis_task
        WHERE media_id = #{mediaId}
        """)
    int deleteByMediaId(
            @Param("mediaId") Long mediaId
    );

    /**
     * 根据任务ID和用户ID查询任务
     * @param taskId 任务ID
     * @param userId 用户ID
     * @return 任务
     */
    @Select("""
        SELECT t.*,
           m.status AS media_status,
           EXISTS (
               SELECT 1
               FROM analysis_task a
               WHERE a.active_media_id = t.media_id
           ) AS has_active_task
        FROM analysis_task t
        INNER JOIN media m ON t.media_id = m.id
        WHERE t.id = #{taskId}
          AND t.user_id = #{userId}
          AND m.user_id = #{userId}
          AND m.status != 3
        """)
    AnalysisTaskDetailDTO selectOwnedVisibleTask(
            @Param("taskId") Long taskId,
            @Param("userId") Long userId
    );

    /**
     * 分页查询任务
     * @param page 分页参数
     * @param userId 用户ID
     * @param query 查询参数
     * @return 任务列表
     */
    @Select("""
        <script>
        SELECT t.id,
               t.media_id,
               t.status,
               t.stage,
               t.retry_count,
               t.recovery_count,
               t.error_code,
               t.error_message,
               t.start_time,
               t.finish_time,
               t.create_time,
               t.update_time,
               m.status AS media_status,
               EXISTS (
                   SELECT 1
                   FROM analysis_task a
                   WHERE a.active_media_id = t.media_id
               ) AS has_active_task
        FROM analysis_task t
        INNER JOIN media m ON t.media_id = m.id
        WHERE t.user_id = #{userId}
          AND m.user_id = #{userId}
          AND m.status != 3

        <if test="query.mediaId != null">
            AND t.media_id = #{query.mediaId}
        </if>

        <if test="query.status != null">
            AND t.status = #{query.status}
        </if>

        ORDER BY t.create_time DESC, t.id DESC
        </script>
        """)
    IPage<AnalysisTaskDetailDTO> selectTaskPage(
            Page<AnalysisTaskDetailDTO> page,
            @Param("userId") Long userId,
            @Param("query") AnalysisTaskPageQueryDTO query
    );

    /**
     * 查询并锁定启动时可以恢复的任务
     */
    @Select("""
    SELECT id, execution_version
    FROM analysis_task
    WHERE status = 1
      AND recovery_count < #{maxRecoveryCount}
    ORDER BY id
    FOR UPDATE
    """)
    List<AnalysisTask> selectRecoverableInterruptedTasks(
            @Param("maxRecoveryCount") int maxRecoveryCount
    );

    /**
     * 恢复指定的中断任务
     */
    @Update("""
    UPDATE analysis_task
    SET status = 0,
        stage = 0,
        recovery_count = recovery_count + 1,
        result_json = NULL,
        error_code = NULL,
        error_message = NULL,
        start_time = NULL,
        finish_time = NULL
    WHERE id = #{taskId}
      AND status = 1
      AND execution_version = #{executionVersion}
      AND recovery_count < #{maxRecoveryCount}
    """)
    int recoverInterruptedTask(
            @Param("taskId") Long taskId,
            @Param("executionVersion") Integer executionVersion,
            @Param("maxRecoveryCount") int maxRecoveryCount
    );

    /**
     * 根据任务ID和预期执行版本抢占任务
     */
    @Update("""
    UPDATE analysis_task
    SET status = 1,
        start_time = NOW(),
        finish_time = NULL,
        execution_version = execution_version + 1
    WHERE id = #{taskId}
      AND status = 0
      AND execution_version = #{expectedExecutionVersion}
    """)
    int claimTaskByVersion(
            @Param("taskId") Long taskId,
            @Param("expectedExecutionVersion")
            Integer expectedExecutionVersion
    );

}
