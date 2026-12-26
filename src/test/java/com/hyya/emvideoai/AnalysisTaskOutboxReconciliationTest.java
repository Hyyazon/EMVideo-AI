package com.hyya.emvideoai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskOutboxReconciliationTest.TestConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "app.scheduling.enabled=false",
                "app.task.dispatch-mode=database",
                "app.rocketmq.enabled=false",
                "app.rocketmq.publisher-enabled=false",
                "app.rocketmq.consumer-enabled=false"
        }
)
@ActiveProfiles("test")
@Transactional
class AnalysisTaskOutboxReconciliationTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    static class TestConfig {
    }

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {

        AnalysisTaskTestDatabase.configure(registry);
    }

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private AnalysisTaskOutboxMapper outboxMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 防止测试库中已有的缺失消息任务影响断言。
     */
    @BeforeEach
    void checkTestDatabase() {

        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM analysis_task t
                LEFT JOIN analysis_task_outbox o
                    ON o.task_id = t.id
                    AND o.expected_execution_version =
                        t.execution_version
                WHERE t.status = 0
                  AND o.id IS NULL
                """, Long.class);

        assertEquals(
                0L,
                count,
                "测试库中存在其他待补偿任务，请检查测试数据"
        );
    }

    /**
     * 创建测试任务
     */
    private Long createTask(
            AnalysisTaskStatus status,
            int executionVersion
    ) {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(
                ThreadLocalRandom.current().nextLong(
                        900_000_000_000L,
                        1_000_000_000_000L
                )
        );

        task.setUserId(900000000000L);

        task.setStatus(status.getCode());

        task.setStage(
                status == AnalysisTaskStatus.SUCCESS ? 4 : 0
        );

        task.setExecutionVersion(executionVersion);
        task.setRetryCount(0);
        task.setRecoveryCount(0);

        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        assertEquals(1, analysisTaskMapper.insert(task));

        return task.getId();
    }

    /**
     * 创建指定版本的 Outbox 消息
     */
    private void createOutboxEvent(
            Long taskId,
            int executionVersion
    ) {

        AnalysisTaskOutbox event = new AnalysisTaskOutbox();

        event.setTaskId(taskId);
        event.setExpectedExecutionVersion(executionVersion);
        event.setStatus(0);
        event.setSendAttemptCount(0);

        assertEquals(1, outboxMapper.insert(event));
    }

    /**
     * 查询指定任务的所有 Outbox 消息
     */
    private List<AnalysisTaskOutbox> findEvents(Long taskId) {

        return outboxMapper.selectList(
                new LambdaQueryWrapper<AnalysisTaskOutbox>()
                        .eq(
                                AnalysisTaskOutbox::getTaskId,
                                taskId
                        )
                        .orderByAsc(AnalysisTaskOutbox::getId)
        );
    }

    /**
     * 01：为缺失消息的等待任务创建 Outbox
     */
    @Test
    void shouldBackfillMissingEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                2
        );

        assertTrue(findEvents(taskId).isEmpty());

        assertEquals(
                1,
                outboxMapper.backfillMissingEvents(100)
        );

        List<AnalysisTaskOutbox> events = findEvents(taskId);

        assertEquals(1, events.size());

        AnalysisTaskOutbox event = events.get(0);

        assertEquals(taskId, event.getTaskId());
        assertEquals(2, event.getExpectedExecutionVersion());
        assertEquals(0, event.getStatus());
        assertEquals(0, event.getSendAttemptCount());

        assertNotNull(event.getNextSendTime());

        assertNull(event.getSendToken());
        assertNull(event.getLeaseExpireTime());
        assertNull(event.getSendTime());

        // 补偿不能改变原任务状态和执行版本
        AnalysisTask latest =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.QUEUED.getCode(),
                latest.getStatus()
        );

        assertEquals(2, latest.getExecutionVersion());
    }

    /**
     * 02：重复补偿不能创建重复消息
     */
    @Test
    void shouldNotCreateDuplicateEvents() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                1
        );

        assertEquals(
                1,
                outboxMapper.backfillMissingEvents(100)
        );

        assertEquals(
                0,
                outboxMapper.backfillMissingEvents(100)
        );

        assertEquals(1, findEvents(taskId).size());
    }

    /**
     * 03：已经存在当前版本消息时跳过
     */
    @Test
    void shouldSkipTaskWithCurrentVersionEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                3
        );

        createOutboxEvent(taskId, 3);

        assertEquals(
                0,
                outboxMapper.backfillMissingEvents(100)
        );

        assertEquals(1, findEvents(taskId).size());
    }

    /**
     * 04：历史版本消息不能阻止当前版本补偿
     */
    @Test
    void shouldBackfillWhenOnlyOldVersionEventExists() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                3
        );

        // 只存在历史版本消息
        createOutboxEvent(taskId, 2);

        assertEquals(
                1,
                outboxMapper.backfillMissingEvents(100)
        );

        List<AnalysisTaskOutbox> events = findEvents(taskId);

        assertEquals(2, events.size());

        assertEquals(
                2,
                events.get(0).getExpectedExecutionVersion()
        );

        assertEquals(
                3,
                events.get(1).getExpectedExecutionVersion()
        );
    }

    /**
     * 05：非 QUEUED 任务不能补偿
     */
    @Test
    void shouldIgnoreNonQueuedTasks() {

        Long runningTaskId = createTask(
                AnalysisTaskStatus.RUNNING,
                1
        );

        Long successTaskId = createTask(
                AnalysisTaskStatus.SUCCESS,
                1
        );

        Long failedTaskId = createTask(
                AnalysisTaskStatus.FAILED,
                1
        );

        assertEquals(
                0,
                outboxMapper.backfillMissingEvents(100)
        );

        assertTrue(findEvents(runningTaskId).isEmpty());
        assertTrue(findEvents(successTaskId).isEmpty());
        assertTrue(findEvents(failedTaskId).isEmpty());
    }

    /**
     * 06：单次补偿数量必须受到批次限制
     */
    @Test
    void shouldRespectBatchLimit() {

        Long taskId1 = createTask(
                AnalysisTaskStatus.QUEUED,
                0
        );

        Long taskId2 = createTask(
                AnalysisTaskStatus.QUEUED,
                0
        );

        Long taskId3 = createTask(
                AnalysisTaskStatus.QUEUED,
                0
        );

        // 第一次最多补偿两条
        assertEquals(
                2,
                outboxMapper.backfillMissingEvents(2)
        );

        assertEquals(1, findEvents(taskId1).size());
        assertEquals(1, findEvents(taskId2).size());
        assertTrue(findEvents(taskId3).isEmpty());

        // 第二次补偿剩余一条
        assertEquals(
                1,
                outboxMapper.backfillMissingEvents(2)
        );

        assertEquals(1, findEvents(taskId3).size());

        // 已全部补偿完成
        assertEquals(
                0,
                outboxMapper.backfillMissingEvents(2)
        );
    }

    /**
     * 创建 DEAD 或 SENT 测试消息
     */
    private Long createAnomalousEvent(
            Long taskId,
            int executionVersion,
            int status,
            int elapsedMinutes
    ) {

        createOutboxEvent(taskId, executionVersion);

        Long eventId = findEvents(taskId).get(0).getId();

        jdbcTemplate.update("""
            UPDATE analysis_task_outbox
            SET status = ?,
                send_attempt_count = 5,
                send_time = CASE
                    WHEN ? = 2 THEN DATE_SUB(
                        NOW(),
                        INTERVAL ? MINUTE
                    )
                    ELSE NULL
                END
            WHERE id = ?
            """,
                status,
                status,
                elapsedMinutes,
                eventId
        );

        return eventId;
    }

    /**
     * 查询异常消息ID列表
     */
    private List<Long> findAnomalousEventIds() {

        return outboxMapper.selectDispatchAnomalies(30, 1000)
                .stream()
                .map(AnalysisTaskOutbox::getId)
                .toList();
    }


    /**
     * 07：检测 DEAD 消息
     */
    @Test
    void shouldDetectDeadEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                2
        );

        Long eventId = createAnomalousEvent(
                taskId,
                2,
                3,
                0
        );

        List<Long> anomalyIds = findAnomalousEventIds();

        assertTrue(anomalyIds.contains(eventId));
    }

    /**
     * 08：检测过期的 SENT 消息
     */
    @Test
    void shouldDetectExpiredSentEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                2
        );

        // 模拟60分钟前已经发送成功
        Long eventId = createAnomalousEvent(
                taskId,
                2,
                2,
                60
        );

        List<Long> anomalyIds = findAnomalousEventIds();

        assertTrue(anomalyIds.contains(eventId));
    }

    /**
     * 09：忽略正常消息
     */
    @Test
    void shouldIgnoreNormalEvents() {

        Long waitingTaskId = createTask(
                AnalysisTaskStatus.QUEUED,
                0
        );

        createOutboxEvent(waitingTaskId, 0);

        Long waitingEventId =
                findEvents(waitingTaskId).get(0).getId();

        Long sentTaskId = createTask(
                AnalysisTaskStatus.QUEUED,
                1
        );

        // 仅在5分钟前发送成功
        Long sentEventId = createAnomalousEvent(
                sentTaskId,
                1,
                2,
                5
        );

        List<Long> anomalyIds = findAnomalousEventIds();

        assertFalse(anomalyIds.contains(waitingEventId));

        assertFalse(anomalyIds.contains(sentEventId));

        // 刚发送的消息也不允许被人工异常重投
        assertEquals(
                0,
                outboxMapper.requeueAnomalousEvent(
                        sentEventId,
                        2,
                        30
                )
        );
    }

    /**
     * 10：重投 DEAD 消息
     */
    @Test
    void shouldRequeueDeadEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                3
        );

        Long eventId = createAnomalousEvent(
                taskId,
                3,
                3,
                0
        );

        int affectedRows =
                outboxMapper.requeueAnomalousEvent(
                        eventId,
                        3,
                        30
                );

        assertEquals(1, affectedRows);

        AnalysisTaskOutbox event =
                outboxMapper.selectById(eventId);

        // 验证发送状态已经恢复
        assertEquals(0, event.getStatus());
        assertEquals(0, event.getSendAttemptCount());

        assertNotNull(event.getNextSendTime());

        assertNull(event.getSendToken());
        assertNull(event.getLeaseExpireTime());
        assertNull(event.getSendTime());

        // 验证消息身份及版本不变
        assertEquals(eventId, event.getId());
        assertEquals(taskId, event.getTaskId());
        assertEquals(3, event.getExpectedExecutionVersion());

        // 不能创建重复消息
        assertEquals(1, findEvents(taskId).size());

        // 主任务状态和执行版本保持不变
        AnalysisTask task =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.QUEUED.getCode(),
                task.getStatus()
        );

        assertEquals(3, task.getExecutionVersion());

        // 重复重投应当失败，因为已经是WAITING
        assertEquals(
                0,
                outboxMapper.requeueAnomalousEvent(
                        eventId,
                        3,
                        30
                )
        );
    }

    /**
     * 11：重投过期的 SENT 消息
     */
    @Test
    void shouldRequeueExpiredSentEvent() {

        Long taskId = createTask(
                AnalysisTaskStatus.QUEUED,
                2
        );

        Long eventId = createAnomalousEvent(
                taskId,
                2,
                2,
                60
        );

        AnalysisTaskOutbox before =
                outboxMapper.selectById(eventId);

        assertNotNull(before.getSendTime());

        assertEquals(
                1,
                outboxMapper.requeueAnomalousEvent(
                        eventId,
                        2,
                        30
                )
        );

        AnalysisTaskOutbox after =
                outboxMapper.selectById(eventId);

        assertEquals(0, after.getStatus());
        assertEquals(0, after.getSendAttemptCount());

        assertNull(after.getSendTime());
        assertNotNull(after.getNextSendTime());

        assertEquals(eventId, after.getId());
        assertEquals(2, after.getExpectedExecutionVersion());
    }

    /**
     * 12：拒绝过时的异常消息
     */
    @Test
    void shouldRejectObsoleteAnomalousEvents() {

        // 场景一：历史版本的 DEAD 消息
        Long queuedTaskId = createTask(
                AnalysisTaskStatus.QUEUED,
                3
        );

        // 当前版本还没有补偿，不影响本测试的异常判断
        Long oldEventId = createAnomalousEvent(
                queuedTaskId,
                2,
                3,
                0
        );

        assertEquals(
                0,
                outboxMapper.requeueAnomalousEvent(
                        oldEventId,
                        3,
                        30
                )
        );

        // 场景二：任务已经进入 RUNNING
        Long runningTaskId = createTask(
                AnalysisTaskStatus.RUNNING,
                3
        );

        Long runningEventId = createAnomalousEvent(
                runningTaskId,
                3,
                3,
                0
        );

        assertEquals(
                0,
                outboxMapper.requeueAnomalousEvent(
                        runningEventId,
                        3,
                        30
                )
        );

        // 巡检也不应该将两条消息列为当前异常
        List<Long> anomalyIds = findAnomalousEventIds();

        assertFalse(anomalyIds.contains(oldEventId));
        assertFalse(anomalyIds.contains(runningEventId));

        // 原有消息状态不能被错误修改
        assertEquals(
                3,
                outboxMapper.selectById(oldEventId).getStatus()
        );

        assertEquals(
                3,
                outboxMapper.selectById(runningEventId).getStatus()
        );
    }

}