package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.*;
import com.hyya.emvideoai.support.AnalysisTaskExecutionRegistry;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;

import com.hyya.emvideoai.support.TranscriptArtifactReader;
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
                )
        );

    }


    /**
     * TEST-04C-01
     * 历史LLM结果可以复用
     */
    @Test
    void shouldReuseHistoricalLlmResult() throws Exception {

        // 1. 准备历史结果
        VideoSummary expectedSummary = new VideoSummary(
                "这是历史视频摘要",
                List.of("Java", "Spring"),
                List.of("IOC", "DI")
        );

        String resultJson =
                objectMapper.writeValueAsString(expectedSummary);

        // 2. 计算本轮预期指纹
        String fingerprint = expectedLlmFingerprint(
                TRANSCRIPT_SHA256,
                "video-summary-v1"
        );

        // 3. 准备任务
        AnalysisTask task = mock(AnalysisTask.class);

        when(task.getId()).thenReturn(TASK_ID);

        when(task.getExecutionVersion())
                .thenReturn(EXECUTION_VERSION);

        when(task.getResultJson())
                .thenReturn(resultJson);

        // 4. 准备历史阶段记录
        AnalysisTaskStageRecord stageRecord =
                mock(AnalysisTaskStageRecord.class);

        when(stageRecord.getTaskId()).thenReturn(TASK_ID);

        when(stageRecord.getStageCode())
                .thenReturn(AnalysisTaskStageCode.LLM_ANALYSIS.getCode());

        when(stageRecord.getStatus())
                .thenReturn(AnalysisTaskStageStatus.SUCCESS.getCode());

        when(stageRecord.getExecutionVersion())
                .thenReturn(OLD_STAGE_VERSION);

        when(stageRecord.getAttemptId())
                .thenReturn(OLD_ATTEMPT_ID);

        when(stageRecord.getInputFingerprint())
                .thenReturn(fingerprint);

        // 5. 准备转录文件信息
        StorageObjectInfo transcriptInfo =
                new StorageObjectInfo(
                        TRANSCRIPT_OBJECT_KEY,
                        TRANSCRIPT_SHA256,
                        100L
                );

        // 6. 调用真正的Worker私有方法
        VideoSummary actualSummary =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        task,
                        transcriptInfo,
                        EXECUTION_VERSION,
                        stageRecord
                );

        // 7. 验证返回结果
        assertEquals(expectedSummary, actualSummary);

        // 8. 验证历史结果复用提交
        verify(analysisTaskTransactionService)
                .completeLlmStageByReuse(
                        TASK_ID,
                        EXECUTION_VERSION,
                        OLD_STAGE_VERSION,
                        OLD_ATTEMPT_ID,
                        fingerprint,
                        resultJson
                );

        // 9. 验证没有调用LLM，也没有下载TXT
        verifyNoInteractions(
                llmService,
                objectStorageService,
                analysisTaskStageMapper
        );
    }


    /**
     * TEST-04C-02
     * 历史LLM结果指纹不匹配，需要重新执行
     */
    @Test
    void shouldReExecuteLlmWhenFingerprintChanges() throws Exception {

        // 1. 准备历史结果
        VideoSummary oldSummary = new VideoSummary(
                "旧摘要",
                List.of("旧关键词"),
                List.of("旧知识点")
        );

        String oldResultJson =
                objectMapper.writeValueAsString(oldSummary);

        // 2. 计算当前指纹
        String currentFingerprint = expectedLlmFingerprint(
                TRANSCRIPT_SHA256,
                "video-summary-v1"
        );

        // 3. 准备任务
        AnalysisTask task = new AnalysisTask();
        task.setId(TASK_ID);
        task.setExecutionVersion(EXECUTION_VERSION);
        task.setResultJson(oldResultJson);

        // 4. 准备历史阶段记录
        AnalysisTaskStageRecord stageRecord =
                mock(AnalysisTaskStageRecord.class);

        when(stageRecord.getTaskId()).thenReturn(TASK_ID);

        when(stageRecord.getStageCode())
                .thenReturn(AnalysisTaskStageCode.LLM_ANALYSIS.getCode());

        when(stageRecord.getStatus())
                .thenReturn(AnalysisTaskStageStatus.SUCCESS.getCode());

        when(stageRecord.getExecutionVersion())
                .thenReturn(OLD_STAGE_VERSION);

        when(stageRecord.getAttemptId())
                .thenReturn(OLD_ATTEMPT_ID);

        // 故意设置不同的历史指纹
        when(stageRecord.getInputFingerprint())
                .thenReturn("old-fingerprint");

        // 5. 模拟阶段失效成功
        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                EXECUTION_VERSION,
                OLD_STAGE_VERSION,
                OLD_ATTEMPT_ID
        )).thenReturn(1);

        // 6. 模拟获取阶段执行权成功
        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS.getCode()),
                eq(EXECUTION_VERSION),
                anyString()
        )).thenReturn(1);

        // 7. 模拟MinIO下载TXT
        String transcript = "这是一段用于测试的视频转录文本";

        when(objectStorageService.download(TRANSCRIPT_OBJECT_KEY))
                .thenReturn(
                        new ByteArrayInputStream(
                                transcript.getBytes(StandardCharsets.UTF_8)
                        )
                );

        // 8. 模拟LLM返回新结果
        VideoSummary newSummary = new VideoSummary(
                "这是重新生成的视频摘要",
                List.of("Java", "Redis"),
                List.of("缓存", "数据库")
        );

        when(llmService.summarize(transcript))
                .thenReturn(newSummary);

        StorageObjectInfo transcriptInfo =
                new StorageObjectInfo(
                        TRANSCRIPT_OBJECT_KEY,
                        TRANSCRIPT_SHA256,
                        100L
                );

        // 9. 执行Worker
        VideoSummary actualSummary =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        task,
                        transcriptInfo,
                        EXECUTION_VERSION,
                        stageRecord
                );

        // 10. 验证结果
        assertEquals(newSummary, actualSummary);

        // 11. 验证历史阶段失效
        verify(analysisTaskStageMapper)
                .invalidateStage(
                        TASK_ID,
                        AnalysisTaskStageCode.LLM_ANALYSIS.getCode(),
                        EXECUTION_VERSION,
                        OLD_STAGE_VERSION,
                        OLD_ATTEMPT_ID
                );

        // 12. 验证获取新的执行权
        ArgumentCaptor<String> attemptIdCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper)
                .claimStage(
                        eq(TASK_ID),
                        eq(AnalysisTaskStageCode.LLM_ANALYSIS.getCode()),
                        eq(EXECUTION_VERSION),
                        attemptIdCaptor.capture()
                );

        String newAttemptId = attemptIdCaptor.getValue();

        assertNotEquals(OLD_ATTEMPT_ID, newAttemptId);

        // 13. 验证调用LLM
        verify(llmService).summarize(transcript);

        // 14. 验证提交阶段成功
        verify(analysisTaskTransactionService)
                .completeLlmStage(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        eq(newAttemptId),
                        eq(currentFingerprint),
                        anyString()
                );

        // 15. 验证没有走历史结果复用
        verify(analysisTaskTransactionService, never())
                .completeLlmStageByReuse(
                        anyLong(),
                        anyInt(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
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

        // 1. 构造新版JSON产物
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

        // 2. 模拟阶段抢占成功
        mockClaimLlmStage();

        // 3. 模拟下载JSON
        when(objectStorageService.download(objectKey))
                .thenReturn(new ByteArrayInputStream(jsonBytes));

        // 4. 模拟LLM返回摘要
        VideoSummary expectedSummary = new VideoSummary(
                "数据库与Java学习",
                List.of("Java", "MySQL"),
                List.of("数据库基础")
        );

        String expectedTranscript = "学习Java\n学习MySQL";

        when(llmService.summarize(expectedTranscript))
                .thenReturn(expectedSummary);

        // 5. 执行LLM阶段
        VideoSummary actualSummary = ReflectionTestUtils.invokeMethod(
                worker,
                "executeLlmStage",
                createRunningTask(),
                transcriptInfo,
                EXECUTION_VERSION,
                createPendingLlmStage()
        );

        // 6. 验证结果
        assertEquals(expectedSummary, actualSummary);

        verify(llmService).summarize(expectedTranscript);

        // 7. 捕获阶段执行attemptId
        ArgumentCaptor<String> attemptIdCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper).claimStage(
                eq(TASK_ID),
                eq(AnalysisTaskStageCode.LLM_ANALYSIS.getCode()),
                eq(EXECUTION_VERSION),
                attemptIdCaptor.capture()
        );

        // 8. 验证摘要和事务提交
        verify(analysisTaskTransactionService).completeLlmStage(
                TASK_ID,
                EXECUTION_VERSION,
                attemptIdCaptor.getValue(),
                expectedLlmFingerprint(
                        TRANSCRIPT_SHA256, "video-summary-v1"
                ),
                objectMapper.writeValueAsString(expectedSummary)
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
    void shouldRejectInvalidStructuredTranscript(String json) {

        String objectKey = "analysis/100/asr/2/invalid.json";

        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                objectKey,
                TRANSCRIPT_SHA256,
                bytes.length
        );

        mockClaimLlmStage();

        when(objectStorageService.download(objectKey))
                .thenReturn(new ByteArrayInputStream(bytes));

        // 应当执行失败
        assertThrows(
                RuntimeException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        createRunningTask(),
                        transcriptInfo,
                        EXECUTION_VERSION,
                        createPendingLlmStage()
                )
        );

        // 不允许调用真实LLM
        verifyNoInteractions(llmService);

        // 不允许标记阶段成功
        verify(analysisTaskTransactionService, never())
                .completeLlmStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        anyString()
                );

        // 必须处理阶段失败
        verify(analysisTaskTransactionService)
                .failStageExecution(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        eq(AnalysisTaskStageCode.LLM_ANALYSIS),
                        anyString(),
                        anyInt(),
                        anyString()
                );
    }

    @Test
    void shouldRejectUnsupportedTranscriptFormat() {

        StorageObjectInfo transcriptInfo = new StorageObjectInfo(
                "analysis/100/asr/2/test.xml",
                TRANSCRIPT_SHA256,
                100L
        );

        mockClaimLlmStage();

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeLlmStage",
                        createRunningTask(),
                        transcriptInfo,
                        EXECUTION_VERSION,
                        createPendingLlmStage()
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
    }

}
