
package com.hyya.emvideoai;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        classes = AnalysisTaskConstraintTest.ConstraintTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
@Transactional
class AnalysisTaskConstraintTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class ConstraintTestConfiguration {
    }

    @DynamicPropertySource
    static void configureIsolatedDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final int QUEUED = 0;
    private static final int RUNNING = 1;
    private static final int SUCCEEDED = 2;
    private static final int FAILED = 3;
    private static final int MYSQL_CHECK_CONSTRAINT_VIOLATION = 3819;

    private static final long USER_ID = 1L;

    // 生成专用于测试的媒体ID，降低与现有数据冲突的概率
    private long newMediaId() {
        return ThreadLocalRandom.current()
                .nextLong(1_000_000_000L, 9_000_000_000L);
    }

    // 插入测试任务
    private int insertTask(long mediaId, int status) {
        return jdbcTemplate.update("""
                INSERT INTO analysis_task
                    (media_id, user_id, status, stage,
                     asr_model, llm_model)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                mediaId,
                USER_ID,
                status,
                status == SUCCEEDED ? 4 : 0,
                "test-asr-model",
                "test-llm-model"
        );
    }

    // 更新指定媒体的任务状态
    private int updateStatus(
            long mediaId, int oldStatus, int newStatus) {

        return jdbcTemplate.update("""
                UPDATE analysis_task
                SET status = ?
                WHERE media_id = ?
                  AND status = ?
                """,
                newStatus,
                mediaId,
                oldStatus
        );
    }

    // 查询指定媒体的活动任务数量
    private int countActiveTasks(long mediaId) {

        Integer count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM analysis_task
                WHERE media_id = ?
                  AND status IN (0, 1)
                """,
                Integer.class,
                mediaId
        );

        return count;
    }

    // 1. 同一媒体可以拥有多个成功任务
    @Test
    void shouldAllowMultipleSucceededTasks() {

        long mediaId = newMediaId();

        assertEquals(1, insertTask(mediaId, SUCCEEDED));
        assertEquals(1, insertTask(mediaId, SUCCEEDED));

        assertEquals(0, countActiveTasks(mediaId));
    }

    // 2. 同一媒体可以拥有多个失败任务
    @Test
    void shouldAllowMultipleFailedTasks() {

        long mediaId = newMediaId();

        assertEquals(1, insertTask(mediaId, FAILED));
        assertEquals(1, insertTask(mediaId, FAILED));

        assertEquals(0, countActiveTasks(mediaId));
    }

    // 3. 同一媒体不能拥有两个排队任务
    @Test
    void shouldRejectDuplicateQueuedTasks() {

        long mediaId = newMediaId();

        insertTask(mediaId, QUEUED);

        assertThrows(
                DuplicateKeyException.class,
                () -> insertTask(mediaId, QUEUED)
        );

        assertEquals(1, countActiveTasks(mediaId));
    }

    // 4. 排队任务与执行中任务不能同时存在
    @Test
    void shouldRejectQueuedAndRunningTogether() {

        long mediaId = newMediaId();

        insertTask(mediaId, QUEUED);

        assertThrows(
                DuplicateKeyException.class,
                () -> insertTask(mediaId, RUNNING)
        );

        assertEquals(1, countActiveTasks(mediaId));
    }

    // 5. 不同媒体可以分别拥有活动任务
    @Test
    void shouldAllowActiveTasksForDifferentMedia() {

        long mediaId1 = newMediaId();
        long mediaId2 = newMediaId();

        assertEquals(1, insertTask(mediaId1, QUEUED));
        assertEquals(1, insertTask(mediaId2, QUEUED));

        assertEquals(1, countActiveTasks(mediaId1));
        assertEquals(1, countActiveTasks(mediaId2));
    }

    // 6. 排队任务可以更新为执行中
    @Test
    void shouldAllowQueuedToRunning() {

        long mediaId = newMediaId();

        insertTask(mediaId, QUEUED);

        assertEquals(
                1,
                updateStatus(mediaId, QUEUED, RUNNING)
        );

        assertEquals(1, countActiveTasks(mediaId));
    }

    // 7. 任务成功后允许创建新任务
    @Test
    void shouldAllowNewTaskAfterSuccess() {

        long mediaId = newMediaId();

        insertTask(mediaId, RUNNING);

        assertEquals(
                1,
                updateStatus(mediaId, RUNNING, SUCCEEDED)
        );

        assertEquals(0, countActiveTasks(mediaId));

        assertEquals(1, insertTask(mediaId, QUEUED));

        assertEquals(1, countActiveTasks(mediaId));
    }

    // 8. 已有活动任务时不能重试失败任务
    @Test
    void shouldRejectRetryWhenActiveTaskExists() {

        long mediaId = newMediaId();

        insertTask(mediaId, FAILED);
        insertTask(mediaId, QUEUED);

        assertThrows(
                DuplicateKeyException.class,
                () -> updateStatus(
                        mediaId, FAILED, QUEUED)
        );

        assertEquals(1, countActiveTasks(mediaId));
    }

    // 9. CHECK约束禁止非法状态
    @Test
    void shouldRejectInvalidStatus() {

        long mediaId = newMediaId();

        DataAccessException exception = assertThrows(
                DataAccessException.class,
                () -> insertTask(mediaId, 99)
        );
        assertCheckConstraintViolation(exception, "chk_task_status");
    }

    // 10. CHECK约束禁止非法执行阶段
    // CHECK约束禁止非法执行阶段
    @Test
    void shouldRejectInvalidStage() {

        long mediaId = newMediaId();

        insertTask(mediaId, QUEUED);

        DataAccessException exception = assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update("""
                    UPDATE analysis_task
                    SET stage = 99
                    WHERE media_id = ?
                    """, mediaId)
        );

        assertCheckConstraintViolation(
                exception,
                "chk_task_stage_v2"
        );
    }

    @Test
    void shouldAcceptOcrStage() {

        long mediaId = newMediaId();

        insertTask(mediaId, RUNNING);

        int affectedRows = jdbcTemplate.update("""
            UPDATE analysis_task
            SET stage = 5
            WHERE media_id = ?
            """, mediaId);

        assertEquals(1, affectedRows);

        Integer stage = jdbcTemplate.queryForObject("""
            SELECT stage
            FROM analysis_task
            WHERE media_id = ?
            """, Integer.class, mediaId);

        assertEquals(5, stage);
    }

    private static void assertCheckConstraintViolation(DataAccessException exception, String constraintName) {
        SQLException cause = assertInstanceOf(SQLException.class, exception.getMostSpecificCause());
        assertEquals("HY000", cause.getSQLState());
        assertEquals(MYSQL_CHECK_CONSTRAINT_VIOLATION, cause.getErrorCode());
        assertTrue(cause.getMessage().contains("'" + constraintName + "'"));
    }

    // 11. 验证生成列自动计算
    @Test
    void shouldAutomaticallyCalculateGeneratedColumn() {

        long mediaId = newMediaId();

        insertTask(mediaId, RUNNING);

        Long activeMediaId = jdbcTemplate.queryForObject("""
                SELECT active_media_id
                FROM analysis_task
                WHERE media_id = ?
                """,
                Long.class,
                mediaId
        );

        assertEquals(Long.valueOf(mediaId), activeMediaId);

        updateStatus(mediaId, RUNNING, SUCCEEDED);

        Long inactiveMediaId = jdbcTemplate.queryForObject("""
                SELECT active_media_id
                FROM analysis_task
                WHERE media_id = ?
                """,
                Long.class,
                mediaId
        );

        assertNull(inactiveMediaId);
    }
}
