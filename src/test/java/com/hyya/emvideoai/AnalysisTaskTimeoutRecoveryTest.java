package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.support.AnalysisSchedulerState;
import com.hyya.emvideoai.support.AnalysisTaskExecutionRegistry;
import com.hyya.emvideoai.support.AnalysisTaskRecoveryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class AnalysisTaskTimeoutRecoveryTest {

    @Autowired
    private AnalysisTaskRecoveryService recoveryService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private AnalysisTaskExecutionRegistry executionRegistry;

    @Autowired
    private AnalysisSchedulerState schedulerState;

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

    private AnalysisTask createTask(
            int status,
            int recoveryCount,
            LocalDateTime startTime) {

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
        task.setStartTime(startTime);

        analysisTaskMapper.insert(task);

        testTaskIds.add(task.getId());

        return task;
    }

    @Test
    void shouldRecoverTimeoutTask() {

        AnalysisTask task = createTask(
                1, 0,
                LocalDateTime.now().minusMinutes(20)
        );

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(0, actual.getStage());

        assertEquals(1, actual.getRecoveryCount());
        assertEquals(1, actual.getRetryCount());
        assertEquals(2, actual.getExecutionVersion());

        assertEquals("测试转录文本", actual.getTranscript());

        assertNull(actual.getStartTime());
        assertNull(actual.getFinishTime());

        assertFalse(executionRegistry.isExecuting(task.getId()));
    }

    @Test
    void shouldNotRecoverExecutingTask() {

        AnalysisTask task = createTask(
                1, 0,
                LocalDateTime.now().minusMinutes(20)
        );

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
    }

    @Test
    void shouldFailTaskWhenRecoveryLimitReached() {

        AnalysisTask task = createTask(
                1, 1,
                LocalDateTime.now().minusMinutes(20)
        );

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
    }

    @Test
    void shouldIgnoreTaskBeforeTimeout() {

        AnalysisTask task = createTask(
                1, 0,
                LocalDateTime.now().minusMinutes(2)
        );

        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(1, actual.getStatus());
        assertEquals(0, actual.getRecoveryCount());
    }

    @Test
    void shouldIgnoreNonRunningTasks() {

        AnalysisTask queued = createTask(
                0, 0,
                LocalDateTime.now().minusMinutes(20)
        );

        AnalysisTask succeeded = createTask(
                2, 0,
                LocalDateTime.now().minusMinutes(20)
        );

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
    void shouldRejectStaleExecutionVersion() {

        AnalysisTask task = createTask(
                1, 0,
                LocalDateTime.now().minusMinutes(20)
        );

        int affectedRows =
                analysisTaskMapper.recoverTimeoutTask(
                        task.getId(),
                        task.getExecutionVersion() - 1,
                        LocalDateTime.now().minusMinutes(10),
                        1
                );

        assertEquals(0, affectedRows);

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(1, actual.getStatus());
        assertEquals(0, actual.getRecoveryCount());
    }

    @Test
    void shouldNotRecoverSameTaskTwice() {

        AnalysisTask task = createTask(
                1, 0,
                LocalDateTime.now().minusMinutes(20)
        );

        recoveryService.recoverTimeoutTasks();
        recoveryService.recoverTimeoutTasks();

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(1, actual.getRecoveryCount());
    }


}