package com.hyya.emvideoai;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.config.MybatisPlusConfig;
import com.hyya.emvideoai.config.SchedulingConfig;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.AnalysisTaskPageQueryDTO;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.domain.vo.AnalysisTaskListVO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskVO;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.scheduler.AnalysisTaskRecoveryRunner;
import com.hyya.emvideoai.service.AnalysisTaskService;
import com.hyya.emvideoai.service.impl.AnalysisTaskServiceImpl;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import com.hyya.emvideoai.utils.SecurityUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.mybatis.spring.annotation.MapperScan;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.hyya.emvideoai.support.AnalysisTaskOutboxService;

@SpringBootTest(
        classes = AnalysisTaskQueryTest.QueryTestConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "app.scheduling.enabled=false"
)
@ActiveProfiles("test")
class AnalysisTaskQueryTest {

    @TestComponent
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @MapperScan(basePackageClasses = AnalysisTaskMapper.class)
    @Import({
            AnalysisTaskServiceImpl.class,
            MybatisPlusConfig.class,
            SiliconFlowProperties.class,
            SchedulingConfig.class,
            AnalysisTaskOutboxService.class
    })
    static class QueryTestConfiguration {

        @Bean
        TranscriptArtifactReader transcriptArtifactReader() {

            return Mockito.mock(TranscriptArtifactReader.class);
        }

    }

    @Autowired
    private AnalysisTaskService analysisTaskService;

    @Autowired
    private AnalysisTaskMapper analysisTaskMapper;

    @Autowired
    private MediaMapper mediaMapper;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Autowired
    private TranscriptArtifactReader transcriptArtifactReader;

    @BeforeEach
    void resetTranscriptReader() {

        reset(transcriptArtifactReader);
    }

    private static final Long USER_ID = 900000001L;

    private static final Long OTHER_USER_ID = 900000002L;

    private final List<Long> mediaIds = new ArrayList<>();

    @DynamicPropertySource
    static void configureIsolatedDatabase(DynamicPropertyRegistry registry) {
        AnalysisTaskTestDatabase.configure(registry);
    }

    @Test
    void shouldDisableSchedulingAndStartupRecovery() {
        assertTrue(context.getBeansOfType(ScheduledAnnotationBeanPostProcessor.class).isEmpty());
        assertTrue(context.getBeansOfType(AnalysisTaskRecoveryRunner.class).isEmpty());
    }

