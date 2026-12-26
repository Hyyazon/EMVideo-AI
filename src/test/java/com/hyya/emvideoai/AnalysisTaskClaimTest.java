package com.hyya.emvideoai;


import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import lombok.extern.slf4j.Slf4j;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest(
        classes = AnalysisTaskClaimTest.ClaimTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
@Slf4j
class AnalysisTaskClaimTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    @Import(AnalysisTaskTransactionService.class)
    static class ClaimTestConfiguration {
    }

    @DynamicPropertySource
    static void configureIsolatedDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    @Autowired
    private AnalysisTaskTransactionService transactionService;

    @MockitoSpyBean
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long taskId;

    @BeforeEach
    void setUp() {

        // 构造一条独立的测试任务
        AnalysisTask task = new AnalysisTask();

        task.setMediaId(ThreadLocalRandom.current().nextLong(900_000_000_000L, 1_000_000_000_000L));
        task.setUserId(900000000000L);

        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());
        task.setStage(AnalysisTaskStage.PENDING.getCode());

        task.setRetryCount(0);
        task.setExecutionVersion(0);

        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        analysisTaskMapper.insert(task);

        taskId = task.getId();
    }

    @AfterEach
    void cleanUp() {

        // 只删除本次创建的测试任务
        if (taskId != null) {
            analysisTaskMapper.deleteById(taskId);
        }
    }

    /**
     * 测试一：正常抢占任务
     */
    @Test
    void shouldClaimTaskSuccessfully() {

        AnalysisTask task =
                transactionService.claimAndLoad(taskId);

        assertNotNull(task);

        assertEquals(
                AnalysisTaskStatus.RUNNING.getCode(),
                task.getStatus()
        );

        assertEquals(1, task.getExecutionVersion());

        assertNotNull(task.getStartTime());

        // 重新查询数据库，验证事务已经提交
        AnalysisTask latest =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.RUNNING.getCode(),
                latest.getStatus()
        );

        assertEquals(1, latest.getExecutionVersion());
    }

    /**
     * 测试二：同一任务不能重复抢占
     */
    @Test
    void shouldRejectRepeatedClaim() {

        AnalysisTask first =
                transactionService.claimAndLoad(taskId);

        AnalysisTask second =
                transactionService.claimAndLoad(taskId);

        assertNotNull(first);

        assertNull(second);

        AnalysisTask latest =
                analysisTaskMapper.selectById(taskId);

        assertEquals(1, latest.getExecutionVersion());
    }

    /**
     * 测试三：10个线程同时抢占同一个任务
     */
    @Test
    void shouldAllowOnlyOneConcurrentClaim() throws Exception {

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CyclicBarrier barrier =
                new CyclicBarrier(threadCount);

        List<Future<AnalysisTask>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    // 等待所有线程到达屏障
                    barrier.await(10, TimeUnit.SECONDS);

                    // 同时竞争同一个任务
                    AnalysisTask task =
                            transactionService.claimAndLoad(taskId);

                    log.info("线程 {} 抢占结果：{}",
                            Thread.currentThread().getName(),
                            task != null);

                    return task;
                }));
            }

            int successCount = 0;

            for (Future<AnalysisTask> future : futures) {

                AnalysisTask task =
                        future.get(30, TimeUnit.SECONDS);

                if (task != null) {
                    successCount++;

                    assertEquals(1, task.getExecutionVersion());
                }
            }

            // 只能有一个线程抢占成功
            assertEquals(1, successCount);

            // 再次检查数据库最终状态
            AnalysisTask latest =
                    analysisTaskMapper.selectById(taskId);

            assertEquals(
                    AnalysisTaskStatus.RUNNING.getCode(),
                    latest.getStatus()
            );

            assertEquals(1, latest.getExecutionVersion());

            log.info("最终抢占成功线程数：{}", successCount);

        } finally {
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void shouldRollbackClaimWhenExceptionOccurs() {
        // 先读取事务内已经更新的数据，再模拟抢占后的任务读取缺失。
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            ClaimState claimedTask = readClaimState(taskId);
            assertNotNull(claimedTask);
            assertEquals(AnalysisTaskStatus.RUNNING.getCode(), claimedTask.status());
            assertEquals(1, claimedTask.executionVersion());
            assertNotNull(claimedTask.startTime());
            return null;
        }).when(analysisTaskMapper).selectById(taskId);

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> transactionService.claimAndLoad(taskId)
        );
        assertEquals("抢占成功后未查询到任务，taskId=" + taskId, exception.getMessage());

        ClaimState latest = readClaimState(taskId);
        assertNotNull(latest);

        assertEquals(AnalysisTaskStatus.QUEUED.getCode(), latest.status());
        assertEquals(0, latest.executionVersion());
        assertNull(latest.startTime());
    }

    private ClaimState readClaimState(Long id) {
        return jdbcTemplate.queryForObject("""
                SELECT status, execution_version, start_time
                FROM analysis_task WHERE id = ?
                """, (row, rowIndex) -> new ClaimState(
                row.getInt("status"),
                row.getInt("execution_version"),
                row.getObject("start_time", LocalDateTime.class)), id);
    }

    private record ClaimState(int status, int executionVersion, LocalDateTime startTime) {
    }

    @Test
    void shouldClaimTaskWithExpectedVersion() {

        AnalysisTask task =
                transactionService.claimAndLoadByVersion(taskId, 0);

        assertNotNull(task);

        assertEquals(
                AnalysisTaskStatus.RUNNING.getCode(),
                task.getStatus()
        );

        assertEquals(1, task.getExecutionVersion());

        AnalysisTask actual =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.RUNNING.getCode(),
                actual.getStatus()
        );

        assertEquals(1, actual.getExecutionVersion());
        assertNotNull(actual.getStartTime());
    }

    @Test
    void shouldRejectStaleMessageVersion() {

        // 模拟任务已经进入下一轮等待执行状态
        assertEquals(1, jdbcTemplate.update("""
            UPDATE analysis_task
            SET execution_version = 2
            WHERE id = ?
            """, taskId));

        // 旧版本消息尝试抢占
        AnalysisTask stale =
                transactionService.claimAndLoadByVersion(taskId, 1);

        assertNull(stale);

        // 确认任务状态没有被旧消息修改
        AnalysisTask actual =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.QUEUED.getCode(),
                actual.getStatus()
        );

        assertEquals(2, actual.getExecutionVersion());

        // 正确版本的消息仍然可以抢占
        AnalysisTask claimed =
                transactionService.claimAndLoadByVersion(taskId, 2);

        assertNotNull(claimed);
        assertEquals(3, claimed.getExecutionVersion());
    }

    @Test
    void shouldRejectDuplicateMessageClaim() {

        AnalysisTask first =
                transactionService.claimAndLoadByVersion(taskId, 0);

        AnalysisTask second =
                transactionService.claimAndLoadByVersion(taskId, 0);

        assertNotNull(first);
        assertNull(second);

        AnalysisTask actual =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.RUNNING.getCode(),
                actual.getStatus()
        );

        assertEquals(1, actual.getExecutionVersion());
    }

    @Test
    void shouldAllowOnlyOneConcurrentVersionedClaim() throws Exception {

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CyclicBarrier barrier =
                new CyclicBarrier(threadCount);

        List<Future<AnalysisTask>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    // 等待所有线程到达屏障
                    barrier.await(10, TimeUnit.SECONDS);

                    // 同时竞争同一个任务
                    AnalysisTask task =
                            transactionService.claimAndLoadByVersion(taskId, 0);

                    log.info("线程 {} 抢占结果：{}",
                            Thread.currentThread().getName(),
                            task != null);

                    return task;
                }));
            }

            int successCount = 0;

            for (Future<AnalysisTask> future : futures) {

                AnalysisTask task =
                        future.get(30, TimeUnit.SECONDS);

                if (task != null) {
                    successCount++;

                    assertEquals(1, task.getExecutionVersion());
                }
            }

            // 只能有一个线程抢占成功
            assertEquals(1, successCount);

            // 再次检查数据库最终状态
            AnalysisTask latest =
                    analysisTaskMapper.selectById(taskId);

            assertEquals(
                    AnalysisTaskStatus.RUNNING.getCode(),
                    latest.getStatus()
            );

            assertEquals(1, latest.getExecutionVersion());

            log.info("最终抢占成功线程数：{}", successCount);

        } finally {
            executor.shutdownNow();
            executor.awaitTermination(10, TimeUnit.SECONDS);
        }
    }

}
