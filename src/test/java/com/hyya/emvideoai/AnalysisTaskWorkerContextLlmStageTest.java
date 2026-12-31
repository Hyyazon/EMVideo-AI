package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.*;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.*;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.LLMService;
import com.hyya.emvideoai.service.impl.VideoContextServiceImpl;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import com.hyya.emvideoai.support.OCRArtifactReader;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import com.hyya.emvideoai.support.VideoContextFormatter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerContextLlmStageTest {

    private static final Long TASK_ID = 1001L;

    private static final Integer VERSION = 2;

    private static final int LLM_CODE =
            AnalysisTaskStageCode.LLM_ANALYSIS.getCode();

    private static final String TRANSCRIPT_KEY =
            "analysis/1001/asr/1/transcript.json";

    private static final String OCR_KEY =
            "analysis/1001/ocr/1/ocr.json";

    private static final String ASR_SHA = "a".repeat(64);

    private static final String OCR_SHA = "b".repeat(64);

    private static final String OLD_ATTEMPT_ID =
            "old-llm-attempt";

    @Mock
    private TranscriptArtifactReader transcriptArtifactReader;

    @Mock
    private OCRArtifactReader ocrArtifactReader;

    @Mock
    private LLMService llmService;

    @Mock
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Mock
    private AnalysisTaskTransactionService transactionService;

    @Spy
    private VideoContextServiceImpl videoContextService =
            new VideoContextServiceImpl();

    @Spy
    private VideoContextFormatter videoContextFormatter =
            new VideoContextFormatter();

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Spy
    private SiliconFlowProperties siliconFlowProperties =
            new SiliconFlowProperties();

    @InjectMocks
    private AnalysisTaskWorker worker;

    private AnalysisTask task;

    private AnalysisTaskStageRecord stageRecord;

    private StorageObjectInfo transcriptInfo;

    private StorageObjectInfo ocrInfo;

    private VideoSummary expectedSummary;

    @BeforeEach
    void setUp() {

        siliconFlowProperties.setBaseUrl(
                "https://test.example.com/v1"
        );

        siliconFlowProperties.setLlmModel("test-model");
        siliconFlowProperties.setLlmTemperature(0.0);
        siliconFlowProperties.setLlmMaxTokens(4096);

        task = new AnalysisTask();
        task.setId(TASK_ID);
        task.setExecutionVersion(VERSION);
        task.setStatus(
                AnalysisTaskStatus.RUNNING.getCode()
        );

        stageRecord = new AnalysisTaskStageRecord();
        stageRecord.setTaskId(TASK_ID);
        stageRecord.setStageCode(LLM_CODE);
        stageRecord.setExecutionVersion(0);
        stageRecord.setStatus(
                AnalysisTaskStageStatus.PENDING.getCode()
        );

        transcriptInfo = new StorageObjectInfo(
                TRANSCRIPT_KEY,
                ASR_SHA,
                1024L
        );

        ocrInfo = new StorageObjectInfo(
                OCR_KEY,
                OCR_SHA,
                1024L
        );

        expectedSummary = new VideoSummary(
                "视频介绍了MySQL事务及ACID特性",
                List.of("MySQL", "事务", "ACID"),
                List.of("事务的四大特性")
        );
    }

    /**
     * 执行新版 LLM 阶段
     */
    private VideoSummary executeLlmStage() {

        return ReflectionTestUtils.invokeMethod(
                worker,
                "executeLlmStage",
                task,
                transcriptInfo,
                ocrInfo,
                VERSION,
                stageRecord
        );
    }

    /**
     * 构造 ASR 文档
     */
    private TranscriptDocument createTranscriptDocument() {

        return new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new TranscriptSegment(
                                0,
                                0,
                                30000,
                                "今天介绍MySQL的事务机制"
                        )
                )
        );
    }

    /**
     * 构造 OCR 文档
     */
    private OCRDocument createOcrDocument() {

        return new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new OCRFrame(0, 0, "ACID"),
                        new OCRFrame(1, 5000, "ACID"),
                        new OCRFrame(2, 10000, "COMMIT")
                )
        );
    }

    /**
     * 独立计算预期指纹
     */
    private String expectedFingerprint(
            String asrSha,
            String ocrSha
    ) throws Exception {

        Map<String, String> parameters = Map.ofEntries(
                Map.entry("transcriptSha256", asrSha),
                Map.entry("ocrSha256", ocrSha),
                Map.entry("provider", "siliconFlow"),
                Map.entry("baseUrl", "https://test.example.com/v1"),
                Map.entry("llmModel", "test-model"),
                Map.entry("llmTemperature", "0.0"),
                Map.entry("llmMaxTokens", "4096"),
                Map.entry("promptVersion", "video-summary-v2"),
                Map.entry("schemaVersion", "video-summary-v1"),
                Map.entry("fusionVersion", "video-context-v1"),
                Map.entry("formatterVersion", "context-formatter-v1")
        );

        // 使用独立 ObjectMapper，避免此前 Spy 匹配器问题
        byte[] bytes = new ObjectMapper().writeValueAsBytes(
                new TreeMap<>(parameters)
        );

        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(bytes)
        );
    }

    /**
     * 模拟抢占成功
     */
    private void mockClaimSuccess() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(LLM_CODE),
                eq(VERSION),
                anyString()
        )).thenReturn(1);
    }

    /**
     * 模拟两个产物读取成功
     */
    private void mockReadDocuments() throws Exception {

        when(transcriptArtifactReader.readDocument(TRANSCRIPT_KEY))
                .thenReturn(createTranscriptDocument());

        when(ocrArtifactReader.readDocument(OCR_KEY))
                .thenReturn(createOcrDocument());
    }

    /**
     * 准备历史成功的 LLM 阶段
     */
    private void prepareHistoricalSuccess(String fingerprint)
            throws Exception {

        stageRecord.setExecutionVersion(1);

        stageRecord.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stageRecord.setAttemptId(OLD_ATTEMPT_ID);
        stageRecord.setInputFingerprint(fingerprint);

        task.setResultJson(
                objectMapper.writeValueAsString(expectedSummary)
        );
    }

    /**
     * 模拟旧阶段成功失效
     */
    private void mockInvalidateSuccess() {

        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                LLM_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        )).thenReturn(1);
    }

    /**
     * 1. 正常完成多源上下文分析
     */
    @Test
    void shouldAnalyzeAsrAndOcrTogether() throws Exception {

        mockClaimSuccess();
        mockReadDocuments();

        when(llmService.summarize(anyString()))
                .thenReturn(expectedSummary);

        VideoSummary actual = executeLlmStage();

        assertEquals(expectedSummary, actual);

        ArgumentCaptor<String> contextCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(llmService).summarize(
                contextCaptor.capture()
        );

        String context = contextCaptor.getValue();

        String expectedContext = """
                [00:00:00.000 - 00:00:30.000]
                语音：
                今天介绍MySQL的事务机制

                画面文字：
                [00:00:00.000, 00:00:05.000] ACID
                [00:00:10.000] COMMIT
                """.stripTrailing();

        assertEquals(expectedContext, context);

        String fingerprint = expectedFingerprint(
                ASR_SHA,
                OCR_SHA
        );

        ArgumentCaptor<String> attemptCaptor =
                ArgumentCaptor.forClass(String.class);

        ArgumentCaptor<String> resultCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper).claimStage(
                eq(TASK_ID),
                eq(LLM_CODE),
                eq(VERSION),
                attemptCaptor.capture()
        );

        verify(transactionService).completeLlmStage(
                eq(TASK_ID),
                eq(VERSION),
                eq(attemptCaptor.getValue()),
                eq(fingerprint),
                resultCaptor.capture()
        );

        VideoSummary savedSummary = objectMapper.readValue(
                resultCaptor.getValue(),
                VideoSummary.class
        );

        assertEquals(expectedSummary, savedSummary);

        verifyNoMoreInteractions(transactionService);
    }

    /**
     * 2. 历史结果可以直接复用
     */
    @Test
    void shouldReuseValidHistoricalSummary() throws Exception {

        String fingerprint = expectedFingerprint(
                ASR_SHA,
                OCR_SHA
        );

        prepareHistoricalSuccess(fingerprint);

        VideoSummary actual = executeLlmStage();

        assertEquals(expectedSummary, actual);

        verify(transactionService).completeLlmStageByReuse(
                TASK_ID,
                VERSION,
                1,
                OLD_ATTEMPT_ID,
                fingerprint,
                task.getResultJson()
        );

        verifyNoInteractions(
                transcriptArtifactReader,
                ocrArtifactReader,
                llmService,
                analysisTaskStageMapper
        );
    }

    /**
     * 3. OCR 指纹变化，重新执行 LLM
     */
    @Test
    void shouldReexecuteWhenOcrChanged() throws Exception {

        String oldFingerprint = expectedFingerprint(
                ASR_SHA,
                "c".repeat(64)
        );

        prepareHistoricalSuccess(oldFingerprint);

        mockInvalidateSuccess();
        mockClaimSuccess();
        mockReadDocuments();

        when(llmService.summarize(anyString()))
                .thenReturn(expectedSummary);

        assertEquals(expectedSummary, executeLlmStage());

        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                LLM_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        );

        verify(llmService).summarize(anyString());

        String newFingerprint =
                expectedFingerprint(ASR_SHA, OCR_SHA);

        assertNotEquals(oldFingerprint, newFingerprint);

        verify(transactionService).completeLlmStage(
                eq(TASK_ID),
                eq(VERSION),
                anyString(),
                eq(newFingerprint),
                anyString()
        );
    }

    /**
     * 4. ASR 指纹变化，重新执行 LLM
     */
    @Test
    void shouldReexecuteWhenAsrChanged() throws Exception {

        String oldFingerprint = expectedFingerprint(
                "d".repeat(64),
                OCR_SHA
        );

        prepareHistoricalSuccess(oldFingerprint);

        mockInvalidateSuccess();
        mockClaimSuccess();
        mockReadDocuments();

        when(llmService.summarize(anyString()))
                .thenReturn(expectedSummary);

        assertEquals(expectedSummary, executeLlmStage());

        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                LLM_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        );

        verify(llmService).summarize(anyString());
    }

    /**
     * 5. 旧版纯语音摘要不允许直接复用
     */
    @Test
    void shouldNotReuseLegacyTranscriptOnlySummary()
            throws Exception {

        Map<String, String> legacyParameters = Map.of(
                "sourceSha256", ASR_SHA,
                "provider", "siliconFlow",
                "baseUrl", "https://test.example.com/v1",
                "llmModel", "test-model",
                "promptVersion", "video-summary-v1",
                "schemaVersion", "video-summary-v1"
        );

        byte[] bytes = new ObjectMapper().writeValueAsBytes(
                new TreeMap<>(legacyParameters)
        );

        String legacyFingerprint = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(bytes)
        );

        prepareHistoricalSuccess(legacyFingerprint);

        mockInvalidateSuccess();
        mockClaimSuccess();
        mockReadDocuments();

        when(llmService.summarize(anyString()))
                .thenReturn(expectedSummary);

        executeLlmStage();

        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                LLM_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        );

        verify(llmService).summarize(anyString());
    }

    /**
     * 6. OCR 所有文字为空，仍允许分析
     */
    @Test
    void shouldAnalyzeWhenAllOcrTextBlank() throws Exception {

        mockClaimSuccess();

        when(transcriptArtifactReader.readDocument(TRANSCRIPT_KEY))
                .thenReturn(createTranscriptDocument());

        when(ocrArtifactReader.readDocument(OCR_KEY))
                .thenReturn(
                        new OCRDocument(
                                OCRDocument.CURRENT_SCHEMA_VERSION,
                                List.of(
                                        new OCRFrame(0, 0, ""),
                                        new OCRFrame(1, 5000, "")
                                )
                        )
                );

        when(llmService.summarize(anyString()))
                .thenReturn(expectedSummary);

        executeLlmStage();

        ArgumentCaptor<String> captor =
                ArgumentCaptor.forClass(String.class);

        verify(llmService).summarize(captor.capture());

        String context = captor.getValue();

        assertTrue(context.contains("今天介绍MySQL的事务机制"));

        assertFalse(context.contains("画面文字："));
    }

    /**
     * 7. 抢占失败，不读取产物
     */
    @Test
    void shouldNotReadArtifactsWhenClaimFailed() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(LLM_CODE),
                eq(VERSION),
                anyString()
        )).thenReturn(0);

        assertThrows(
                TaskExecutionLostException.class,
                this::executeLlmStage
        );

        verifyNoInteractions(
                transcriptArtifactReader,
                ocrArtifactReader,
                llmService,
                transactionService
        );
    }

    /**
     * 8. ASR 产物读取失败，安全标记失败
     */
    @Test
    void shouldFailWhenArtifactReadFailed() throws Exception {

        mockClaimSuccess();

        when(transcriptArtifactReader.readDocument(TRANSCRIPT_KEY))
                .thenThrow(new IOException("模拟读取失败"));

        RuntimeException exception = assertThrows(
                RuntimeException.class,
                this::executeLlmStage
        );

        assertInstanceOf(IOException.class, exception.getCause());

        verify(transactionService).failStageExecution(
                eq(TASK_ID),
                eq(VERSION),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                anyString(),
                eq(ErrorCode.INTERNAL_SERVER_ERROR.getCode()),
                eq(ErrorCode.INTERNAL_SERVER_ERROR.getMessage())
        );

        verifyNoInteractions(
                ocrArtifactReader,
                llmService
        );

        verify(transactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );
    }

    /**
     * 9. LLM 调用失败，不提交成功结果
     */
    @Test
    void shouldFailWhenLlmRequestFailed() throws Exception {

        mockClaimSuccess();
        mockReadDocuments();

        when(llmService.summarize(anyString()))
                .thenThrow(
                        new BusinessException(
                                ErrorCode.LLM_REQUEST_FAILED
                        )
                );

        BusinessException exception = assertThrows(
                BusinessException.class,
                this::executeLlmStage
        );

        assertEquals(
                ErrorCode.LLM_REQUEST_FAILED,
                exception.getErrorCode()
        );

        verify(transactionService).failStageExecution(
                eq(TASK_ID),
                eq(VERSION),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                anyString(),
                eq(ErrorCode.LLM_REQUEST_FAILED.getCode()),
                eq(ErrorCode.LLM_REQUEST_FAILED.getMessage())
        );

        verify(transactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );
    }

    /**
     * 10. 缺少 OCR 产物，拒绝执行
     */
    @Test
    void shouldRejectMissingOcrInfo() {

        ocrInfo = null;

        assertThrows(
                IllegalArgumentException.class,
                this::executeLlmStage
        );

        verifyNoInteractions(
                analysisTaskStageMapper,
                transcriptArtifactReader,
                ocrArtifactReader,
                llmService,
                transactionService
        );
    }
}