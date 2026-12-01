package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.MediaService;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.support.MediaDeletionTransactionService;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class MediaDeletionRecoveryTest {

    @Autowired
    private MediaService mediaService;

    @Autowired
    private MediaDeletionTransactionService deletionService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private MediaMapper mediaMapper;

    @MockitoBean
    private ObjectStorageService objectStorageService;

    private static final Long USER_ID = 900000001L;

    private final List<Long> mediaIds = new ArrayList<>();

    @AfterEach
    void tearDown() {

        // 清除故障模拟
        reset(mediaMapper, objectStorageService);

        for (Long mediaId : mediaIds) {

            analysisTaskMapper.deleteByMediaId(mediaId);

            mediaMapper.deleteById(mediaId);
        }
    }

    private Media createMedia() {

        Media media = new Media();

        media.setUserId(USER_ID);
        media.setMediaName("test.mp4");
        media.setObjectKey(
                "test/" + UUID.randomUUID() + ".mp4");

        media.setFileSize(1024L);
        media.setContentType("video/mp4");
        media.setDurationMs(10000L);
        media.setStatus(1);

        mediaMapper.insert(media);

        mediaIds.add(media.getId());

        return media;
    }

    private AnalysisTask createHistoryTask(Media media) {

        AnalysisTask task = new AnalysisTask();

        task.setMediaId(media.getId());
        task.setUserId(media.getUserId());

        task.setStatus(2);
        task.setStage(4);

        task.setRetryCount(0);
        task.setRecoveryCount(0);
        task.setExecutionVersion(1);

        task.setTranscript("测试转录文本");
        task.setAsrModel("test-asr");
        task.setLlmModel("test-llm");

        analysisTaskMapper.insert(task);

        return task;
    }

    private void makeDeletionExpired(Long mediaId) throws SQLException {

        jdbcTemplate.update("""
                UPDATE media
                SET update_time = DATE_SUB(NOW(), INTERVAL 20 MINUTE)
                WHERE id = ?
                """, mediaId);
    }

    @Test
    void shouldRecoverAfterMinioDeletionFailure() throws SQLException {

        Media media = createMedia();

        AnalysisTask task = createHistoryTask(media);

        // 1. 模拟 MinIO 第一次删除失败，第二次成功
        doThrow(new RuntimeException("模拟MinIO连接异常"))
                .doNothing()
                .when(objectStorageService)
                .delete(media.getObjectKey());

        // 2. 用户发起删除
        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> mediaService.deleteById(media.getId())
            );

            assertEquals(
                    ErrorCode.STORAGE_ERROR,
                    exception.getErrorCode()
            );
        }

        // 3. 验证数据库状态
        Media actual = mediaMapper.selectById(media.getId());

        assertNotNull(actual);
        assertEquals(3, actual.getStatus());

        assertNotNull(
                analysisTaskMapper.selectById(task.getId())
        );

        // 4. 模拟超过补偿时间
        makeDeletionExpired(media.getId());

        // 5. 手动执行补偿
        mediaService.recoverDeletingMedia();

        // 6. 验证最终删除成功
        assertNull(mediaMapper.selectById(media.getId()));

        assertNull(
                analysisTaskMapper.selectById(task.getId())
        );

        // 7. 验证 MinIO 共被调用两次
        verify(objectStorageService, times(2))
                .delete(media.getObjectKey());
    }

    @Test
    void shouldRollbackDatabaseDeletionAndRecover() throws SQLException {

        Media media = createMedia();

        AnalysisTask task1 = createHistoryTask(media);
        AnalysisTask task2 = createHistoryTask(media);

        // 1. 模拟 MinIO 删除成功
        doNothing()
                .when(objectStorageService)
                .delete(media.getObjectKey());

        // 2. 模拟最后一步删除媒体记录失败
        doThrow(new DataAccessResourceFailureException(
                "模拟媒体记录删除异常"))
                .when(mediaMapper)
                .deleteById(media.getId());

        // 3. 用户发起删除
        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            assertThrows(
                    DataAccessResourceFailureException.class,
                    () -> mediaService.deleteById(media.getId())
            );
        }

        // 4. 验证媒体仍处于 DELETING
        Media actual = mediaMapper.selectById(media.getId());

        assertNotNull(actual);
        assertEquals(3, actual.getStatus());

        // 5. 验证历史分析任务已经回滚
        assertNotNull(
                analysisTaskMapper.selectById(task1.getId()));

        assertNotNull(
                analysisTaskMapper.selectById(task2.getId()));

        // 6. 恢复 Mapper 正常行为
        doCallRealMethod()
                .when(mediaMapper)
                .deleteById(media.getId());

        // 7. 模拟超过补偿时间
        makeDeletionExpired(media.getId());

        // 8. 执行补偿
        mediaService.recoverDeletingMedia();

        // 9. 验证最终一致性
        assertNull(mediaMapper.selectById(media.getId()));

        assertNull(
                analysisTaskMapper.selectById(task1.getId()));

        assertNull(
                analysisTaskMapper.selectById(task2.getId()));

        verify(objectStorageService, times(2))
                .delete(media.getObjectKey());
    }

}
