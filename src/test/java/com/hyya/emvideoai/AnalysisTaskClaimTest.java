package com.hyya.emvideoai;


import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Slf4j
class AnalysisTaskClaimTest {

    @Autowired
    private AnalysisTaskTransactionService transactionService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private SiliconFlowProperties properties;

    private Long taskId;

    @BeforeEach
    void setUp() {

        // 构造一条独立的测试任务
        AnalysisTask task = new AnalysisTask();

        task.setMediaId(900000000000L);
        task.setUserId(900000000000L);

        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());
        task.setStage(AnalysisTaskStage.PENDING.getCode());

        task.setRetryCount(0);
        task.setExecutionVersion(0);

        task.setAsrModel(properties.getAsrModel());
        task.setLlmModel(properties.getLlmModel());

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

        assertThrows(
                IllegalStateException.class,
                () -> transactionService.claimAndLoad(taskId)
        );

        AnalysisTask latest =
                analysisTaskMapper.selectById(taskId);

        assertEquals(
                AnalysisTaskStatus.QUEUED.getCode(),
                latest.getStatus()
        );

        assertEquals(0, latest.getExecutionVersion());

        assertNull(latest.getStartTime());
    }
}
