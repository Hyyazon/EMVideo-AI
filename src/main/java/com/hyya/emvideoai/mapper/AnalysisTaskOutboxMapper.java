package com.hyya.emvideoai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import org.apache.ibatis.annotations.*;

import java.util.List;

@Mapper
public interface AnalysisTaskOutboxMapper
        extends BaseMapper<AnalysisTaskOutbox> {

    /**
     * 查询当前可以发送的outbox消息
     * @param limit 限制数量
     * @param maxSendAttempts 最大发送次数
     * @return outbox消息列表
     */
    @Select("""
        select *
        from analysis_task_outbox
        where status = 0
          and next_send_time <= now()
          and send_attempt_count < #{maxSendAttempts}
        order by next_send_time, id
        limit #{limit}
    """)
    List<AnalysisTaskOutbox> selectPendingEvents(
            @Param("limit") Integer limit,
            @Param("maxSendAttempts") Integer maxSendAttempts
    );

    /**
     * 抢占事件执行权
     * @param eventId 消息ID
     * @param sendToken 发送令牌
     * @param leaseSeconds 租期
     * @param maxSendAttempts 最大发送次数
     * @return 更新结果
     */
    @Update("""
        update analysis_task_outbox
        set status = 1,
            send_attempt_count = send_attempt_count + 1,
            send_token = #{sendToken},
            lease_expire_time = DATE_ADD(NOW(), INTERVAL #{leaseSeconds} SECOND)
        where id = #{eventId}
          and status = 0
          and next_send_time <= now()
          and send_attempt_count < #{maxSendAttempts}
    """)
    int claimEvent(
            @Param("eventId") Long eventId,
            @Param("sendToken") String sendToken,
            @Param("leaseSeconds") Integer leaseSeconds,
            @Param("maxSendAttempts") Integer maxSendAttempts
    );


    /**
     * 标记消息为已发送
     * @param eventId 消息ID
     * @param sendToken 发送令牌
     * @return 更新结果
     */
    @Update("""
        update analysis_task_outbox
        set status = 2,
            send_time = now(),
            send_token = null,
            lease_expire_time = null,
            last_error = null
        where
            id = #{eventId}
          and send_token = #{sendToken}
          and status = 1
    """)
    int markSent(
            @Param("eventId") Long eventId,
            @Param("sendToken") String sendToken
    );

    /**
     * 发送失败后标记消息为待重试
     * @param eventId 消息ID
     * @param sendToken 发送令牌
     * @param retryDelaySeconds 重试延迟秒数
     * @param maxSendAttempts 最大发送次数
     * @param lastError 最后错误信息
     * @return 更新结果
     */
    @Update("""
        update analysis_task_outbox
        set status = 0,
            next_send_time = DATE_ADD(NOW(), INTERVAL #{retryDelaySeconds} SECOND),
            send_token = null,
            lease_expire_time = null,
            last_error = #{lastError}
        where
            id = #{eventId}
          and status = 1
          and send_token = #{sendToken}
          and send_attempt_count < #{maxSendAttempts}
    """)
    int markRetry(
            @Param("eventId") Long eventId,
            @Param("sendToken") String sendToken,
            @Param("retryDelaySeconds") Integer retryDelaySeconds,
            @Param("maxSendAttempts") Integer maxSendAttempts,
            @Param("lastError") String lastError
    );

    /**
     * 标记消息为死亡
     * @param eventId 消息ID
     * @param sendToken 发送令牌
     * @param maxSendAttempts 最大发送次数
     * @param lastError 最后错误信息
     * @return 更新结果
     */
    @Update("""
        update analysis_task_outbox
        set status = 3,
            send_token = null,
            lease_expire_time = null,
            last_error = #{lastError}
        where
            id = #{eventId}
          and send_token = #{sendToken}
          and status = 1
          and send_attempt_count >= #{maxSendAttempts}
    """)
    int markDead(
            @Param("eventId") Long eventId,
            @Param("sendToken") String sendToken,
            @Param("maxSendAttempts") Integer maxSendAttempts,
            @Param("lastError") String lastError
    );

    /**
     * 查询过期的outbox消息
     * @param limit 限制数量
     * @return outbox消息列表
     */
    @Select("""
        select *
        from analysis_task_outbox
        where status = 1
          and lease_expire_time <= now()
        order by lease_expire_time, id
        limit #{limit}
    """)
    List<AnalysisTaskOutbox> selectExpiredEvents(
            @Param("limit") Integer limit
    );

    /**
     * 恢复过期的outbox消息
     * @param eventId 消息ID
     * @param expectedSendToken 预期的发送令牌
     * @param maxSendAttempts 最大发送次数
     * @param retryDelaySeconds 重试延迟秒数
     * @return 更新结果
     */
    @Update("""
        update analysis_task_outbox
        set status =
                CASE
                    WHEN send_attempt_count >= #{maxSendAttempts}
                        THEN 3
                    ELSE 0
                END,
            next_send_time =
                CASE
                    WHEN send_attempt_count < #{maxSendAttempts}
                        THEN DATE_ADD(NOW(), INTERVAL #{retryDelaySeconds} SECOND)
                    ELSE next_send_time
                END,
            send_token = null,
            lease_expire_time = null,
            last_error = '发送租约已过期，发送结果未知'
        where
            id = #{eventId}
          and send_token = #{expectedSendToken}
          and status = 1
          and lease_expire_time <= NOW()
    """)
    int recoverExpiredEvent(
            @Param("eventId") Long eventId,
            @Param("expectedSendToken") String expectedSendToken,
            @Param("maxSendAttempts") Integer maxSendAttempts,
            @Param("retryDelaySeconds") Integer retryDelaySeconds
    );

    /**
     * 为缺少当前版本消息的 QUEUED 任务补建 Outbox
     *
     * @param limit 单次补偿数量
     * @return 新增消息数量
     */
    @Insert("""
    INSERT INTO analysis_task_outbox (
        task_id,
        expected_execution_version,
        status,
        send_attempt_count,
        next_send_time
    )
    SELECT
        t.id,
        t.execution_version,
        0,
        0,
        NOW()
    FROM analysis_task t
    LEFT JOIN analysis_task_outbox o
        ON o.task_id = t.id
        AND o.expected_execution_version = t.execution_version
    WHERE t.status = 0
      AND o.id IS NULL
    ORDER BY t.id
    LIMIT #{limit}
""")
    int backfillMissingEvents(
            @Param("limit") Integer limit
    );

    /**
     * 查询当前任务执行版本对应的异常调度消息
     *
     * @param timeoutMinutes 已发送消息的等待超时分钟数
     * @param limit 单次查询数量
     * @return 异常消息列表
     */
    @Select("""
    SELECT o.*
    FROM analysis_task_outbox o
    INNER JOIN analysis_task t
        ON t.id = o.task_id
        AND t.execution_version = o.expected_execution_version
    WHERE t.status = 0
      AND (
          o.status = 3
          OR (
              o.status = 2
              AND o.send_time <= DATE_SUB(
                  NOW(),
                  INTERVAL #{timeoutMinutes} MINUTE
              )
          )
      )
    ORDER BY o.id
    LIMIT #{limit}
""")
    List<AnalysisTaskOutbox> selectDispatchAnomalies(
            @Param("timeoutMinutes") Integer timeoutMinutes,
            @Param("limit") Integer limit
    );

    /**
     * 人工重新激活异常消息
     */
    @Update("""
    UPDATE analysis_task_outbox o
    INNER JOIN analysis_task t
        ON t.id = o.task_id
        AND t.execution_version = o.expected_execution_version
    SET o.status = 0,
        o.send_attempt_count = 0,
        o.next_send_time = NOW(),
        o.send_token = NULL,
        o.lease_expire_time = NULL,
        o.send_time = NULL,
        o.last_error = 'manual replay requested'
    WHERE o.id = #{eventId}
      AND t.status = 0
      AND o.status = #{expectedStatus}
      AND (
          o.status = 3
          OR (
              o.status = 2
              AND o.send_time <= DATE_SUB(
                  NOW(),
                  INTERVAL #{timeoutMinutes} MINUTE
              )
          )
      )
""")
    int requeueAnomalousEvent(
            @Param("eventId") Long eventId,
            @Param("expectedStatus") Integer expectedStatus,
            @Param("timeoutMinutes") Integer timeoutMinutes
    );

}