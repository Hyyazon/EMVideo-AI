package com.hyya.emvideoai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.support.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskTimeoutRecoveryTest.TimeoutTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
class AnalysisTaskTimeoutRecoveryTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    @Import({
            AnalysisTaskRecoveryService.class,
            AnalysisTaskExecutionRegistry.class,
            AnalysisSchedulerState.class,
            AnalysisTaskRecoveryTransactionService.class,
            AnalysisTaskOutboxService.class
    })
    static class TimeoutTestConfiguration {
    }

    @DynamicPropertySource
    static void configureIsolatedDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    private static final int TIMEOUT_MINUTES = 10;

    @Autowired
    private AnalysisTaskRecoveryService recoveryService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private AnalysisTaskExecutionRegistry executionRegistry;

    @Autowired
    private AnalysisSchedulerState schedulerState;

    @Autowired
    private AnalysisTaskOutboxMapper outboxMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AnalysisTaskRecoveryTransactionService
            recoveryTransactionService;

    private final List<Long> testTaskIds = new ArrayList<>();

    private long mediaId = 900000000L;

    @BeforeEach
    void setUp() {
        schedulerState.markReady();
    }

    @AfterEach
    void tearDown() {
        for (Long taskId : testTaskIds) {
            executionRegistry.unregister(taskId);
            analysisTaskMapper.deleteById(taskId);
        }
    }

    private List<AnalysisTaskOutbox> findOutboxEvents(Long taskId) {

        return outboxMapper.selectList(
                new LambdaQueryWrapper<AnalysisTaskOutbox>()
                        .eq(AnalysisTaskOutbox::getTaskId, taskId)
        );
    }

    private AnalysisTask createTask(
            int status,
            int recoveryCount,
            int minutesAgo) {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(mediaId++);
        task.setUserId(900000000L);

        task.setStatus(status);
        task.setStage(3);

        task.setRetryCount(1);
        task.setRecoveryCount(recoveryCount);
        task.setExecutionVersion(2);

        task.setTranscript("测试转录文本");
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");
        analysisTaskMapper.insert(task);
        testTaskIds.add(task.getId());
        assertEquals(1, jdbcTemplate.update("""
                UPDATE analysis_task
                SET start_time = DATE_SUB(NOW(), INTERVAL ? MINUTE)
                WHERE id = ?
                """, minutesAgo, task.getId()));

        return task;
    }

    @Test
    void shouldSelectOnlyOverdueRunningTasks() {
        AnalysisTask justClaimed = createTask(0, 0, 20);
        assertEquals(1, analysisTaskMapper.claimTask(justClaimed.getId()));
        createTask(1, 0, 2);
        AnalysisTask overdue = createTask(1, 0, 20);

        assertEquals(List.of(overdue.getId()), analysisTaskMapper.selectTimeoutTasks(TIMEOUT_MINUTES)
                .stream().map(AnalysisTask::getId).toList());
    }

    @Test
    void shouldRecoverTimeoutTask() {

        AnalysisTask task = createTask(1, 0, 20);

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(0, actual.getStage());

        assertEquals(1, actual.getRecoveryCount());
        assertEquals(1, actual.getRetryCount());
        assertEquals(3, actual.getExecutionVersion());

        assertEquals("测试转录文本", actual.getTranscript());

        assertNull(actual.getStartTime());
        assertNull(actual.getFinishTime());

        assertFalse(executionRegistry.isExecuting(task.getId()));

        List<AnalysisTaskOutbox> events =
                findOutboxEvents(task.getId());

        assertEquals(1, events.size());

        AnalysisTaskOutbox event = events.get(0);

        assertEquals(task.getId(), event.getTaskId());
        assertEquals(3, event.getExpectedExecutionVersion());
        assertEquals(0, event.getStatus());
        assertEquals(0, event.getSendAttemptCount());
    }

    @Test
    void shouldNotRecoverExecutingTask() {

        AnalysisTask task = createTask(1, 0, 20);

        // 模拟 Worker 已经获取本地执行资格
        assertTrue(executionRegistry.register(task.getId()));

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        // 任务仍在执行
        assertEquals(1, actual.getStatus());

        // 恢复次数没有增加
        assertEquals(0, actual.getRecoveryCount());

        // Worker 的执行记录不能被扫描线程删除
        assertTrue(executionRegistry.isExecuting(task.getId()));

        assertTrue(findOutboxEvents(task.getId()).isEmpty());
    }

    @Test
    void shouldFailTaskWhenRecoveryLimitReached() {

        AnalysisTask task = createTask(1, 1, 20);

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(3, actual.getStatus());

        assertEquals(1, actual.getRecoveryCount());
        assertEquals(2, actual.getExecutionVersion());

        assertEquals(
                ErrorCode.TASK_EXECUTION_TIMEOUT.getCode(),
                actual.getErrorCode()
        );

        assertNotNull(actual.getFinishTime());

        assertEquals("测试转录文本", actual.getTranscript());

        assertFalse(executionRegistry.isExecuting(task.getId()));

        assertTrue(findOutboxEvents(task.getId()).isEmpty());
    }

    @Test
    void shouldIgnoreTaskBeforeTimeout() {

        AnalysisTask task = createTask(1, 0, 2);

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(1, actual.getStatus());
        assertEquals(0, actual.getRecoveryCount());

        assertTrue(findOutboxEvents(task.getId()).isEmpty());
    }

    @Test
    void shouldIgnoreNonRunningTasks() {

        AnalysisTask queued = createTask(0, 0, 20);

        AnalysisTask succeeded = createTask(2, 0, 20);

        recoveryService.recoverTimeoutTasks();

        assertEquals(0, analysisTaskMapper
                .selectById(queued.getId()).getStatus());

        assertEquals(2, analysisTaskMapper
                .selectById(succeeded.getId()).getStatus());

        assertEquals(0, analysisTaskMapper
                .selectById(queued.getId()).getRecoveryCount());

        assertEquals(0, analysisTaskMapper
                .selectById(succeeded.getId()).getRecoveryCount());
    }

    @Test
    void shouldRejectBothUpdatesWhenExecutionVersionChangesAfterSelect()
            throws InterruptedException, ExecutionException, TimeoutException {
        createTask(1, 0, 20);
        createTask(1, 1, 20);
        List<AnalysisTask> candidates = analysisTaskMapper.selectTimeoutTasks(TIMEOUT_MINUTES);
        assertEquals(2, candidates.size());

        CompletableFuture.runAsync(() -> assertEquals(2, jdbcTemplate.update("""
                UPDATE analysis_task SET execution_version = execution_version + 1 WHERE id IN (?, ?)
                """, candidates.get(0).getId(), candidates.get(1).getId()))).get(10, TimeUnit.SECONDS);

        assertTimeoutUpdatesSkipped(candidates.get(0), candidates.get(1));
    }

    @Test
    void shouldRecheckDatabaseTimeBeforeBothUpdates()
            throws InterruptedException, ExecutionException, TimeoutException {
        createTask(1, 0, 20);
        createTask(1, 1, 20);
        List<AnalysisTask> candidates = analysisTaskMapper.selectTimeoutTasks(TIMEOUT_MINUTES);
        assertEquals(2, candidates.size());

        CompletableFuture.runAsync(() -> assertEquals(2, jdbcTemplate.update("""
                UPDATE analysis_task SET start_time = NOW() WHERE id IN (?, ?)
                """, candidates.get(0).getId(), candidates.get(1).getId()))).get(10, TimeUnit.SECONDS);

        assertTimeoutUpdatesSkipped(candidates.get(0), candidates.get(1));
    }

    private void assertTimeoutUpdatesSkipped(AnalysisTask recoverCandidate, AnalysisTask failCandidate) {
        assertEquals(0, recoverCandidate.getRecoveryCount());
        assertEquals(1, failCandidate.getRecoveryCount());
        assertEquals(0, analysisTaskMapper.recoverTimeoutTask(
                recoverCandidate.getId(), recoverCandidate.getExecutionVersion(), TIMEOUT_MINUTES, 1));
        assertEquals(0, analysisTaskMapper.failTimeoutTask(
                failCandidate.getId(), failCandidate.getExecutionVersion(), TIMEOUT_MINUTES, 1,
                ErrorCode.TASK_EXECUTION_TIMEOUT.getCode(), ErrorCode.TASK_EXECUTION_TIMEOUT.getMessage()));
        assertEquals(1, analysisTaskMapper.selectById(recoverCandidate.getId()).getStatus());
        assertEquals(1, analysisTaskMapper.selectById(failCandidate.getId()).getStatus());
    }

    @Test
    void shouldNotRecoverSameTaskTwice() {

        AnalysisTask task = createTask(1, 0, 20);

        recoveryService.recoverTimeoutTasks();
        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(1, actual.getRecoveryCount());

        assertEquals(1, findOutboxEvents(task.getId()).size());

    }

    @Test
    void shouldRollbackRecoveryWhenOutboxInsertFails() {

        // 1. 创建执行版本为2的超时任务
        AnalysisTask task = createTask(1, 0, 20);

        // 2. 提前插入版本为3的Outbox消息
        AnalysisTaskOutbox outbox = new AnalysisTaskOutbox();

        outbox.setTaskId(task.getId());
        outbox.setExpectedExecutionVersion(3);
        outbox.setStatus(0);
        outbox.setSendAttemptCount(0);

        assertEquals(1, outboxMapper.insert(outbox));

        // 3. 执行恢复操作，预期产生唯一键冲突
        assertThrows(
                DuplicateKeyException.class,
                () -> recoveryTransactionService
                        .recoverTimeoutTaskAndDispatch(
                                task.getId(),
                                task.getExecutionVersion(),
                                TIMEOUT_MINUTES,
                                1
                        )
        );

        // 4. 重新查询主任务
        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        // 5. 验证主任务恢复操作已经回滚
        assertEquals(1, actual.getStatus());
        assertEquals(2, actual.getExecutionVersion());
        assertEquals(0, actual.getRecoveryCount());
        assertNotNull(actual.getStartTime());

        // 6. 验证数据库中只有提前插入的消息
        List<AnalysisTaskOutbox> events =
                findOutboxEvents(task.getId());

        assertEquals(1, events.size());
        assertEquals(outbox.getId(), events.get(0).getId());
    }

    @Test
    void shouldRecoverInterruptedTasksAndCreateOutboxEvents() {

        // 1. 创建可以恢复的任务
        AnalysisTask recoverable1 = createTask(1, 0, 2);
        AnalysisTask recoverable2 = createTask(1, 0, 20);

        // 2. 创建达到恢复次数上限的任务
        AnalysisTask exhausted = createTask(1, 1, 20);

        // 3. 创建不需要恢复的任务
        AnalysisTask queued = createTask(0, 0, 20);
        AnalysisTask succeeded = createTask(2, 0, 20);

        // 4. 模拟系统启动恢复
        recoveryService.recoverOnStartup();

        // 5. 验证可恢复任务
        for (AnalysisTask task : List.of(recoverable1, recoverable2)) {

            AnalysisTask actual =
                    analysisTaskMapper.selectById(task.getId());

            assertEquals(0, actual.getStatus());
            assertEquals(0, actual.getStage());
            assertEquals(1, actual.getRecoveryCount());

            // 启动恢复不增加执行版本
            assertEquals(task.getExecutionVersion(),
                    actual.getExecutionVersion());

            assertNull(actual.getStartTime());
            assertNull(actual.getFinishTime());

            List<AnalysisTaskOutbox> events =
                    findOutboxEvents(task.getId());

            assertEquals(1, events.size());

            AnalysisTaskOutbox event = events.get(0);

            assertEquals(task.getId(), event.getTaskId());
            assertEquals(task.getExecutionVersion(),
                    event.getExpectedExecutionVersion());

            assertEquals(0, event.getStatus());
            assertEquals(0, event.getSendAttemptCount());
        }

        // 6. 达到恢复次数上限的任务
        AnalysisTask failed =
                analysisTaskMapper.selectById(exhausted.getId());

        assertEquals(3, failed.getStatus());
        assertEquals(
                ErrorCode.TASK_INTERRUPTED.getCode(),
                failed.getErrorCode()
        );

        assertTrue(findOutboxEvents(exhausted.getId()).isEmpty());

        // 7. 非RUNNING任务不受影响
        assertEquals(0, analysisTaskMapper
                .selectById(queued.getId()).getStatus());

        assertEquals(2, analysisTaskMapper
                .selectById(succeeded.getId()).getStatus());

        assertTrue(findOutboxEvents(queued.getId()).isEmpty());
        assertTrue(findOutboxEvents(succeeded.getId()).isEmpty());
    }

    @Test
    void shouldNotCreateDuplicateEventsDuringStartupRecovery() {

        AnalysisTask task = createTask(1, 0, 20);

        // 模拟连续执行两次启动恢复
        recoveryService.recoverOnStartup();
        recoveryService.recoverOnStartup();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(1, actual.getRecoveryCount());

        assertEquals(task.getExecutionVersion(),
                actual.getExecutionVersion());

        assertEquals(1, findOutboxEvents(task.getId()).size());
    }

    @Test
    void shouldRollbackAllStartupRecoveryWhenOutboxInsertFails() {

        // 1. 创建两个可以恢复的任务
        AnalysisTask task1 = createTask(1, 0, 20);
        AnalysisTask task2 = createTask(1, 0, 20);

        // 2. 提前为第二个任务创建相同版本的Outbox消息
        AnalysisTaskOutbox outbox = new AnalysisTaskOutbox();

        outbox.setTaskId(task2.getId());
        outbox.setExpectedExecutionVersion(
                task2.getExecutionVersion()
        );
        outbox.setStatus(0);
        outbox.setSendAttemptCount(0);

        assertEquals(1, outboxMapper.insert(outbox));

        // 3. 启动恢复时发生唯一键冲突
        assertThrows(
                DuplicateKeyException.class,
                recoveryService::recoverOnStartup
        );

        // 4. 验证两个任务均已回滚
        for (AnalysisTask task : List.of(task1, task2)) {

            AnalysisTask actual =
                    analysisTaskMapper.selectById(task.getId());

            assertEquals(1, actual.getStatus());
            assertEquals(0, actual.getRecoveryCount());

            assertEquals(task.getExecutionVersion(),
                    actual.getExecutionVersion());

            assertNotNull(actual.getStartTime());
        }

        // 5. 第一个任务新增的Outbox消息已经回滚
        assertTrue(findOutboxEvents(task1.getId()).isEmpty());

        // 6. 第二个任务只保留预先插入的消息
        List<AnalysisTaskOutbox> events =
                findOutboxEvents(task2.getId());

        assertEquals(1, events.size());
        assertEquals(outbox.getId(), events.get(0).getId());
    }


}
