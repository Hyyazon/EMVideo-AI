package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskStageExecutionTest.TestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
@Transactional
class AnalysisTaskStageExecutionTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    static class TestConfiguration {
    }

    @Autowired
    private AnalysisTaskMapper taskMapper;

    @Autowired
    private AnalysisTaskStageMapper stageMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final int STAGE_CODE = AnalysisTaskStageCode.ASR.getCode();
    private static final int OLD_VERSION = 1;
    private static final int NEW_VERSION = 3;

    private static final String OUTPUT_KEY = "test/asr/result.txt";
    private static final String OUTPUT_SHA256 = "a".repeat(64);
    private static final String FINGERPRINT = "b".repeat(64);
    private static final long OUTPUT_SIZE = 128L;

    private Long taskId;
    private Long stageId;
    private String attemptId;

    @BeforeEach
    void setUp() {
        // application-test.yaml 必须指向独立测试库，不允许误写项目业务库。
        String database = jdbcTemplate.queryForObject(
                "SELECT DATABASE()",
                String.class
        );

        assertEquals(
                "emvideo_ai",
                database,
                "当前连接的数据库不正确"
        );

        // 创建仅用于本次测试的 RUNNING 任务。
        AnalysisTask task = new AnalysisTask();
        task.setMediaId(ThreadLocalRandom.current()
                .nextLong(900_000_000_000L, 1_000_000_000_000L));
        task.setUserId(900000000000L);
        task.setStatus(AnalysisTaskStatus.RUNNING.getCode());
        task.setStage(AnalysisTaskStage.TRANSCRIBING.getCode());
        task.setRetryCount(0);
        task.setExecutionVersion(OLD_VERSION);
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");
        task.setStartTime(LocalDateTime.now());

        assertEquals(1, taskMapper.insert(task));
        taskId = task.getId();
        assertNotNull(taskId);

        // 直接构造旧 Worker 正在执行的 ASR 阶段；
        // 有意不依赖 claimStage，避免将另一个待测方法引入前置条件。
        attemptId = UUID.randomUUID().toString();

        AnalysisTaskStageRecord stage = new AnalysisTaskStageRecord();
        stage.setTaskId(taskId);
        stage.setStageCode(STAGE_CODE);
        stage.setStatus(AnalysisTaskStageStatus.RUNNING.getCode());
        stage.setAttemptCount(1);
        stage.setExecutionVersion(OLD_VERSION);
        stage.setAttemptId(attemptId);
        stage.setStartTime(LocalDateTime.now());

        assertEquals(1, stageMapper.insert(stage));
        stageId = stage.getId();
        assertNotNull(stageId);
    }

    // TEST-05A：阶段仍属于旧 Worker，但主任务执行权已经转移。
    @Test
    void shouldRejectCompletionWhenTaskVersionChanged() {
        advanceTaskVersion();

        assertCompletionRejected(OLD_VERSION, attemptId);
    }

    // TEST-05B：主任务版本匹配，但 ASR 阶段仍属于旧执行轮次。
    @Test
    void shouldRejectCompletionWhenStageVersionDoesNotMatch() {
        advanceTaskVersion();

        assertCompletionRejected(NEW_VERSION, attemptId);
    }

    // TEST-05C：任务版本与阶段版本都正确，只有 attemptId 错误。
    @Test
    void shouldRejectCompletionWhenAttemptIdDoesNotMatch() {
        assertCompletionRejected(OLD_VERSION, UUID.randomUUID().toString());
    }

    // TEST-05D：所有执行权条件均满足，合法 Worker 可以提交。
    @Test
    void shouldCompleteStageWhenOwnershipMatches() {
        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord before = stageMapper.selectById(stageId);

        assertEquals(1, completeStage(OLD_VERSION, attemptId));

        AnalysisTaskStageRecord after = stageMapper.selectById(stageId);

        assertEquals(AnalysisTaskStageStatus.SUCCESS.getCode(), after.getStatus());
        assertEquals(OLD_VERSION, after.getExecutionVersion());
        assertEquals(attemptId, after.getAttemptId());
        assertEquals(before.getAttemptCount(), after.getAttemptCount());
        assertEquals(FINGERPRINT, after.getInputFingerprint());
        assertEquals(OUTPUT_KEY, after.getOutputObjectKey());
        assertEquals(OUTPUT_SHA256, after.getOutputSha256());
        assertEquals(Long.valueOf(OUTPUT_SIZE), after.getOutputSize());
        assertNotNull(after.getFinishTime());
        assertNull(after.getErrorCode());
        assertNull(after.getErrorMessage());

        // ASR 完成只更新阶段表，不能直接令主任务成功。
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }

    // TEST-05E：旧 Worker 失去主任务执行权后也不能将阶段写为 FAILED。
    @Test
    void shouldRejectFailureFromStaleWorker() {
        advanceTaskVersion();

        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord beforeStage = stageMapper.selectById(stageId);

        int affectedRows = stageMapper.failStage(
                taskId,
                STAGE_CODE,
                OLD_VERSION,
                attemptId,
                500,
                "test stale worker failure"
        );

        assertEquals(0, affectedRows);
        assertEquals(beforeStage, stageMapper.selectById(stageId));
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }

    // 额外检查：当前版本内的错误 attemptId 同样不能标记失败。
    @Test
    void shouldRejectFailureFromWrongAttempt() {
        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord beforeStage = stageMapper.selectById(stageId);

        int affectedRows = stageMapper.failStage(
                taskId,
                STAGE_CODE,
                OLD_VERSION,
                UUID.randomUUID().toString(),
                500,
                "test wrong attempt failure"
        );

        assertEquals(0, affectedRows);
        assertEquals(beforeStage, stageMapper.selectById(stageId));
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }

    private void advanceTaskVersion() {
        // 在隔离测试库的同一回滚事务中模拟任务执行版本变化；
        // 故意不更新阶段版本，以构造新 Worker 尚未接管阶段的窗口。
        assertEquals(1, jdbcTemplate.update("""
                UPDATE analysis_task
                SET execution_version = ?
                WHERE id = ?
                """, NEW_VERSION, taskId));

        assertEquals(NEW_VERSION,
                taskMapper.selectById(taskId).getExecutionVersion());
        assertEquals(OLD_VERSION,
                stageMapper.selectById(stageId).getExecutionVersion());
    }

    private int completeStage(Integer version, String attempt) {
        return stageMapper.completeStage(
                taskId,
                STAGE_CODE,
                version,
                attempt,
                OUTPUT_KEY,
                OUTPUT_SHA256,
                FINGERPRINT,
                OUTPUT_SIZE
        );
    }

    private void assertCompletionRejected(Integer version, String attempt) {
        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord beforeStage = stageMapper.selectById(stageId);

        assertEquals(0, completeStage(version, attempt));

        // 重新从数据库读取，确保被拒绝的写入没有改变任何字段。
        assertEquals(beforeStage, stageMapper.selectById(stageId));
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }
}