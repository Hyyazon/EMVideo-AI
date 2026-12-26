
package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.mapper.*;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.*;
import com.hyya.emvideoai.support.AnalysisTaskExecutionRegistry;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import io.minio.MinioClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerLifecycleTest {

    @Mock
    private AnalysisTaskMapper analysisTaskMapper;

    @Mock
    private MediaMapper mediaMapper;

    @Mock
    private MediaProcessingService mediaProcessingService;

    @Mock
    private SegmentedASRService segmentedASRService;

    @Mock
    private LLMService llmService;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private TranscriptArtifactReader transcriptArtifactReader;

    @Mock
    private AnalysisTaskTransactionService analysisTaskTransactionService;

    @Mock
    private AnalysisTaskExecutionRegistry executionRegistry;

    @Mock
    private ObjectStorageService objectStorageService;

    @Mock
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Mock
    private MinioClient minioClient;

    @Mock
    private MinioProperties properties;

    @Mock
    private SiliconFlowProperties siliconFlowProperties;

    @InjectMocks
    private AnalysisTaskWorker worker;

    private static final Long TASK_ID = 100L;

    private static final Integer EXECUTION_VERSION = 3;

    private AnalysisTask task;

    private static final Integer EXPECTED_VERSION = 2;

    @BeforeEach
    void setUp() {

        task = new AnalysisTask();

        task.setId(TASK_ID);
        task.setMediaId(200L);
        task.setUserId(300L);
        task.setExecutionVersion(EXECUTION_VERSION);
        task.setStatus(
                AnalysisTaskStatus.RUNNING.getCode()
        );
    }

    /**
     * 模拟本地登记成功，但数据库条件抢占失败。
     */
    private void mockMessageClaimMiss() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(true);

        when(analysisTaskTransactionService.claimAndLoadByVersion(
                TASK_ID,
                EXPECTED_VERSION
        )).thenReturn(null);
    }

    /**
     * TEST-09A：
     * Worker 获得任务后，在更新执行阶段时
     * 发现已经失去任务执行权。
     */
    @Test
    void shouldNotMarkTaskFailedWhenExecutionIsLost() {

        mockTaskClaimed();

        Media media = new Media();

        media.setId(200L);
        media.setUserId(300L);
        media.setStatus(
                MediaStatus.AVAILABLE.getCode()
        );

        when(mediaMapper.selectOne(any()))
                .thenReturn(media);

        when(analysisTaskStageMapper.selectByTaskId(TASK_ID))
                .thenReturn(createStageRecords());

        // 模拟阶段更新 CAS 失败
        when(analysisTaskMapper.updateStage(
                TASK_ID,
                EXECUTION_VERSION,
                AnalysisTaskStage.AUDIO_EXTRACTION.getCode()
        )).thenReturn(0);

        // 外层 Worker 应捕获执行权丢失异常
        assertDoesNotThrow(
                () -> worker.executeTask(TASK_ID)
        );

        verify(analysisTaskMapper).updateStage(
                TASK_ID,
                EXECUTION_VERSION,
                AnalysisTaskStage.AUDIO_EXTRACTION.getCode()
        );

        // 失去执行权后，禁止将任务标记为失败
        verify(analysisTaskMapper, never())
                .markFailed(
                        anyLong(),
                        anyInt(),
                        anyInt(),
                        anyString()
                );

        // 不应继续调用耗时的外部服务
        verifyNoInteractions(mediaProcessingService);
        verifyNoInteractions(segmentedASRService);
        verifyNoInteractions(llmService);
        verifyNoInteractions(objectStorageService);

        // Worker 必须释放本地执行登记
        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * TEST-09B：
     * 普通业务异常应正确标记主任务失败。
     */
    @Test
    void shouldMarkTaskFailedWhenBusinessExceptionOccurs() {

        mockTaskClaimed();

        // 模拟媒体资源不存在
        when(mediaMapper.selectOne(any()))
                .thenReturn(null);

        when(analysisTaskMapper.markFailed(
                TASK_ID,
                EXECUTION_VERSION,
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        )).thenReturn(1);

        assertDoesNotThrow(
                () -> worker.executeTask(TASK_ID)
        );

        // 验证主任务失败更新及错误码
        verify(analysisTaskMapper).markFailed(
                TASK_ID,
                EXECUTION_VERSION,
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        );

        // 不应该继续查询阶段或调用外部服务
        verifyNoInteractions(analysisTaskStageMapper);
        verifyNoInteractions(mediaProcessingService);
        verifyNoInteractions(segmentedASRService);
        verifyNoInteractions(llmService);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * TEST-09C：
     * 数据库任务抢占发生异常时，
     * 仍然释放 ExecutionRegistry。
     */
    @Test
    void shouldUnregisterWhenTaskClaimThrowsException() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(true);

        when(analysisTaskTransactionService.claimAndLoad(
                TASK_ID
        )).thenThrow(
                new RuntimeException("模拟数据库异常")
        );

        assertDoesNotThrow(
                () -> worker.executeTask(TASK_ID)
        );

        InOrder inOrder = inOrder(
                executionRegistry,
                analysisTaskTransactionService
        );

        inOrder.verify(executionRegistry)
                .register(TASK_ID);

        inOrder.verify(analysisTaskTransactionService)
                .claimAndLoad(TASK_ID);

        inOrder.verify(executionRegistry)
                .unregister(TASK_ID);

        // 抢占失败时未取得任务执行权，
        // 不能修改任务状态。
        verifyNoInteractions(analysisTaskMapper);
        verifyNoInteractions(mediaMapper);
        verifyNoInteractions(llmService);
    }

    /**
     * TEST-09D：
     * 当前 JVM 已存在相同 taskId 的执行记录，
     * 禁止重复执行，也不能注销其他 Worker 的登记。
     */
    @Test
    void shouldNotExecuteOrUnregisterWhenRegisterFails() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(false);

        worker.executeTask(TASK_ID);

        verify(executionRegistry).register(TASK_ID);

        verify(executionRegistry, never())
                .unregister(TASK_ID);

        verifyNoInteractions(
                analysisTaskTransactionService
        );

        verifyNoInteractions(analysisTaskMapper);
        verifyNoInteractions(mediaMapper);
        verifyNoInteractions(llmService);
    }

    /**
     * 模拟本地登记成功及数据库任务抢占成功。
     */
    private void mockTaskClaimed() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(true);

        when(analysisTaskTransactionService.claimAndLoad(
                TASK_ID
        )).thenReturn(task);
    }

    /**
     * 构造完整的三个任务阶段记录。
     */
    private List<AnalysisTaskStageRecord> createStageRecords() {

        return Arrays.stream(
                        AnalysisTaskStageCode.values()
                )
                .map(code -> {

                    AnalysisTaskStageRecord record =
                            new AnalysisTaskStageRecord();

                    record.setTaskId(TASK_ID);
                    record.setStageCode(code.getCode());
                    record.setExecutionVersion(0);
                    record.setAttemptCount(0);
                    record.setStatus(
                            AnalysisTaskStageStatus.PENDING.getCode()
                    );

                    return record;
                })
                .toList();
    }

    /**
     * TEST-09E：
     * 当前 JVM 不存在相同 taskId 的执行记录，
     * 但数据库条件抢占成功，应正确执行任务。
     */
    @Test
    void shouldAcceptMessageWhenClaimSucceeds() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(true);

        when(analysisTaskTransactionService.claimAndLoadByVersion(
                TASK_ID,
                EXPECTED_VERSION
        )).thenReturn(task);

        // 模拟已抢占任务，但媒体资源不存在
        when(mediaMapper.selectOne(any()))
                .thenReturn(null);

        when(analysisTaskMapper.markFailed(
                TASK_ID,
                EXECUTION_VERSION,
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        )).thenReturn(1);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.ACCEPTED, result);

        // 验证确实进入共享业务执行逻辑
        verify(mediaMapper).selectOne(any());

        verify(analysisTaskMapper).markFailed(
                TASK_ID,
                EXECUTION_VERSION,
                ErrorCode.RESOURCE_NOT_FOUND.getCode(),
                ErrorCode.RESOURCE_NOT_FOUND.getMessage()
        );

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * TEST-09F：
     * 当前 JVM 不存在相同 taskId 的执行记录，
     * 且数据库条件抢占失败，应忽略过时消息。
     */
    @Test
    void shouldIgnoreObsoleteMessage() {

        mockMessageClaimMiss();

        task.setExecutionVersion(3);
        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(task);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.OBSOLETE, result);

        verifyNoInteractions(mediaMapper);
        verifyNoInteractions(segmentedASRService);
        verifyNoInteractions(llmService);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * 模拟本地登记成功及数据库条件抢占失败。
     */
    @Test
    void shouldIgnoreMessageWhenTaskDoesNotExist() {

        mockMessageClaimMiss();

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(null);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.OBSOLETE, result);

        verifyNoInteractions(mediaMapper);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * 模拟本地登记成功及数据库条件抢占失败。
     */
    @Test
    void shouldIgnoreMessageWhenTaskIsTerminal() {

        mockMessageClaimMiss();

        task.setExecutionVersion(EXPECTED_VERSION);
        task.setStatus(AnalysisTaskStatus.SUCCESS.getCode());

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(task);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.OBSOLETE, result);

        verifyNoInteractions(mediaMapper);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * 模拟本地登记成功及数据库条件抢占失败。
     */
    @Test
    void shouldRetryWhenCurrentTaskCannotBeClaimed() {

        mockMessageClaimMiss();

        task.setExecutionVersion(EXPECTED_VERSION);
        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(task);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.RETRY_LATER, result);

        verifyNoInteractions(mediaMapper);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * 模拟本地登记成功及数据库条件抢占失败。
     */
    @Test
    void shouldRetryWhenMessageVersionIsAhead() {

        mockMessageClaimMiss();

        task.setExecutionVersion(1);
        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(task);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.RETRY_LATER, result);

        verifyNoInteractions(mediaMapper);

        verify(executionRegistry).unregister(TASK_ID);
    }

    /**
     * TEST-09G：
     * 当前 JVM 不存在相同 taskId 的执行记录，
     * 且数据库条件抢占失败，应忽略过时消息。
     */
    @Test
    void shouldNotUnregisterWhenMessageRegisterFails() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(false);

        task.setExecutionVersion(EXPECTED_VERSION);
        task.setStatus(AnalysisTaskStatus.QUEUED.getCode());

        when(analysisTaskMapper.selectById(TASK_ID))
                .thenReturn(task);

        TaskDispatchResult result =
                worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                );

        assertEquals(TaskDispatchResult.RETRY_LATER, result);

        // 未获得本地执行资格，禁止抢占数据库
        verifyNoInteractions(analysisTaskTransactionService);

        // 禁止注销其他线程的执行记录
        verify(executionRegistry, never())
                .unregister(TASK_ID);

        verifyNoInteractions(mediaMapper);
    }

    /**
     * 测试方法：shouldPropagateClaimExceptionAndUnregister
     * 测试描述：模拟数据库异常，应抛出异常并注销执行记录。
     */
    @Test
    void shouldPropagateClaimExceptionAndUnregister() {

        when(executionRegistry.register(TASK_ID))
                .thenReturn(true);

        when(analysisTaskTransactionService.claimAndLoadByVersion(
                TASK_ID,
                EXPECTED_VERSION
        )).thenThrow(
                new RuntimeException("模拟数据库异常")
        );

        RuntimeException exception = assertThrows(
                RuntimeException.class,
                () -> worker.executeTaskByMessage(
                        TASK_ID,
                        EXPECTED_VERSION
                )
        );

        assertEquals("模拟数据库异常", exception.getMessage());

        verify(executionRegistry).unregister(TASK_ID);

        verifyNoInteractions(analysisTaskMapper);
        verifyNoInteractions(mediaMapper);
        verifyNoInteractions(llmService);
    }

}
