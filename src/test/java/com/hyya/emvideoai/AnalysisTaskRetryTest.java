package com.hyya.emvideoai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskOutbox;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskOutboxMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockStatic;

@SpringBootTest(properties = "app.scheduling.enabled=false")
class AnalysisTaskRetryTest {

    @Autowired
    private AnalysisTaskService analysisTaskService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private MediaMapper mediaMapper;

    @Autowired
    private AnalysisTaskOutboxMapper outboxMapper;

    private static final Long USER_ID = 900000001L;
    private static final Long OTHER_USER_ID = 900000002L;

    private final List<Long> taskIds = new ArrayList<>();
    private final List<Long> mediaIds = new ArrayList<>();

    @AfterEach
    void tearDown() {

        for (Long taskId : taskIds) {
            analysisTaskMapper.deleteById(taskId);
        }

        for (Long mediaId : mediaIds) {
            mediaMapper.deleteById(mediaId);
        }
    }

    private Media createMedia(Long userId) {

        Media media = new Media();

        media.setUserId(userId);
        media.setMediaName("test.mp4");
        media.setObjectKey("test/" + UUID.randomUUID() + ".mp4");
        media.setFileSize(1024L);
        media.setContentType("video/mp4");
        media.setDurationMs(10000L);
        media.setStatus(1);

        mediaMapper.insert(media);

        mediaIds.add(media.getId());

        return media;
    }

    private AnalysisTask createTask(
            Media media,
            int status,
            int retryCount) {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(media.getId());
        task.setUserId(media.getUserId());

        task.setStatus(status);
        task.setStage(status == 2 ? 4 : 3);

        task.setRetryCount(retryCount);
        task.setRecoveryCount(0);
        task.setExecutionVersion(1);

        task.setTranscript("测试转录文本");

        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        task.setStartTime(
                LocalDateTime.now().minusMinutes(1));

        if (status == 2 || status == 3) {
            task.setFinishTime(LocalDateTime.now());
        }

        analysisTaskMapper.insert(task);

        taskIds.add(task.getId());

        return task;
    }

    @Test
    void shouldRetryFailedTask() {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 3, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            analysisTaskService.retryTask(task.getId());
        }

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(0, actual.getStatus());
        assertEquals(0, actual.getStage());

        assertEquals(1, actual.getRetryCount());
        assertEquals(0, actual.getRecoveryCount());

        assertEquals(1, actual.getExecutionVersion());

        assertEquals("测试转录文本", actual.getTranscript());

        assertNull(actual.getStartTime());
        assertNull(actual.getFinishTime());
        assertNull(actual.getErrorCode());
        assertNull(actual.getErrorMessage());
        assertNull(actual.getResultJson());

        List<AnalysisTaskOutbox> events =
                outboxMapper.selectList(
                        new LambdaQueryWrapper<AnalysisTaskOutbox>()
                                .eq(AnalysisTaskOutbox::getTaskId,
                                        task.getId())
                );

        assertEquals(1, events.size());

        AnalysisTaskOutbox event = events.get(0);

        assertEquals(task.getId(), event.getTaskId());
        assertEquals(task.getExecutionVersion(),
                event.getExpectedExecutionVersion());

        assertEquals(0, event.getStatus());
        assertEquals(0, event.getSendAttemptCount());

