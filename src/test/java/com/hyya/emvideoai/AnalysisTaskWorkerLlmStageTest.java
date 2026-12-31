package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.*;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.*;
import com.hyya.emvideoai.service.impl.VideoContextServiceImpl;
import com.hyya.emvideoai.support.*;

import io.minio.MinioClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerLlmStageTest {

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

    private final ObjectMapper objectMapper = new ObjectMapper();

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
    private MinioProperties minioProperties;

    @Mock
    private VideoOCRService videoOCRService;

    private AnalysisTaskWorker worker;

    private static final Long TASK_ID = 100L;

    private static final Integer EXECUTION_VERSION = 2;

    private static final Integer OLD_STAGE_VERSION = 1;

    private static final String BASE_URL =
            "https://api.siliconflow.cn/v1";

    private static final String LLM_MODEL = "test-model";

    private static final String TRANSCRIPT_SHA256 =
            "test-transcript-sha256";

    private static final String TRANSCRIPT_OBJECT_KEY =
            "analysis/100/asr/1/test.txt";

    private static final String OLD_ATTEMPT_ID =
            "old-attempt-id";

    private StorageObjectInfo ocrInfo;

    private Integer executionVersion;

    @BeforeEach
    void setUp() {
        SiliconFlowProperties siliconFlowProperties = new SiliconFlowProperties();
        siliconFlowProperties.setBaseUrl(BASE_URL);
        siliconFlowProperties.setLlmModel(LLM_MODEL);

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
                minioProperties,
                siliconFlowProperties,
                new TranscriptArtifactReader(
                        objectStorageService,
                        objectMapper
                ),
                videoOCRService,
                new OCRArtifactReader(
                        objectStorageService,
                        objectMapper
                ),
                new VideoContextServiceImpl(),
                new VideoContextFormatter()
        );

    }


    /**
     * TEST-04C-01
     * 历史LLM结果可以复用
     */
    @Test
    void shouldReuseHistoricalLlmResult() throws Exception {

        VideoSummary expectedSummary = new VideoSummary(
                "这是历史视频摘要",
                List.of("Java", "Spring"),
                List.of("IOC", "DI")
        );

        String resultJson =
                objectMapper.writeValueAsString(expectedSummary);

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                "analysis/100/asr/1/test.json",
                TRANSCRIPT_SHA256,
                1024L
        );

        StorageObjectInfo ocrInfo = createBlankOcrInfo();

        String fingerprint = expectedContextFingerprint(
                transcriptInfo.sha256(),
                ocrInfo.sha256()
        );

        AnalysisTask task = createContextTestTask();
        task.setResultJson(resultJson);

        AnalysisTaskStageRecord stageRecord =
                createContextTestStage();

        stageRecord.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stageRecord.setExecutionVersion(OLD_STAGE_VERSION);
        stageRecord.setAttemptId(OLD_ATTEMPT_ID);
        stageRecord.setInputFingerprint(fingerprint);

        VideoSummary actualSummary =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        task,
                        transcriptInfo,
                        ocrInfo,
                        EXECUTION_VERSION,
                        stageRecord
                );

        assertEquals(expectedSummary, actualSummary);

        // 验证历史结果复用
        verify(analysisTaskTransactionService)
                .completeLlmStageByReuse(
                        TASK_ID,
                        EXECUTION_VERSION,
                        OLD_STAGE_VERSION,
                        OLD_ATTEMPT_ID,
                        fingerprint,
                        resultJson
                );

        // 复用时不允许执行外部业务
        verifyNoInteractions(
                objectStorageService,
                llmService,
                analysisTaskStageMapper
        );
    }


    /**
     * TEST-04C-02
     * 历史LLM结果指纹不匹配，需要重新执行
     */
    @Test
    void shouldReExecuteLlmWhenFingerprintChanges()
            throws Exception {

        VideoSummary expectedSummary = new VideoSummary(
                "重新生成的视频摘要",
                List.of("Java", "MySQL"),
                List.of("Java和数据库基础")
        );

        // 构造有效 ASR 文档
        TranscriptDocument transcriptDocument =
                new TranscriptDocument(
                        TranscriptDocument.CURRENT_SCHEMA_VERSION,
                        List.of(
                                new TranscriptSegment(
                                        0, 0, 30000, "学习Java"
                                )
                        )
                );

        byte[] transcriptBytes =
                objectMapper.writeValueAsBytes(transcriptDocument);

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                "analysis/100/asr/2/test.json",
                TRANSCRIPT_SHA256,
                transcriptBytes.length
        );

        // 构造有效 OCR 文档
        OCRDocument ocrDocument = new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new OCRFrame(0, 0, "MySQL")
                )
        );

        byte[] ocrBytes =
                objectMapper.writeValueAsBytes(ocrDocument);

        StorageObjectInfo ocrInfo = new StorageObjectInfo(
                "analysis/100/ocr/2/test.json",
                "b".repeat(64),
                ocrBytes.length
        );

        // 模拟历史 ASR 产物发生变化
        String oldFingerprint = expectedContextFingerprint(
                "c".repeat(64),
                ocrInfo.sha256()
        );

        String currentFingerprint = expectedContextFingerprint(
                transcriptInfo.sha256(),
                ocrInfo.sha256()
        );

        assertNotEquals(oldFingerprint, currentFingerprint);

        AnalysisTask task = createContextTestTask();

        task.setResultJson(
                objectMapper.writeValueAsString(
                        new VideoSummary(
                                "旧视频摘要",
                                List.of("旧关键词"),
                                List.of("旧知识点")
                        )
                )
        );

        AnalysisTaskStageRecord stageRecord =
                createContextTestStage();

        stageRecord.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stageRecord.setExecutionVersion(OLD_STAGE_VERSION);
        stageRecord.setAttemptId(OLD_ATTEMPT_ID);
        stageRecord.setInputFingerprint(oldFingerprint);

        // 模拟历史成功结果失效
        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                EXECUTION_VERSION,
                OLD_STAGE_VERSION,
                OLD_ATTEMPT_ID
        )).thenReturn(1);

        mockClaimLlmStage();

        // 模拟读取两种产物
        when(objectStorageService.download(
                transcriptInfo.objectKey()
        )).thenReturn(
                new ByteArrayInputStream(transcriptBytes)
        );

        when(objectStorageService.download(
                ocrInfo.objectKey()
        )).thenReturn(
                new ByteArrayInputStream(ocrBytes)
        );

        String expectedContext = """
            [00:00:00.000 - 00:00:30.000]
            语音：
            学习Java

            画面文字：
            [00:00:00.000] MySQL
            """.stripTrailing();

        when(llmService.summarize(expectedContext))
                .thenReturn(expectedSummary);

        VideoSummary actualSummary =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        task,
                        transcriptInfo,
                        ocrInfo,
                        EXECUTION_VERSION,
                        stageRecord
                );

        assertEquals(expectedSummary, actualSummary);

        // 验证旧阶段被作废
        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                EXECUTION_VERSION,
                OLD_STAGE_VERSION,
                OLD_ATTEMPT_ID
        );

        // 验证 LLM 确实重新分析
        verify(llmService).summarize(expectedContext);

        String resultJson =
                objectMapper.writeValueAsString(expectedSummary);

        verify(analysisTaskTransactionService).completeLlmStage(
                eq(TASK_ID),
                eq(EXECUTION_VERSION),
                anyString(),
                eq(currentFingerprint),
                eq(resultJson)
        );
    }


    /**
     * TEST-04C-03
     * 输入指纹具有确定性
     */
    @Test
    void shouldGenerateDeterministicFingerprint() {

        // 1. 准备第一组参数
        Map<String, String> first = new LinkedHashMap<>();

        first.put("sourceSha256", TRANSCRIPT_SHA256);
        first.put("provider", "siliconFlow");
        first.put("baseUrl", BASE_URL);
        first.put("llmModel", LLM_MODEL);
        first.put("promptVersion", "video-summary-v1");
        first.put("schemaVersion", "video-summary-v1");

        // 2. 准备相同内容，但顺序不同
        Map<String, String> second = new LinkedHashMap<>();

        second.put("schemaVersion", "video-summary-v1");
        second.put("llmModel", LLM_MODEL);
        second.put("sourceSha256", TRANSCRIPT_SHA256);
        second.put("promptVersion", "video-summary-v1");
        second.put("provider", "siliconFlow");
        second.put("baseUrl", BASE_URL);

        // 3. 计算指纹
        String firstFingerprint =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "generateInputFingerprint",
                        first
                );

        String secondFingerprint =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "generateInputFingerprint",
                        second
                );

        // 4. 相同参数必须生成相同指纹
        assertEquals(firstFingerprint, secondFingerprint);

        // 5. 修改Prompt版本
        Map<String, String> changed = new LinkedHashMap<>(first);

        changed.put("promptVersion", "video-summary-v2");

        String changedFingerprint =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "generateInputFingerprint",
                        changed
                );

        // 6. 不同参数必须生成不同指纹
        assertNotEquals(firstFingerprint, changedFingerprint);
    }


    /**
     * 独立计算预期LLM指纹，避免直接使用被测方法生成预期值
     */
    private String expectedLlmFingerprint(
            String sourceSha256,
            String promptVersion
    ) throws Exception {

        Map<String, String> parameters = new TreeMap<>();

        parameters.put("sourceSha256", sourceSha256);
        parameters.put("provider", "siliconFlow");
        parameters.put("baseUrl", BASE_URL);
        parameters.put("llmModel", LLM_MODEL);
        parameters.put("promptVersion", promptVersion);
        parameters.put("schemaVersion", "video-summary-v1");

        byte[] jsonBytes =
                objectMapper.writeValueAsBytes(parameters);

        MessageDigest digest =
                MessageDigest.getInstance("SHA-256");

        return HexFormat.of().formatHex(
                digest.digest(jsonBytes)
        );
    }

    private String expectedContextFingerprint(
            String transcriptSha256,
            String ocrSha256
    ) throws Exception {

        SiliconFlowProperties config =
                (SiliconFlowProperties) ReflectionTestUtils.getField(
                        worker,
                        "siliconFlowProperties"
                );

        Map<String, String> parameters = Map.ofEntries(
                Map.entry("transcriptSha256", transcriptSha256),
                Map.entry("ocrSha256", ocrSha256),
                Map.entry("provider", "siliconFlow"),
                Map.entry("baseUrl", config.getBaseUrl()),
                Map.entry("llmModel", config.getLlmModel()),
                Map.entry(
                        "llmTemperature",
                        String.valueOf(config.getLlmTemperature())
                ),
                Map.entry(
                        "llmMaxTokens",
                        String.valueOf(config.getLlmMaxTokens())
                ),
                Map.entry("promptVersion", "video-summary-v2"),
                Map.entry("schemaVersion", "video-summary-v1"),
                Map.entry("fusionVersion", "video-context-v1"),
                Map.entry("formatterVersion", "context-formatter-v1")
        );

        byte[] bytes = new ObjectMapper().writeValueAsBytes(
                new TreeMap<>(parameters)
        );

        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(bytes)
        );
    }

    private AnalysisTask createRunningTask() {

        AnalysisTask task = new AnalysisTask();

        task.setId(TASK_ID);
        task.setExecutionVersion(EXECUTION_VERSION);

        return task;
    }

    private AnalysisTaskStageRecord createPendingLlmStage() {

        AnalysisTaskStageRecord stageRecord =
                new AnalysisTaskStageRecord();

        stageRecord.setTaskId(TASK_ID);

        stageRecord.setStageCode(
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode()
        );

        stageRecord.setStatus(
                AnalysisTaskStageStatus.PENDING.getCode()
        );

        stageRecord.setExecutionVersion(EXECUTION_VERSION);

        return stageRecord;
    }

    private void mockClaimLlmStage() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS.getCode()),
                eq(EXECUTION_VERSION),
                anyString()
        )).thenReturn(1);
    }

    @Test
    void shouldExecuteLlmWithStructuredTranscript() throws Exception {

        String objectKey = "analysis/100/asr/2/test.json";

        TranscriptDocument document = new TranscriptDocument(
                TranscriptDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new TranscriptSegment(0, 0, 10000, "学习Java"),
                        new TranscriptSegment(1, 10000, 20000, " "),
                        new TranscriptSegment(2, 20000, 30000, "学习MySQL")
                )
        );

        byte[] jsonBytes = objectMapper.writeValueAsBytes(document);

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                objectKey,
                TRANSCRIPT_SHA256,
                jsonBytes.length
        );

        // 构造合法的空白 OCR 产物
        OCRDocument ocrDocument = new OCRDocument(
                OCRDocument.CURRENT_SCHEMA_VERSION,
                List.of(
                        new OCRFrame(0, 0, "")
                )
        );

        byte[] ocrBytes = objectMapper.writeValueAsBytes(ocrDocument);

        StorageObjectInfo ocrInfo = new StorageObjectInfo(
                "analysis/100/ocr/2/blank.json",
                "b".repeat(64),
                ocrBytes.length
        );

        mockClaimLlmStage();

        when(objectStorageService.download(objectKey))
                .thenReturn(new ByteArrayInputStream(jsonBytes));

        when(objectStorageService.download(ocrInfo.objectKey()))
                .thenReturn(new ByteArrayInputStream(ocrBytes));

        VideoSummary expectedSummary = new VideoSummary(
                "数据库与Java学习",
                List.of("Java", "MySQL"),
                List.of("数据库基础")
        );

        // 新版格式化后的上下文
        String expectedContext = """
            [00:00:00.000 - 00:00:10.000]
            语音：
            学习Java

            [00:00:20.000 - 00:00:30.000]
            语音：
            学习MySQL
            """.stripTrailing();

        when(llmService.summarize(expectedContext))
                .thenReturn(expectedSummary);

        VideoSummary actualSummary = invokeContextLlmStage(
                transcriptInfo,
                ocrInfo
        );

        assertEquals(expectedSummary, actualSummary);

        verify(llmService).summarize(expectedContext);

        ArgumentCaptor<String> attemptIdCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper).claimStage(
                eq(TASK_ID),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS.getCode()),
                eq(EXECUTION_VERSION),
                attemptIdCaptor.capture()
        );

        ArgumentCaptor<String> fingerprintCaptor =
                ArgumentCaptor.forClass(String.class);

        String expectedResultJson =
                objectMapper.writeValueAsString(expectedSummary);

        verify(analysisTaskTransactionService).completeLlmStage(
                eq(TASK_ID),
                eq(EXECUTION_VERSION),
                eq(attemptIdCaptor.getValue()),
                fingerprintCaptor.capture(),
                eq(expectedResultJson)
        );

        assertTrue(
                fingerprintCaptor.getValue().matches("[a-f0-9]{64}")
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",

            "{\"schemaVersion\":999,\"segments\":[]}",

            "{\"schemaVersion\":1,\"segments\":[]}",

            """
            {
              "schemaVersion":1,
              "segments":[
                {
                  "startMs":0,
                  "endMs":10000,
                  "text":"缺少index"
                }
              ]
            }
            """,

            """
            {
              "schemaVersion":1,
              "segments":[
                {
                  "index":0,
                  "startMs":10000,
                  "endMs":5000,
                  "text":"时间不合法"
                }
              ]
            }
            """,

            "invalid-json"
    })
    void shouldRejectInvalidStructuredTranscript(String json)
            throws Exception {

        String objectKey = "analysis/100/asr/2/invalid.json";

        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                objectKey,
                TRANSCRIPT_SHA256,
                bytes.length
        );

        StorageObjectInfo ocrInfo = createBlankOcrInfo();

        mockClaimLlmStage();

        when(objectStorageService.download(objectKey))
                .thenReturn(new ByteArrayInputStream(bytes));

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> invokeContextLlmStage(
                        transcriptInfo,
                        ocrInfo
                )
        );

        assertEquals(
                ErrorCode.LLM_INVALID_INPUT,
                exception.getErrorCode()
        );

        verifyNoInteractions(llmService);

        // ASR 文档非法时，不应该继续读取 OCR
        verify(objectStorageService, never())
                .download(ocrInfo.objectKey());

        verify(analysisTaskTransactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );

        verify(analysisTaskTransactionService).failStageExecution(
                eq(TASK_ID),
                eq(EXECUTION_VERSION),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                anyString(),
                eq(ErrorCode.LLM_INVALID_INPUT.getCode()),
                eq(ErrorCode.LLM_INVALID_INPUT.getMessage())
        );
    }

    @Test
    void shouldRejectUnsupportedTranscriptFormat() {

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                "analysis/100/asr/2/test.xml",
                TRANSCRIPT_SHA256,
                100L
        );

        StorageObjectInfo ocrInfo = createBlankOcrInfo();

        mockClaimLlmStage();

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> invokeContextLlmStage(
                        transcriptInfo,
                        ocrInfo
                )
        );

        assertEquals(
                ErrorCode.LLM_INVALID_INPUT,
                exception.getErrorCode()
        );

        verifyNoInteractions(
                objectStorageService,
                llmService
        );

        verify(analysisTaskTransactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );

        verify(analysisTaskTransactionService).failStageExecution(
                eq(TASK_ID),
                eq(EXECUTION_VERSION),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                anyString(),
                eq(ErrorCode.LLM_INVALID_INPUT.getCode()),
                eq(ErrorCode.LLM_INVALID_INPUT.getMessage())
        );
    }

    private AnalysisTask createContextTestTask() {

        AnalysisTask task = new AnalysisTask();

        task.setId(TASK_ID);
        task.setExecutionVersion(EXECUTION_VERSION);
        task.setStatus(AnalysisTaskStatus.RUNNING.getCode());

        return task;
    }

    private AnalysisTaskStageRecord createContextTestStage() {

        AnalysisTaskStageRecord stageRecord =
                new AnalysisTaskStageRecord();

        stageRecord.setTaskId(TASK_ID);

        stageRecord.setStageCode(
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode()
        );

        stageRecord.setStatus(
                AnalysisTaskStageStatus.PENDING.getCode()
        );

        stageRecord.setExecutionVersion(0);

        return stageRecord;
    }

    private StorageObjectInfo createBlankOcrInfo() {

        return new StorageObjectInfo(
                "analysis/100/ocr/2/blank.json",
                "b".repeat(64),
                100L
        );
    }

    private VideoSummary invokeContextLlmStage(
            StorageObjectInfo transcriptInfo,
            StorageObjectInfo ocrInfo
    ) {

        return ReflectionTestUtils.invokeMethod(
                worker,
                "executeLlmStage",
                createContextTestTask(),
                transcriptInfo,
                ocrInfo,
                EXECUTION_VERSION,
                createContextTestStage()
        );
    }

}
