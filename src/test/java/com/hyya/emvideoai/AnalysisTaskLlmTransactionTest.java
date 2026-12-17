package com.hyya.emvideoai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(
        classes = AnalysisTaskLlmTransactionTest.TestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
// 不要给本类或测试方法加 @Transactional。
// 要由真实业务 Service 自己开启、提交、回滚事务。
class AnalysisTaskLlmTransactionTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    @Import(AnalysisTaskTransactionService.class)
    static class TestConfiguration {
    }

    @Autowired
    private AnalysisTaskTransactionService transactionService;

    // 除 TEST-06C 中指定的方法外，它仍执行真实 Mapper SQL。
    @MockitoSpyBean
    private AnalysisTaskMapper taskMapper;

    @Autowired
    private AnalysisTaskStageMapper stageMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final int LLM_STAGE = AnalysisTaskStageCode.LLM_ANALYSIS.getCode();
    private static final int OLD_VERSION = 1;
    private static final int CURRENT_VERSION = 3;
    private static final String FINGERPRINT = "b".repeat(64);
    private static final String RESULT_JSON = """
            {
              "summary": "用于事务一致性测试的视频摘要",
              "keywords": ["Java", "MyBatis", "事务"],
              "keyPoints": ["阶段结果与主任务状态原子提交"]
            }
            """;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private Long taskId;
    private Long stageId;
    private String attemptId;

    @BeforeEach
    void setUp() {
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive(),
                "测试不能拥有外层事务");

        String database = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        assertEquals("emvideo_ai", database,
                "当前连接的数据库不正确；请确认是本地开发库，禁止使用生产库");

        AnalysisTask task = new AnalysisTask();
        task.setMediaId(ThreadLocalRandom.current()
                .nextLong(900_000_000_000L, 1_000_000_000_000L));
        task.setUserId(900000000000L);
        task.setStatus(AnalysisTaskStatus.RUNNING.getCode());
        task.setStage(AnalysisTaskStage.SUMMARIZING.getCode());
        task.setRetryCount(0);
        task.setExecutionVersion(CURRENT_VERSION);
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");
        task.setStartTime(LocalDateTime.now());

        assertEquals(1, taskMapper.insert(task));
        taskId = task.getId();
        assertNotNull(taskId);

        attemptId = UUID.randomUUID().toString();

        AnalysisTaskStageRecord stage = new AnalysisTaskStageRecord();
        stage.setTaskId(taskId);
        stage.setStageCode(LLM_STAGE);
        stage.setStatus(AnalysisTaskStageStatus.RUNNING.getCode());
        stage.setAttemptCount(1);
        stage.setExecutionVersion(CURRENT_VERSION);
        stage.setAttemptId(attemptId);
        stage.setStartTime(LocalDateTime.now());

        assertEquals(1, stageMapper.insert(stage));
        stageId = stage.getId();
        assertNotNull(stageId);
    }

    @AfterEach
    void cleanUp() {
        // 测试事务故意不包裹业务事务，因此必须显式清理。
        // 仅删除本次测试自己创建的记录。
        if (taskId != null) {
            jdbcTemplate.update(
                    "DELETE FROM analysis_task_stage WHERE task_id = ?", taskId);
            jdbcTemplate.update(
                    "DELETE FROM analysis_task WHERE id = ?", taskId);
        }
    }

    // TEST-06A：正常完成 LLM 阶段，两张表同时提交成功。
    @Test
    void shouldCommitStageAndTaskTogether() throws JsonProcessingException {
        completeLlmStage(attemptId);

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        AnalysisTaskStageRecord stage = stageMapper.selectById(stageId);

        assertEquals(AnalysisTaskStageStatus.SUCCESS.getCode(), stage.getStatus());
        assertEquals(CURRENT_VERSION, stage.getExecutionVersion());
        assertEquals(attemptId, stage.getAttemptId());
        assertEquals(1, stage.getAttemptCount());
        assertEquals(FINGERPRINT, stage.getInputFingerprint());
        assertNotNull(stage.getFinishTime());

        // LLM 的 JSON 存储在任务表，而不是 MinIO 阶段产物字段。
        assertNull(stage.getOutputObjectKey());
        assertNull(stage.getOutputSha256());
        assertNull(stage.getOutputSize());

        assertTaskSucceeded();
    }

    // TEST-06B：阶段执行权校验失败，主任务不能被标记成功。
    @Test
    void shouldNotCompleteTaskWhenStageUpdateFails() {
        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord beforeStage = stageMapper.selectById(stageId);

        assertThrows(TaskExecutionLostException.class,
                () -> completeLlmStage(UUID.randomUUID().toString()));

        verify(taskMapper, never()).markSucceeded(taskId, CURRENT_VERSION, RESULT_JSON);

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(beforeStage, stageMapper.selectById(stageId));
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }

    // TEST-06C：真实阶段 UPDATE 已成功，但模拟主任务 UPDATE 返回0。
    // 阶段必须在业务事务退出之后回滚，而不是依靠测试事务回滚。
    @Test
    void shouldRollbackCompletedStageWhenTaskUpdateFails() {
        AnalysisTask beforeTask = taskMapper.selectById(taskId);
        AnalysisTaskStageRecord beforeStage = stageMapper.selectById(stageId);

        // 仅在第二次 UPDATE 处注入故障；阶段 SQL 仍真实执行。
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive(),
                    "主任务更新应位于业务事务中");

            Integer status = jdbcTemplate.queryForObject(
                    "SELECT status FROM analysis_task_stage WHERE id = ?",
                    Integer.class,
                    stageId
            );
            String fingerprint = jdbcTemplate.queryForObject(
                    "SELECT input_fingerprint FROM analysis_task_stage WHERE id = ?",
                    String.class,
                    stageId
            );

            // 在同一事务内确认第一条 UPDATE 确实已经完成。
            assertEquals(AnalysisTaskStageStatus.SUCCESS.getCode(), status);
            assertEquals(FINGERPRINT, fingerprint);

            // 模拟主任务 CAS 更新失败。
            return 0;
        }).when(taskMapper).markSucceeded(taskId, CURRENT_VERSION, RESULT_JSON);

        assertThrows(TaskExecutionLostException.class, () -> completeLlmStage(attemptId));

        verify(taskMapper).markSucceeded(taskId, CURRENT_VERSION, RESULT_JSON);

        // 业务事务已退出；重新查库，不能看到刚才的 SUCCESS 状态。
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(beforeStage, stageMapper.selectById(stageId));
        assertEquals(beforeTask, taskMapper.selectById(taskId));
    }

    // TEST-06D：历史 LLM SUCCESS 结果满足复用条件时，
    // 应完成当前主任务，并保留历史阶段记录。
    @Test
    void shouldCompleteTaskByReusingHistoricalLlmResult() throws JsonProcessingException {
        assertEquals(1, jdbcTemplate.update("""
                UPDATE analysis_task_stage
                SET status = ?, execution_version = ?, input_fingerprint = ?,
                    finish_time = NOW()
                WHERE id = ?
                """, AnalysisTaskStageStatus.SUCCESS.getCode(),
                OLD_VERSION, FINGERPRINT, stageId));

        assertEquals(1, jdbcTemplate.update("""
                UPDATE analysis_task SET result_json = ? WHERE id = ?
                """, RESULT_JSON, taskId));

        AnalysisTaskStageRecord history = stageMapper.selectById(stageId);
        String historicalResultJson = taskMapper.selectById(taskId).getResultJson();

        transactionService.completeLlmStageByReuse(
                taskId,
                CURRENT_VERSION,
                OLD_VERSION,
                attemptId,
                FINGERPRINT,
                historicalResultJson
        );

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertTaskSucceeded();

        // 复用不重新领取阶段，历史 attemptId / 版本 / 次数均应保留。
        assertEquals(history, stageMapper.selectById(stageId));
    }

    private void completeLlmStage(String attempt) {
        transactionService.completeLlmStage(
                taskId,
                CURRENT_VERSION,
                attempt,
                FINGERPRINT,
                RESULT_JSON
        );
    }

    private void assertTaskSucceeded() throws JsonProcessingException {
        AnalysisTask task = taskMapper.selectById(taskId);
        assertNotNull(task);
        assertEquals(AnalysisTaskStatus.SUCCESS.getCode(), task.getStatus());
        assertEquals(AnalysisTaskStage.COMPLETED.getCode(), task.getStage());
        assertEquals(CURRENT_VERSION, task.getExecutionVersion());
        assertNotNull(task.getFinishTime());
        assertNotNull(task.getResultJson());

        // MySQL JSON 字段可能调整空格及属性顺序，按 JSON 树比较。
        assertEquals(objectMapper.readTree(RESULT_JSON),
                objectMapper.readTree(task.getResultJson()));
    }
}