        assertNotNull(event.getNextSendTime());

    }

    @Test
    void shouldRejectRetryOtherUsersTask() {

        Media media = createMedia(OTHER_USER_ID);

        AnalysisTask task = createTask(media, 3, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(task.getId())
            );

            assertEquals(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    exception.getErrorCode()
            );
        }

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(3, actual.getStatus());
        assertEquals(0, actual.getRetryCount());
    }

    @Test
    void shouldRejectRetrySucceededTask() {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 2, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(task.getId())
            );

            assertEquals(
                    ErrorCode.TASK_NOT_RETRYABLE,
                    exception.getErrorCode()
            );
        }

        assertEquals(2, analysisTaskMapper
                .selectById(task.getId()).getStatus());
    }

    @Test
    void shouldRejectRetryWhenLimitReached() {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 3, 2);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(task.getId())
            );

            assertEquals(
                    ErrorCode.TASK_RETRY_LIMIT_EXCEEDED,
                    exception.getErrorCode()
            );
        }

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(3, actual.getStatus());
        assertEquals(2, actual.getRetryCount());
    }

    @Test
    void shouldRejectRetryWhenActiveTaskExists() {

        Media media = createMedia(USER_ID);

        // 历史失败任务
        AnalysisTask failedTask = createTask(media, 3, 0);

        // 新创建的活动任务
        AnalysisTask activeTask = createTask(media, 0, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(
                            failedTask.getId())
            );

            assertEquals(
                    ErrorCode.ACTIVE_TASK_EXISTS,
                    exception.getErrorCode()
            );
        }

        assertEquals(3, analysisTaskMapper
                .selectById(failedTask.getId()).getStatus());

        assertEquals(0, analysisTaskMapper
                .selectById(activeTask.getId()).getStatus());
    }

    @Test
    void shouldRejectRetryWhenMediaUnavailable() {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 3, 0);

        // 模拟媒体资源进入删除中状态
        media.setStatus(3);
        mediaMapper.updateById(media);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(task.getId())
            );

            assertEquals(
                    ErrorCode.MEDIA_NOT_AVAILABLE,
                    exception.getErrorCode()
            );
        }

        assertEquals(3, analysisTaskMapper
                .selectById(task.getId()).getStatus());
    }

    @Test
    void shouldAllowOnlyOneConcurrentRetry() throws Exception {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 3, 0);

        int threadCount = 10;

        ExecutorService executor =
                Executors.newFixedThreadPool(threadCount);

        CyclicBarrier barrier =
                new CyclicBarrier(threadCount);

        List<Future<Boolean>> futures = new ArrayList<>();

        try {

            for (int i = 0; i < threadCount; i++) {

                futures.add(executor.submit(() -> {

                    try (MockedStatic<SecurityUtils> mocked =
                                 mockStatic(SecurityUtils.class)) {

                        mocked.when(SecurityUtils::getCurrentUserId)
                                .thenReturn(USER_ID);

                        // 等待所有线程到达，再同时发起请求
                        barrier.await(10, TimeUnit.SECONDS);

                        try {

                            analysisTaskService.retryTask(task.getId());

                            return true;

                        } catch (BusinessException e) {

                            assertTrue(
                                    e.getErrorCode() ==
                                            ErrorCode.TASK_NOT_RETRYABLE
                                            || e.getErrorCode() ==
                                            ErrorCode.TASK_STATE_CONFLICT
                                            || e.getErrorCode() ==
                                            ErrorCode.ACTIVE_TASK_EXISTS
                            );

                            return false;
                        }
                    }
                }));
            }

            int successCount = 0;

            for (Future<Boolean> future : futures) {

                if (future.get(30, TimeUnit.SECONDS)) {
                    successCount++;
                }
            }

            assertEquals(1, successCount);

            AnalysisTask actual =
                    analysisTaskMapper.selectById(task.getId());

            assertEquals(0, actual.getStatus());
            assertEquals(1, actual.getRetryCount());
            assertEquals(1, actual.getExecutionVersion());
            assertEquals(0, actual.getRecoveryCount());

        } finally {

            executor.shutdownNow();
            assertTrue(executor.awaitTermination(
                    10, TimeUnit.SECONDS));
        }
    }

    @Test
    void shouldRejectStaleWorkerUpdates() {

        Media media = createMedia(USER_ID);

        AnalysisTask task = createTask(media, 1, 0);

        // 模拟任务已经被新 Worker 抢占
        task.setExecutionVersion(2);

        analysisTaskMapper.updateById(task);

        int oldVersion = 1;

        // 1. 旧 Worker 尝试修改执行阶段
        assertEquals(0,
                analysisTaskMapper.updateStage(
                        task.getId(),
                        oldVersion,
                        1
                ));

        // 2. 旧 Worker 尝试覆盖 Checkpoint
        assertEquals(0,
                analysisTaskMapper.saveTranscript(
                        task.getId(),
                        oldVersion,
                        "旧Worker的转录结果"
                ));

        // 3. 旧 Worker 尝试标记失败
        assertEquals(0,
                analysisTaskMapper.markFailed(
                        task.getId(),
                        oldVersion,
                        ErrorCode.INTERNAL_SERVER_ERROR.getCode(),
                        "旧Worker执行失败"
                ));

        // 4. 旧 Worker 尝试标记成功
        assertEquals(0,
                analysisTaskMapper.markSucceeded(
                        task.getId(),
                        oldVersion,
                        "{\"summary\":\"旧Worker的分析结果\"}"
                ));

        // 5. 验证数据库没有被旧 Worker 修改
        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(1, actual.getStatus());
        assertEquals(3, actual.getStage());
        assertEquals(2, actual.getExecutionVersion());

        assertEquals("测试转录文本",
                actual.getTranscript());

        assertNull(actual.getResultJson());
        assertNull(actual.getErrorCode());

        // 6. 新 Worker 可以正常更新
        assertEquals(1,
                analysisTaskMapper.markSucceeded(
                        task.getId(),
                        2,
                        "{\"summary\":\"新Worker的分析结果\"}"
                ));

        AnalysisTask finished =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(2, finished.getStatus());
        assertEquals(4, finished.getStage());
        assertEquals(2, finished.getExecutionVersion());
    }


}