    @Test
    void shouldInitializeEveryDatabaseConnectionInUtc() throws SQLException {
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            assertNotEquals(assertUtcSession(first), assertUtcSession(second));
        }
    }

    private long assertUtcSession(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery("""
                SELECT CONNECTION_ID(), @@session.time_zone, NOW(6), UTC_TIMESTAMP(6), CURRENT_TIMESTAMP(6),
                       CAST('2026-12-03 11:05:38.123456' AS DATETIME(6))
                """)) {
            assertTrue(row.next());
            assertEquals("+00:00", row.getString(2));
            LocalDateTime utc = row.getObject(4, LocalDateTime.class);
            assertEquals(utc, row.getObject(3, LocalDateTime.class));
            assertEquals(utc, row.getObject(5, LocalDateTime.class));
            assertEquals(LocalDateTime.of(2026, 12, 3, 11, 5, 38, 123_456_000),
                    row.getObject(6, LocalDateTime.class));
            return row.getLong(1);
        }
    }

    @AfterEach
    void tearDown() {

        for (Long mediaId : mediaIds) {
            analysisTaskMapper.deleteByMediaId(mediaId);
            mediaMapper.deleteById(mediaId);
        }
    }

    private Media createMedia(Long userId, int status) {

        Media media = new Media();

        media.setUserId(userId);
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

    private AnalysisTask createTask(Media media, int status) {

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

        if (status == 2) {

            task.setTranscript("Redis缓存测试文本");

            task.setResultJson("""
                    {
                        "summary": "Redis视频总结",
                        "keywords": ["Redis", "缓存"],
                        "keyPoints": ["缓存的应用"]
                    }
                    """);
        }

        analysisTaskMapper.insert(task);

        return task;
    }

    @Test
    void shouldReturnStructuredResult() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(media, 2);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            AnalysisTaskVO vo =
                    analysisTaskService.getTaskDetail(task.getId());

            assertEquals(task.getId(), vo.getId());
            assertEquals(media.getId(), vo.getMediaId());
            assertEquals(2, vo.getStatus());

            assertNotNull(vo.getResult());

            assertEquals(
                    "Redis视频总结",
                    vo.getResult().summary());

            assertEquals(
                    List.of("Redis", "缓存"),
                    vo.getResult().keywords());

            assertFalse(vo.getRetryable());
        }
    }

    @Test
    void shouldReturnNullResultForQueuedTask() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(media, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            AnalysisTaskVO vo =
                    analysisTaskService.getTaskDetail(task.getId());

            assertEquals(0, vo.getStatus());
            assertNull(vo.getResult());
            assertFalse(vo.getRetryable());
        }
    }

    @Test
    void shouldRejectOtherUsersTask() {

        Media media = createMedia(OTHER_USER_ID, 1);

        AnalysisTask task = createTask(media, 2);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.getTaskDetail(
                            task.getId())
            );

            assertEquals(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    exception.getErrorCode());
        }
    }

    @Test
    void shouldHideTaskWhenMediaDeleting() {

        Media media = createMedia(USER_ID, 3);

        AnalysisTask task = createTask(media, 2);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.getTaskDetail(
                            task.getId())
            );

            assertEquals(
                    ErrorCode.RESOURCE_NOT_FOUND,
                    exception.getErrorCode());
        }
    }

    @Test
    void shouldRejectMissingSuccessfulResult() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(media, 2);

        analysisTaskMapper.update(
                null,
                new LambdaUpdateWrapper<AnalysisTask>()
                        .eq(AnalysisTask::getId, task.getId())
                        .set(AnalysisTask::getResultJson, null)
        );

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> analysisTaskService.getTaskDetail(
                            task.getId())
            );

            assertEquals(
                    ErrorCode.INTERNAL_SERVER_ERROR,
                    exception.getErrorCode());
        }

        // 查询异常不应该改变任务状态
        assertEquals(2, analysisTaskMapper
                .selectById(task.getId()).getStatus());
    }

    @Test
    void shouldRejectIncompleteStoredResult() {
        Media media = createMedia(USER_ID, 1);
        AnalysisTask task = createTask(media, 2);
        analysisTaskMapper.update(null, new LambdaUpdateWrapper<AnalysisTask>()
                .eq(AnalysisTask::getId, task.getId())
                .set(AnalysisTask::getResultJson, "{}"));

        try (MockedStatic<SecurityUtils> mocked = mockStatic(SecurityUtils.class)) {
            mocked.when(SecurityUtils::getCurrentUserId).thenReturn(USER_ID);

            BusinessException exception = assertThrows(BusinessException.class,
                    () -> analysisTaskService.getTaskDetail(task.getId()));
            assertEquals(ErrorCode.INTERNAL_SERVER_ERROR, exception.getErrorCode());
        }

        assertEquals(2, analysisTaskMapper.selectById(task.getId()).getStatus());
    }

    @Test
    void shouldAllowRetryForFailedTask() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(media, 3);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            AnalysisTaskVO vo =
                    analysisTaskService.getTaskDetail(task.getId());

            assertTrue(vo.getRetryable());
        }
    }

    @Test
    void shouldRejectRetryAtLimit() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(media, 3);

        task.setRetryCount(2);
        analysisTaskMapper.updateById(task);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            AnalysisTaskVO vo =
                    analysisTaskService.getTaskDetail(task.getId());

            assertFalse(vo.getRetryable());
        }
    }

    @Test
    void shouldRejectRetryWhenActiveTaskExists() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask failedTask = createTask(media, 3);

        createTask(media, 0);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            AnalysisTaskVO vo =
                    analysisTaskService.getTaskDetail(
                            failedTask.getId());

            assertFalse(vo.getRetryable());
        }
    }

    @Test
    void shouldOnlyReturnOwnedVisibleTasks() {

        Media ownMedia = createMedia(USER_ID, 1);

        Media otherMedia = createMedia(OTHER_USER_ID, 1);

        Media deletingMedia = createMedia(USER_ID, 3);

        createTask(ownMedia, 2);
        createTask(otherMedia, 2);
        createTask(deletingMedia, 2);

        AnalysisTaskPageQueryDTO query =
                new AnalysisTaskPageQueryDTO();

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            PageResult<AnalysisTaskListVO> result =
                    analysisTaskService.pageQuery(query);

            assertEquals(1L, result.getTotal());
        }
    }

    @Test
    void shouldFilterByMediaIdAndStatus() {

        Media media1 = createMedia(USER_ID, 1);

        Media media2 = createMedia(USER_ID, 1);

        createTask(media1, 2);
        createTask(media1, 3);
        createTask(media2, 2);

        AnalysisTaskPageQueryDTO query =
                new AnalysisTaskPageQueryDTO();

        query.setMediaId(media1.getId());
        query.setStatus(2);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            PageResult<AnalysisTaskListVO> result =
                    analysisTaskService.pageQuery(query);

            assertEquals(1L, result.getTotal());
        }
    }

    @Test
    void shouldUseDefaultPaginationWhenNull() {

        AnalysisTaskPageQueryDTO query =
                new AnalysisTaskPageQueryDTO();

        query.setPage(null);
        query.setPageSize(null);

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(USER_ID);

            assertDoesNotThrow(() ->
                    analysisTaskService.pageQuery(query));
        }
    }

    @Test
    void shouldOrderHistoryByCreationTimeThenIdAcrossPages() {
        Media media = createMedia(USER_ID, 1);
        AnalysisTask first = createTask(media, 2);
        AnalysisTask second = createTask(media, 2);
        AnalysisTask third = createTask(media, 2);
        LocalDateTime latest = LocalDateTime.of(2026, 1, 2, 12, 0);
        analysisTaskMapper.update(null, new LambdaUpdateWrapper<AnalysisTask>()
                .in(AnalysisTask::getId, first.getId(), second.getId())
                .set(AnalysisTask::getCreateTime, latest));
        analysisTaskMapper.update(null, new LambdaUpdateWrapper<AnalysisTask>()
                .eq(AnalysisTask::getId, third.getId())
                .set(AnalysisTask::getCreateTime, latest.minusDays(1)));

        AnalysisTaskPageQueryDTO query = new AnalysisTaskPageQueryDTO();
        query.setMediaId(media.getId());
        query.setPage(1);
        query.setPageSize(2);

        try (MockedStatic<SecurityUtils> mocked = mockStatic(SecurityUtils.class)) {
            mocked.when(SecurityUtils::getCurrentUserId).thenReturn(USER_ID);

            PageResult<AnalysisTaskListVO> firstPage = analysisTaskService.pageQuery(query);
            assertEquals(3L, firstPage.getTotal());
            assertEquals(1L, firstPage.getCurrent());
            assertEquals(2L, firstPage.getSize());
            assertEquals(List.of(second.getId(), first.getId()),
                    firstPage.getRecords().stream().map(AnalysisTaskListVO::getId).toList());

            query.setPage(2);
            PageResult<AnalysisTaskListVO> secondPage = analysisTaskService.pageQuery(query);
            assertEquals(3L, secondPage.getTotal());
            assertEquals(2L, secondPage.getCurrent());
            assertEquals(List.of(third.getId()),
                    secondPage.getRecords().stream().map(AnalysisTaskListVO::getId).toList());
        }
    }

    private AnalysisTaskStageRecord createAsrStage(
            AnalysisTask task,
            int executionVersion,
            String objectKey
    ) {

        AnalysisTaskStageRecord stage =
                new AnalysisTaskStageRecord();

        stage.setTaskId(task.getId());

        stage.setStageCode(
                AnalysisTaskStageCode.ASR.getCode()
        );

        stage.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stage.setExecutionVersion(executionVersion);
        stage.setAttemptCount(1);
        stage.setAttemptId(UUID.randomUUID().toString());

        stage.setInputFingerprint("a".repeat(64));

        stage.setOutputObjectKey(objectKey);
        stage.setOutputSha256("b".repeat(64));
        stage.setOutputSize(200L);

        assertEquals(1, analysisTaskStageMapper.insert(stage));

        return stage;
    }

    private AnalysisTaskVO getDetailAsUser(
            Long taskId,
            Long userId
    ) {

        try (MockedStatic<SecurityUtils> mocked =
                     mockStatic(SecurityUtils.class)) {

            mocked.when(SecurityUtils::getCurrentUserId)
                    .thenReturn(userId);

            return analysisTaskService.getTaskDetail(taskId);
        }
    }

    @Test
    void shouldReturnLegacyDatabaseTranscript() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        AnalysisTaskVO vo = getDetailAsUser(
                task.getId(),
                USER_ID
        );

        assertEquals(task.getTranscript(), vo.getTranscript());

        assertNotNull(vo.getResult());

        verifyNoInteractions(transcriptArtifactReader);
    }

    @ParameterizedTest
    @ValueSource(strings = {".txt", ".json"})
    void shouldReturnTranscriptFromArtifact(String extension)
            throws IOException {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        task.setExecutionVersion(3);
        task.setTranscript("旧数据库文本");

        analysisTaskMapper.updateById(task);

        String objectKey = "analysis/"
                + task.getId()
                + "/asr/1/test"
                + extension;

        // ASR阶段使用历史执行版本1
        createAsrStage(task, 1, objectKey);

        when(transcriptArtifactReader.readPlainText(objectKey))
                .thenReturn("MinIO中的转录文本");

        AnalysisTaskVO vo = getDetailAsUser(
                task.getId(),
                USER_ID
        );

        assertEquals(
                "MinIO中的转录文本",
                vo.getTranscript()
        );

        assertNotNull(vo.getResult());

        verify(transcriptArtifactReader)
                .readPlainText(objectKey);
    }

    @Test
    void shouldNotLoadTranscriptWhenTaskIsRunning() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.RUNNING.getCode()
        );

        task.setExecutionVersion(2);
        task.setTranscript("历史转录文本");

        analysisTaskMapper.updateById(task);

        createAsrStage(
                task,
                1,
                "analysis/" + task.getId() + "/asr/1/test.json"
        );

        AnalysisTaskVO vo = getDetailAsUser(
                task.getId(),
                USER_ID
        );

        assertNull(vo.getTranscript());

        verifyNoInteractions(transcriptArtifactReader);
    }

    @Test
    void shouldRejectInvalidAsrStageStatus() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        task.setExecutionVersion(2);

        analysisTaskMapper.updateById(task);

        AnalysisTaskStageRecord stage = createAsrStage(
                task,
                1,
                "analysis/" + task.getId() + "/asr/1/test.json"
        );

        stage.setStatus(
                AnalysisTaskStageStatus.FAILED.getCode()
        );

        analysisTaskStageMapper.updateById(stage);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> getDetailAsUser(task.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.INTERNAL_SERVER_ERROR,
                exception.getErrorCode()
        );

        verifyNoInteractions(transcriptArtifactReader);
    }

    @Test
    void shouldRejectFutureAsrExecutionVersion() {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        task.setExecutionVersion(2);

        analysisTaskMapper.updateById(task);

        // 阶段执行版本竟然大于主任务执行版本
        createAsrStage(
                task,
                3,
                "analysis/" + task.getId() + "/asr/3/test.json"
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> getDetailAsUser(task.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.INTERNAL_SERVER_ERROR,
                exception.getErrorCode()
        );

        verifyNoInteractions(transcriptArtifactReader);
    }

    @Test
    void shouldNotFallbackWhenArtifactReadFails()
            throws IOException {

        Media media = createMedia(USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        task.setExecutionVersion(2);
        task.setTranscript("已经过期的历史文本");

        analysisTaskMapper.updateById(task);

        String objectKey = "analysis/"
                + task.getId()
                + "/asr/1/test.json";

        createAsrStage(task, 1, objectKey);

        when(transcriptArtifactReader.readPlainText(objectKey))
                .thenThrow(new IOException("模拟读取失败"));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> getDetailAsUser(task.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.STORAGE_ERROR,
                exception.getErrorCode()
        );
    }

    @Test
    void shouldNotReadArtifactBelongingToAnotherUser() {

        Media media = createMedia(OTHER_USER_ID, 1);

        AnalysisTask task = createTask(
                media,
                AnalysisTaskStatus.SUCCESS.getCode()
        );

        task.setExecutionVersion(2);

        analysisTaskMapper.updateById(task);

        createAsrStage(
                task,
                1,
                "analysis/" + task.getId() + "/asr/1/test.json"
        );

        // 当前登录用户是USER_ID，而不是OTHER_USER_ID
        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> getDetailAsUser(task.getId(), USER_ID)
        );

        assertEquals(
                ErrorCode.RESOURCE_NOT_FOUND,
                exception.getErrorCode()
        );

        verifyNoInteractions(transcriptArtifactReader);
    }

}
