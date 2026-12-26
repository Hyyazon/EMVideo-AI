
package com.hyya.emvideoai;

// 以下项目内部类的 import 根据实际包名补充

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.AnalysisTaskStage;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.scheduling.enabled=false")
class AnalysisTaskServiceTest {

    @Autowired
    private AnalysisTaskService analysisTaskService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private MediaMapper mediaMapper;

    @Autowired
    private AnalysisTaskOutboxMapper outboxMapper;

    @Autowired
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    private static final Long USER_ID = 1L;

    // 记录本轮创建的测试媒体，方便清理
    private final List<Long> testMediaIds = new ArrayList<>();

    /**
     * 创建测试媒体
     */
    private Long createTestMedia(Long userId, int status) {

        Media media = new Media();

        media.setUserId(userId);
        media.setMediaName("concurrency-test.mp4");
        media.setObjectKey(
                "test/" + UUID.randomUUID() + ".mp4");
        media.setFileSize(1024L);
        media.setContentType("video/mp4");
        media.setDurationMs(10000L);

        media.setStatus(status);

        assertEquals(1, mediaMapper.insert(media));
        assertNotNull(media.getId());

        testMediaIds.add(media.getId());

        return media.getId();
    }

    /**
     * 模拟指定用户提交任务
     */
    private Long submitAsUser(
            Long userId, Long mediaId) {

        try (MockedStatic<SecurityUtils> mocked =
                     Mockito.mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(userId);

            return analysisTaskService.submitTask(mediaId);
        }
    }

    /**
     * 查询媒体对应的全部任务数量
     */
    private long countTasks(Long mediaId) {

        return analysisTaskMapper.selectCount(
                new LambdaQueryWrapper<AnalysisTask>()
                        .eq(AnalysisTask::getMediaId, mediaId)
        );
    }

    /**
     * 清理本轮测试数据
     */
    @AfterEach
    void cleanUp() {

        for (Long mediaId : testMediaIds) {

            analysisTaskMapper.delete(
                    new LambdaQueryWrapper<AnalysisTask>()
                            .eq(AnalysisTask::getMediaId, mediaId)
            );

            mediaMapper.deleteById(mediaId);
        }

        testMediaIds.clear();
    }

    /**
     * 1. 首次提交任务
     */
    @Test
    void shouldCreateTask() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        Long taskId = submitAsUser(USER_ID, mediaId);

        assertNotNull(taskId);

        AnalysisTask task =
                analysisTaskMapper.selectById(taskId);

        assertNotNull(task);
        assertEquals(mediaId, task.getMediaId());
        assertEquals(USER_ID, task.getUserId());

        assertEquals(
                AnalysisTaskStatus.QUEUED.getCode(),
                task.getStatus()
        );

        assertEquals(
                AnalysisTaskStage.PENDING.getCode(),
                task.getStage()
        );

