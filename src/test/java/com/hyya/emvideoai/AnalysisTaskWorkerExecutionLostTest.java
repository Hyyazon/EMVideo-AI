
package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerExecutionLostTest {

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

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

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

    private static final Long TASK_ID = 100L;

    private static final Integer EXECUTION_VERSION = 3;

    private static final Integer STAGE_CODE =
            AnalysisTaskStageCode.LLM_ANALYSIS.getCode();

    private static final String OBJECT_KEY =
            "test/transcript.txt";

    private static final String TRANSCRIPT =
            "这是一段用于测试的转录文本";

    private AnalysisTask task;

    private AnalysisTaskStageRecord stageRecord;

    private StorageObjectInfo transcriptInfo;

    private AnalysisTaskWorker worker;

    @BeforeEach
    void setUp() {

        task = new AnalysisTask();
        task.setId(TASK_ID);
        task.setExecutionVersion(EXECUTION_VERSION);
        task.setStatus(AnalysisTaskStatus.RUNNING.getCode());

        stageRecord = new AnalysisTaskStageRecord();

        stageRecord.setTaskId(TASK_ID);
        stageRecord.setStageCode(STAGE_CODE);
        stageRecord.setExecutionVersion(1);
        stageRecord.setStatus(
                AnalysisTaskStageStatus.FAILED.getCode()
        );
        stageRecord.setAttemptId("old-attempt");

        transcriptInfo = new StorageObjectInfo(
                OBJECT_KEY,
                "a".repeat(64),
                128L
        );

        worker = new AnalysisTaskWorker(
                analysisTaskMapper,
                mediaMapper,
                mediaProcessingService,
                segmentedASRService,
                llmService,
                objectMapper,
                analysisTaskTransactionService,
                executionRegistry,
                objectStorageService,
                analysisTaskStageMapper,
                minioClient,
                properties,
                siliconFlowProperties,
                new TranscriptArtifactReader(
                        objectStorageService,
                        objectMapper
                )
        );

        when(siliconFlowProperties.getBaseUrl())
                .thenReturn("https://test.example.com");

        when(siliconFlowProperties.getLlmModel())
                .thenReturn("test-model");
    }

    /**
     * TEST-07A：
     * 阶段抢占失败，禁止执行外部服务。
     */
    @Test
    void shouldStopExecutionWhenClaimFails() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(STAGE_CODE),
                eq(EXECUTION_VERSION),
                anyString()
        )).thenReturn(0);

        assertThrows(
                TaskExecutionLostException.class,
                this::executeLlmStage
        );

        // 不允许下载转录文本或调用 LLM
        verifyNoInteractions(objectStorageService);
        verifyNoInteractions(llmService);

        // 不允许提交结果，也不允许标记失败
        verifyNoInteractions(
                analysisTaskTransactionService
        );
    }

    /**
     * TEST-07B：
     * 阶段完成时失去执行权，直接传播异常。
     */
    @Test
    void shouldPropagateExecutionLostWhenCompletionFails()
            throws Exception {

        mockClaimAndDownload();

        VideoSummary summary = new VideoSummary(
                "测试摘要",
                List.of("Java", "事务", "CAS"),
                List.of("执行权保护")
        );

        when(llmService.summarize(TRANSCRIPT))
                .thenReturn(summary);

        TaskExecutionLostException lostException =
                new TaskExecutionLostException(
                        "模拟阶段提交时丢失执行权"
                );

        doThrow(lostException)
                .when(analysisTaskTransactionService)
                .completeLlmStage(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        anyString(),
                        anyString(),
                        anyString()
                );

        TaskExecutionLostException actual =
                assertThrows(
                        TaskExecutionLostException.class,
                        this::executeLlmStage
                );

        assertSame(lostException, actual);

        verify(llmService).summarize(TRANSCRIPT);

        verify(analysisTaskTransactionService)
                .completeLlmStage(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        anyString(),
                        anyString(),
                        anyString()
                );

        // 完成操作失败后，不允许继续调用失败处理。
        verifyNoMoreInteractions(
                analysisTaskTransactionService
        );
    }

    /**
     * TEST-07C：
     * 历史成功阶段失效失败，禁止继续执行。
     */
    @Test
    void shouldStopExecutionWhenInvalidationFails() {

        stageRecord.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stageRecord.setInputFingerprint("old-fingerprint");

        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                STAGE_CODE,
                EXECUTION_VERSION,
                1,
                "old-attempt"
        )).thenReturn(0);

        assertThrows(
                TaskExecutionLostException.class,
                this::executeLlmStage
        );

        verify(analysisTaskStageMapper, never())
                .claimStage(
                        anyLong(),
                        anyInt(),
                        anyInt(),
                        anyString()
                );

        verifyNoInteractions(objectStorageService);
        verifyNoInteractions(llmService);

        // 失去执行权后，不允许错误标记失败。
        verifyNoInteractions(
                analysisTaskTransactionService
        );
    }

    /**
     * TEST-07D：
     * 普通业务异常应触发阶段失败处理。
     */
    @Test
    void shouldMarkStageFailedWhenBusinessExceptionOccurs()
            throws Exception {

        mockClaimAndDownload();

        BusinessException businessException =
                new BusinessException(
                        ErrorCode.INVALID_REQUEST
                );

        when(llmService.summarize(TRANSCRIPT))
                .thenThrow(businessException);

        BusinessException actual =
                assertThrows(
                        BusinessException.class,
                        this::executeLlmStage
                );

        assertSame(businessException, actual);

        // 捕获本轮真正生成的 attemptId
        ArgumentCaptor<String> attemptCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper)
                .claimStage(
                        eq(TASK_ID),
                        eq(STAGE_CODE),
                        eq(EXECUTION_VERSION),
                        attemptCaptor.capture()
                );

        String actualAttemptId =
                attemptCaptor.getValue();

        // 验证失败处理使用当前轮次的真实 attemptId
        verify(analysisTaskTransactionService)
                .failStageExecution(
                        TASK_ID,
                        EXECUTION_VERSION,
                        AnalysisTaskStageCode.LLM_ANALYSIS,
                        actualAttemptId,
                        ErrorCode.INVALID_REQUEST.getCode(),
                        ErrorCode.INVALID_REQUEST.getMessage()
                );

        // LLM 分析失败后不得提交成功结果
        verify(analysisTaskTransactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );
    }

    /**
     * 模拟阶段抢占成功及转录文本下载成功。
     */
    private void mockClaimAndDownload() throws Exception {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(STAGE_CODE),
                eq(EXECUTION_VERSION),
                anyString()
        )).thenReturn(1);

        when(objectStorageService.download(OBJECT_KEY))
                .thenReturn(
                        new ByteArrayInputStream(
                                TRANSCRIPT.getBytes(
                                        StandardCharsets.UTF_8
                                )
                        )
                );
    }

    /**
     * 使用反射调用 Worker 的私有方法。
     */
    private VideoSummary executeLlmStage() {

        return ReflectionTestUtils.invokeMethod(
                worker,
                "executeLlmStage",
                task,
                transcriptInfo,
                EXECUTION_VERSION,
                stageRecord
        );
    }

    @Test
    void shouldPropagateExecutionLostWhenFailStageExecutionFails()
            throws Exception {

        mockClaimAndDownload();

        BusinessException originalException =
                new BusinessException(ErrorCode.INVALID_REQUEST);

        when(llmService.summarize(TRANSCRIPT))
                .thenThrow(originalException);

        TaskExecutionLostException lostException =
                new TaskExecutionLostException("模拟阶段失败时失去执行权");

        doThrow(lostException)
                .when(analysisTaskTransactionService)
                .failStageExecution(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                        anyString(),
                        eq(ErrorCode.INVALID_REQUEST.getCode()),
                        eq(ErrorCode.INVALID_REQUEST.getMessage())
                );

        TaskExecutionLostException actual = assertThrows(
                TaskExecutionLostException.class,
                this::executeLlmStage
        );

        assertSame(lostException, actual);
    }
}
