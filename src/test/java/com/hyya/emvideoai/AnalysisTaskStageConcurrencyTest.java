
package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import org.junit.jupiter.api.AfterEach;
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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskStageConcurrencyTest.TestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
class AnalysisTaskStageConcurrencyTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    static class TestConfiguration {
    }

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final Integer STAGE_CODE =
            AnalysisTaskStageCode.ASR.getCode();

    private static final Integer OLD_VERSION = 1;

    private static final Integer CURRENT_VERSION = 3;

    private Long taskId;

    private Long stageId;

    @BeforeEach
    void setUp() {

        String database = jdbcTemplate.queryForObject(
                "SELECT DATABASE()",
                String.class
        );

        assertEquals(
                "emvideo_ai",
                database,
                "当前连接的数据库不正确"
        );

        // 创建当前版本的 RUNNING 任务
        AnalysisTask task = new AnalysisTask();

        task.setMediaId(
                ThreadLocalRandom.current().nextLong(
                        900_000_000_000L,
                        1_000_000_000_000L
                )
        );

        task.setUserId(900000000000L);
        task.setStatus(AnalysisTaskStatus.RUNNING.getCode());
        task.setStage(AnalysisTaskStage.TRANSCRIBING.getCode());
        task.setExecutionVersion(CURRENT_VERSION);
        task.setRetryCount(0);
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");
        task.setStartTime(LocalDateTime.now());

        assertEquals(1, analysisTaskMapper.insert(task));

        taskId = task.getId();

        // 创建尚未领取的 ASR 阶段
        AnalysisTaskStageRecord stage =
                new AnalysisTaskStageRecord();

        stage.setTaskId(taskId);
        stage.setStageCode(STAGE_CODE);
        stage.setStatus(
                AnalysisTaskStageStatus.PENDING.getCode()
        );
        stage.setExecutionVersion(0);
        stage.setAttemptCount(0);

        assertEquals(
                1,
                analysisTaskStageMapper.insert(stage)
        );

        stageId = stage.getId();
    }

    @AfterEach
    void cleanUp() {

        if (taskId != null) {

            jdbcTemplate.update(
                    "DELETE FROM analysis_task_stage WHERE task_id = ?",
                    taskId
            );

            jdbcTemplate.update(
                    "DELETE FROM analysis_task WHERE id = ?",
                    taskId
            );
        }
    }

    /**
     * TEST-08A：
     * 多个线程同时抢占同一个阶段，
     * 只能有一个线程成功。
     */
    @Test
    void shouldAllowOnlyOneConcurrentStageClaim()
            throws Exception {

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CyclicBarrier barrier =
                new CyclicBarrier(threadCount);

        List<Future<ClaimResult>> futures =
                new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    String attemptId =
                            UUID.randomUUID().toString();

                    // 等待所有线程准备就绪
                    barrier.await(
                            10,
                            TimeUnit.SECONDS
                    );

                    int affectedRows =
                            analysisTaskStageMapper.claimStage(
                                    taskId,
                                    STAGE_CODE,
                                    CURRENT_VERSION,
                                    attemptId
                            );

                    return new ClaimResult(
                            affectedRows,
                            attemptId
                    );
                }));
            }

            int successCount = 0;

            String successfulAttemptId = null;

            for (Future<ClaimResult> future : futures) {

                ClaimResult result =
                        future.get(
                                30,
                                TimeUnit.SECONDS
                        );

                assertTrue(
                        result.affectedRows() == 0
                                || result.affectedRows() == 1
                );

                if (result.affectedRows() == 1) {

                    successCount++;

                    successfulAttemptId =
                            result.attemptId();
                }
            }

            // 只能有一个线程成功获取执行权
            assertEquals(1, successCount);

            AnalysisTaskStageRecord latest =
                    analysisTaskStageMapper.selectById(
                            stageId
                    );

            assertEquals(
                    AnalysisTaskStageStatus.RUNNING.getCode(),
                    latest.getStatus()
            );

            assertEquals(
                    CURRENT_VERSION,
                    latest.getExecutionVersion()
            );

            assertEquals(
                    1,
                    latest.getAttemptCount()
            );

            assertEquals(
                    successfulAttemptId,
                    latest.getAttemptId()
            );

            assertNotNull(latest.getStartTime());

        } finally {

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            15,
                            TimeUnit.SECONDS
                    )
            );
        }
    }

    /**
     * TEST-08B：
     * 新版本 Worker 接管旧版本 RUNNING 阶段。
     */
    @Test
    void shouldTakeOverOldRunningStage() {

        prepareOldRunningStage();

        String newAttemptId =
                UUID.randomUUID().toString();

        int affectedRows =
                analysisTaskStageMapper.claimStage(
                        taskId,
                        STAGE_CODE,
                        CURRENT_VERSION,
                        newAttemptId
                );

        assertEquals(1, affectedRows);

        AnalysisTaskStageRecord latest =
                analysisTaskStageMapper.selectById(stageId);

        assertEquals(
                AnalysisTaskStageStatus.RUNNING.getCode(),
                latest.getStatus()
        );

        assertEquals(
                CURRENT_VERSION,
                latest.getExecutionVersion()
        );

        assertEquals(
                newAttemptId,
                latest.getAttemptId()
        );

        // 旧 Worker 执行一次，新 Worker 接管一次
        assertEquals(2, latest.getAttemptCount());

        assertNotNull(latest.getStartTime());
        assertNull(latest.getFinishTime());

        // 同一执行版本不能再次领取
        assertEquals(
                0,
                analysisTaskStageMapper.claimStage(
                        taskId,
                        STAGE_CODE,
                        CURRENT_VERSION,
                        UUID.randomUUID().toString()
                )
        );

        assertEquals(
                latest,
                analysisTaskStageMapper.selectById(stageId)
        );
    }

    /**
     * TEST-08C：
     * 新 Worker 接管后，旧 Worker
     * 无法提交成功结果，也无法标记失败。
     */
    @Test
    void shouldRejectStaleWorkerAfterTakeover() {

        prepareOldRunningStage();

        String newAttemptId =
                UUID.randomUUID().toString();

        assertEquals(
                1,
                analysisTaskStageMapper.claimStage(
                        taskId,
                        STAGE_CODE,
                        CURRENT_VERSION,
                        newAttemptId
                )
        );

        AnalysisTaskStageRecord before =
                analysisTaskStageMapper.selectById(stageId);

        // 旧 Worker 使用旧版本、旧 attemptId 提交
        assertEquals(
                0,
                analysisTaskStageMapper.completeStage(
                        taskId,
                        STAGE_CODE,
                        OLD_VERSION,
                        "old-attempt",
                        "test/stale.txt",
                        "a".repeat(64),
                        "b".repeat(64),
                        100L
                )
        );

        // 旧 Worker 尝试标记失败
        assertEquals(
                0,
                analysisTaskStageMapper.failStage(
                        taskId,
                        STAGE_CODE,
                        OLD_VERSION,
                        "old-attempt",
                        500,
                        "旧 Worker 执行失败"
                )
        );

        // 即使使用当前版本，旧 attemptId 也不能提交
        assertEquals(
                0,
                analysisTaskStageMapper.completeStage(
                        taskId,
                        STAGE_CODE,
                        CURRENT_VERSION,
                        "old-attempt",
                        "test/stale.txt",
                        "a".repeat(64),
                        "b".repeat(64),
                        100L
                )
        );

        // 确认所有非法更新均未修改阶段记录
        assertEquals(
                before,
                analysisTaskStageMapper.selectById(stageId)
        );

        // 新 Worker 使用合法执行权正常提交
        assertEquals(
                1,
                analysisTaskStageMapper.completeStage(
                        taskId,
                        STAGE_CODE,
                        CURRENT_VERSION,
                        newAttemptId,
                        "test/current.txt",
                        "c".repeat(64),
                        "d".repeat(64),
                        128L
                )
        );

        AnalysisTaskStageRecord latest =
                analysisTaskStageMapper.selectById(stageId);

        assertEquals(
                AnalysisTaskStageStatus.SUCCESS.getCode(),
                latest.getStatus()
        );

        assertEquals(
                newAttemptId,
                latest.getAttemptId()
        );

        assertEquals(
                "test/current.txt",
                latest.getOutputObjectKey()
        );
    }

    /**
     * 模拟旧版本 Worker 遗留的 RUNNING 阶段。
     */
    private void prepareOldRunningStage() {

        int affectedRows = jdbcTemplate.update("""
                UPDATE analysis_task_stage
                SET status = ?,
                    execution_version = ?,
                    attempt_id = ?,
                    attempt_count = 1,
                    start_time = NOW()
                WHERE id = ?
                """,
                AnalysisTaskStageStatus.RUNNING.getCode(),
                OLD_VERSION,
                "old-attempt",
                stageId
        );

        assertEquals(1, affectedRows);
    }

    private record ClaimResult(
            int affectedRows,
            String attemptId
    ) {
    }
}