        assertEquals(0, task.getRetryCount());
        assertEquals(0, task.getExecutionVersion());
        assertEquals(1L, countTasks(mediaId));
    }

    /**
     * 2. 重复提交返回相同任务ID
     */
    @Test
    void shouldReturnExistingTask() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        Long taskId1 = submitAsUser(USER_ID, mediaId);
        Long taskId2 = submitAsUser(USER_ID, mediaId);

        assertEquals(taskId1, taskId2);

        assertEquals(1L, countTasks(mediaId));
    }

    /**
     * 3. 十个线程同时提交同一视频
     */
    @Test
    void shouldCreateOnlyOneTaskUnderConcurrency()
            throws Exception {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CountDownLatch readyLatch =
                new CountDownLatch(threadCount);

        CountDownLatch startLatch =
                new CountDownLatch(1);

        List<Future<Long>> futures = new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                Future<Long> future = executor.submit(() -> {

                    readyLatch.countDown();

                    if (!startLatch.await(
                            10, TimeUnit.SECONDS)) {

                        throw new IllegalStateException(
                                "等待开始信号超时");
                    }

                    return submitAsUser(USER_ID, mediaId);
                });

                futures.add(future);
            }

            // 等待所有线程准备完成
            assertTrue(
                    readyLatch.await(10, TimeUnit.SECONDS)
            );

            // 统一开始
            startLatch.countDown();

            Set<Long> taskIds = new HashSet<>();

            for (Future<Long> future : futures) {

                Long taskId =
                        future.get(30, TimeUnit.SECONDS);

                assertNotNull(taskId);

                taskIds.add(taskId);

                System.out.println(
                        "并发提交返回任务ID：" + taskId);
            }

            // 所有线程返回同一个任务ID
            assertEquals(1, taskIds.size());

            // 数据库只能存在一条任务记录
            assertEquals(1L, countTasks(mediaId));

            System.out.println("并发测试通过");

        } finally {

            startLatch.countDown();

            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            60, TimeUnit.SECONDS),
                    "测试线程未正常结束"
            );
        }
    }

    /**
     * 4. 不同视频可以分别提交任务
     */
    @Test
    void shouldSubmitDifferentMediaConcurrently()
            throws Exception {

        Long mediaId1 = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        Long mediaId2 = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CountDownLatch startLatch =
                new CountDownLatch(1);

        try {

            Future<Long> future1 = executor.submit(() -> {

                startLatch.await();

                return submitAsUser(USER_ID, mediaId1);
            });

            Future<Long> future2 = executor.submit(() -> {

                startLatch.await();

                return submitAsUser(USER_ID, mediaId2);
            });

            startLatch.countDown();

            Long taskId1 =
                    future1.get(30, TimeUnit.SECONDS);

            Long taskId2 =
                    future2.get(30, TimeUnit.SECONDS);

            assertNotNull(taskId1);
            assertNotNull(taskId2);

            assertNotEquals(taskId1, taskId2);

            assertEquals(1L, countTasks(mediaId1));
            assertEquals(1L, countTasks(mediaId2));

        } finally {

            startLatch.countDown();
            executor.shutdownNow();

            assertTrue(
                    executor.awaitTermination(
                            60, TimeUnit.SECONDS)
            );
        }
    }

    /**
     * 5. 不允许提交其他用户的视频
     */
    @Test
    void shouldRejectOtherUsersMedia() {

        Long mediaId = createTestMedia(
                2L,
                MediaStatus.AVAILABLE.getCode()
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> submitAsUser(USER_ID, mediaId)
        );

        assertEquals(
                ErrorCode.RESOURCE_NOT_FOUND,
                exception.getErrorCode()
        );

        assertEquals(0L, countTasks(mediaId));
    }

    /**
     * 6. 不允许提交不可用的视频
     */
    @Test
    void shouldRejectUnavailableMedia() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.FAILED.getCode()
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> submitAsUser(USER_ID, mediaId)
        );

        assertEquals(
                ErrorCode.MEDIA_NOT_AVAILABLE,
                exception.getErrorCode()
        );

        assertEquals(0L, countTasks(mediaId));
    }

    private List<AnalysisTaskOutbox> findOutboxEvents(Long taskId) {

        return outboxMapper.selectList(
                new LambdaQueryWrapper<AnalysisTaskOutbox>()
                        .eq(AnalysisTaskOutbox::getTaskId, taskId)
        );
    }

    @Test
    void shouldCreateOutboxEventWhenSubmitTask() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        Long taskId = submitAsUser(USER_ID, mediaId);

        List<AnalysisTaskOutbox> events = findOutboxEvents(taskId);

        assertEquals(1, events.size());

        AnalysisTaskOutbox event = events.get(0);

        assertEquals(taskId, event.getTaskId());
        assertEquals(0, event.getExpectedExecutionVersion());
        assertEquals(0, event.getStatus());
        assertEquals(0, event.getSendAttemptCount());

        assertNotNull(event.getNextSendTime());

        assertNull(event.getSendToken());
        assertNull(event.getLeaseExpireTime());
        assertNull(event.getSendTime());
    }

    @Test
    void shouldNotCreateDuplicateOutboxEvent() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        Long taskId1 = submitAsUser(USER_ID, mediaId);
        Long taskId2 = submitAsUser(USER_ID, mediaId);

        assertEquals(taskId1, taskId2);

        assertEquals(1, findOutboxEvents(taskId1).size());
    }

    @Test
    void shouldRollbackTaskStagesAndOutboxTogether() {

        Long mediaId = createTestMedia(
                USER_ID,
                MediaStatus.AVAILABLE.getCode()
        );

        TransactionTemplate transactionTemplate =
                new TransactionTemplate(transactionManager);

        Long taskId = transactionTemplate.execute(status -> {

            Long id = submitAsUser(USER_ID, mediaId);

            // 确认事务内部已经写入主任务
            assertNotNull(analysisTaskMapper.selectById(id));

            // 确认三个阶段已经创建
            assertEquals(3L,
                    analysisTaskStageMapper.selectCount(
                            new LambdaQueryWrapper<AnalysisTaskStageRecord>()
                                    .eq(AnalysisTaskStageRecord::getTaskId, id)
                    )
            );

            // 确认 Outbox 消息已经创建
            assertEquals(1, findOutboxEvents(id).size());

            // 强制回滚当前事务
            status.setRollbackOnly();

            return id;
        });

        assertNotNull(taskId);

        // 主任务已经回滚
        assertNull(analysisTaskMapper.selectById(taskId));

        // 阶段记录已经回滚
        assertEquals(0L,
                analysisTaskStageMapper.selectCount(
                        new LambdaQueryWrapper<AnalysisTaskStageRecord>()
                                .eq(AnalysisTaskStageRecord::getTaskId, taskId)
                )
        );

        // Outbox 消息已经回滚
        assertTrue(findOutboxEvents(taskId).isEmpty());
    }

}
