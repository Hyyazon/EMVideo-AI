package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.support.MediaDeletionTransactionService;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.mockito.MockedStatic;

import java.util.concurrent.*;

import static org.mockito.Mockito.mockStatic;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class MediaDeletionTest {

    @Autowired
    private AnalysisTaskService analysisTaskService;

    @Autowired
    private MediaDeletionTransactionService deletionService;

    @Autowired
    private MediaMapper mediaMapper;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    private static final Long USER_ID = 900000001L;

    private static final Long OTHER_USER_ID = 900000002L;

    private final List<Long> mediaIds = new ArrayList<>();

    @AfterEach
    void tearDown() {

        for (Long mediaId : mediaIds) {

            analysisTaskMapper.deleteByMediaId(mediaId);

            mediaMapper.deleteById(mediaId);
        }
    }

    private Media createMedia(int status) {

        Media media = new Media();

        media.setUserId(USER_ID);
        media.setMediaName("test.mp4");

        media.setObjectKey(
                "test/" + UUID.randomUUID() + ".mp4");

        media.setFileSize(1024L);
        media.setContentType("video/mp4");
        media.setDurationMs(10000L);
        media.setStatus(status);

        mediaMapper.insert(media);

        mediaIds.add(media.getId());

        return media;
    }

    private AnalysisTask createTask(
            Media media, int status) {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(media.getId());
        task.setUserId(media.getUserId());

        task.setStatus(status);
        task.setStage(status == 2 ? 4 : 0);

        task.setRetryCount(0);
        task.setRecoveryCount(0);
        task.setExecutionVersion(0);

        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        analysisTaskMapper.insert(task);

        return task;
    }

    @Test
    void shouldDeleteMediaWithoutTasks() {

        Media media = createMedia(1);

        Media prepared = deletionService.prepareDeletion(
                media.getId(), USER_ID);

        assertEquals(3, prepared.getStatus());

        assertEquals(3, mediaMapper
                .selectById(media.getId()).getStatus());

        // 模拟 MinIO 已成功删除
        deletionService.finalizeDeletion(
                media.getId(), media.getObjectKey());

        assertNull(mediaMapper.selectById(media.getId()));
    }


    @Test
    void shouldDeleteMediaAndHistoryTasks() {

        Media media = createMedia(1);

        AnalysisTask task1 = createTask(media, 2);
        AnalysisTask task2 = createTask(media, 3);
        AnalysisTask task3 = createTask(media, 2);

        deletionService.prepareDeletion(
                media.getId(), USER_ID);

        deletionService.finalizeDeletion(
                media.getId(), media.getObjectKey());

        assertNull(mediaMapper.selectById(media.getId()));

        assertNull(analysisTaskMapper.selectById(task1.getId()));
        assertNull(analysisTaskMapper.selectById(task2.getId()));
        assertNull(analysisTaskMapper.selectById(task3.getId()));
    }

    @Test
    void shouldRejectDeletionWhenTaskQueued() {

        Media media = createMedia(1);

        AnalysisTask task = createTask(media, 0);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> deletionService.prepareDeletion(
                        media.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.MEDIA_HAS_ACTIVE_TASK,
                exception.getErrorCode()
        );

        assertEquals(1, mediaMapper
                .selectById(media.getId()).getStatus());

        assertEquals(0, analysisTaskMapper
                .selectById(task.getId()).getStatus());
    }

    @Test
    void shouldRejectDeletionWhenTaskRunning() {

        Media media = createMedia(1);

        AnalysisTask task = createTask(media, 1);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> deletionService.prepareDeletion(
                        media.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.MEDIA_HAS_ACTIVE_TASK,
                exception.getErrorCode()
        );

        assertEquals(1, mediaMapper
                .selectById(media.getId()).getStatus());

        assertEquals(1, analysisTaskMapper
                .selectById(task.getId()).getStatus());
    }

    @Test
    void shouldRejectDeletingOtherUsersMedia() {

        Media media = createMedia(1);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> deletionService.prepareDeletion(
                        media.getId(), OTHER_USER_ID)
        );

        assertEquals(
                ErrorCode.RESOURCE_NOT_FOUND,
                exception.getErrorCode()
        );

        assertEquals(1, mediaMapper
                .selectById(media.getId()).getStatus());
    }

    @Test
    void shouldFinalizeDeletionIdempotently() {

        Media media = createMedia(1);

        deletionService.prepareDeletion(
                media.getId(), USER_ID);

        deletionService.finalizeDeletion(
                media.getId(), media.getObjectKey());

        assertDoesNotThrow(() ->
                deletionService.finalizeDeletion(
                        media.getId(), media.getObjectKey())
        );

        assertNull(mediaMapper.selectById(media.getId()));
    }

    @Test
    void shouldRejectMismatchedObjectKey() {

        Media media = createMedia(1);

        AnalysisTask task = createTask(media, 2);

        deletionService.prepareDeletion(
                media.getId(), USER_ID);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> deletionService.finalizeDeletion(
                        media.getId(), "wrong-object-key")
        );

        assertEquals(
                ErrorCode.INTERNAL_SERVER_ERROR,
                exception.getErrorCode()
        );

        assertEquals(3, mediaMapper
                .selectById(media.getId()).getStatus());

        assertNotNull(
                analysisTaskMapper.selectById(task.getId()));
    }

    @Test
    void shouldRejectSubmitWhenMediaDeleting() {

        Media media = createMedia(1);

        // 申请删除资格
        deletionService.prepareDeletion(
                media.getId(), USER_ID);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.submitTask(
                            media.getId())
            );

            assertEquals(
                    ErrorCode.MEDIA_NOT_AVAILABLE,
                    exception.getErrorCode()
            );
        }

        assertEquals(3, mediaMapper
                .selectById(media.getId()).getStatus());

        assertNull(
                analysisTaskMapper.selectActiveTask(media.getId())
        );
    }

    @Test
    void shouldRejectRetryWhenMediaDeleting() {

        Media media = createMedia(1);

        AnalysisTask task = createTask(media, 3);

        deletionService.prepareDeletion(
                media.getId(), USER_ID);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.retryTask(
                            task.getId())
            );

            assertEquals(
                    ErrorCode.MEDIA_NOT_AVAILABLE,
                    exception.getErrorCode()
            );
        }

        AnalysisTask actual =
                analysisTaskMapper.selectById(task.getId());

        assertEquals(3, actual.getStatus());
        assertEquals(0, actual.getRetryCount());
    }

    @Test
    void shouldPreventConcurrentSubmitAndDeletion()
            throws Exception {

        Media media = createMedia(1);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CyclicBarrier barrier = new CyclicBarrier(2);

        try {

            // 线程一：提交分析任务
            Future<Boolean> submitFuture =
                    executor.submit(() -> {

                        try (MockedStatic<SecurityUtils> mocked =
                                     mockStatic(SecurityUtils.class)) {

                            mocked.when(SecurityUtils::getCurrentUserId)
                                    .thenReturn(USER_ID);

                            barrier.await(10, TimeUnit.SECONDS);

                            try {

                                analysisTaskService.submitTask(
                                        media.getId());

                                return true;

                            } catch (BusinessException e) {

                                assertEquals(
                                        ErrorCode.MEDIA_NOT_AVAILABLE,
                                        e.getErrorCode()
                                );

                                return false;
                            }
                        }
                    });

            // 线程二：申请删除资格
            Future<Boolean> deleteFuture =
                    executor.submit(() -> {

                        barrier.await(10, TimeUnit.SECONDS);

                        try {

                            deletionService.prepareDeletion(
                                    media.getId(), USER_ID);

                            return true;

                        } catch (BusinessException e) {

                            assertEquals(
                                    ErrorCode.MEDIA_HAS_ACTIVE_TASK,
                                    e.getErrorCode()
                            );

                            return false;
                        }
                    });

            boolean submitSuccess =
                    submitFuture.get(30, TimeUnit.SECONDS);

            boolean deleteSuccess =
                    deleteFuture.get(30, TimeUnit.SECONDS);

            // 必须恰好有一个成功
            assertTrue(submitSuccess ^ deleteSuccess);

            Media actual =
                    mediaMapper.selectById(media.getId());

            AnalysisTask activeTask =
                    analysisTaskMapper.selectActiveTask(
                            media.getId());

            if (submitSuccess) {

                assertEquals(1, actual.getStatus());
                assertNotNull(activeTask);
                assertEquals(0, activeTask.getStatus());

            } else {

                assertEquals(3, actual.getStatus());
                assertNull(activeTask);
            }

        } finally {

            executor.shutdownNow();

            assertTrue(executor.awaitTermination(
                    10, TimeUnit.SECONDS));
        }
    }

    @Test
    void shouldPreventConcurrentRetryAndDeletion()
            throws Exception {

        Media media = createMedia(1);

        AnalysisTask task = createTask(media, 3);

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        CyclicBarrier barrier = new CyclicBarrier(2);

        try {

            // 线程一：主动重试
            Future<Boolean> retryFuture =
                    executor.submit(() -> {

                        try (MockedStatic<SecurityUtils> mocked =
                                     mockStatic(SecurityUtils.class)) {

                            mocked.when(SecurityUtils::getCurrentUserId)
                                    .thenReturn(USER_ID);

                            barrier.await(10, TimeUnit.SECONDS);

                            try {

                                analysisTaskService.retryTask(
                                        task.getId());

                                return true;

                            } catch (BusinessException e) {

                                assertEquals(
                                        ErrorCode.MEDIA_NOT_AVAILABLE,
                                        e.getErrorCode()
                                );

                                return false;
                            }
                        }
                    });

            // 线程二：申请删除资格
            Future<Boolean> deleteFuture =
                    executor.submit(() -> {

                        barrier.await(10, TimeUnit.SECONDS);

                        try {

                            deletionService.prepareDeletion(
                                    media.getId(), USER_ID);

                            return true;

                        } catch (BusinessException e) {

                            assertEquals(
                                    ErrorCode.MEDIA_HAS_ACTIVE_TASK,
                                    e.getErrorCode()
                            );

                            return false;
                        }
                    });

            boolean retrySuccess =
                    retryFuture.get(30, TimeUnit.SECONDS);

            boolean deleteSuccess =
                    deleteFuture.get(30, TimeUnit.SECONDS);

            assertTrue(retrySuccess ^ deleteSuccess);

            Media actualMedia =
                    mediaMapper.selectById(media.getId());

            AnalysisTask actualTask =
                    analysisTaskMapper.selectById(task.getId());

            if (retrySuccess) {

                assertEquals(1, actualMedia.getStatus());
                assertEquals(0, actualTask.getStatus());
                assertEquals(1, actualTask.getRetryCount());

            } else {

                assertEquals(3, actualMedia.getStatus());
                assertEquals(3, actualTask.getStatus());
                assertEquals(0, actualTask.getRetryCount());

                assertNull(
                        analysisTaskMapper.selectActiveTask(
                                media.getId())
                );
            }

        } finally {

            executor.shutdownNow();

            assertTrue(executor.awaitTermination(
                    10, TimeUnit.SECONDS));
        }
    }

}
