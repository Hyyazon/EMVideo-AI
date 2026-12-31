package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.*;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.*;
import com.hyya.emvideoai.support.AnalysisTaskExecutionRegistry;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import com.hyya.emvideoai.support.TranscriptArtifactReader;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerAsrStageTest {

    @Mock
    private AnalysisTaskMapper analysisTaskMapper;

    @Mock
    private MediaMapper mediaMapper;

    @Mock
    private TranscriptArtifactReader transcriptArtifactReader;

    @Mock
    private MediaProcessingService mediaProcessingService;

    @Mock
    private SegmentedASRService segmentedASRService;

    @Mock
    private LLMService llmService;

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
    private SiliconFlowProperties siliconFlowProperties;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AnalysisTaskWorker worker;

    private static final Long TASK_ID = 100L;

    private static final Integer EXECUTION_VERSION = 2;

    private static final Integer OLD_VERSION = 1;

    private static final int ASR_STAGE_CODE =
            AnalysisTaskStageCode.ASR.getCode();

    private static final String BASE_URL =
            "https://api.siliconflow.cn/v1";

    private static final String ASR_MODEL = "test-asr-model";

    private static final String OLD_ATTEMPT_ID = "old-attempt-id";

    private static final String AUDIO_KEY = "analysis/100/audio/1/audio.wav";

    private static final String AUDIO_SHA256 = "test-audio-sha256";

    private static final int SEGMENT_SECONDS = 30;

    private static final byte[] AUDIO_BYTES = {1, 2, 3, 4};

    @BeforeEach
    void setUp() {

        when(siliconFlowProperties.getBaseUrl())
                .thenReturn(BASE_URL);

        when(siliconFlowProperties.getAsrModel())
                .thenReturn(ASR_MODEL);
    }

    private AnalysisTask createTask() {

        AnalysisTask task = new AnalysisTask();

        task.setId(TASK_ID);
        task.setExecutionVersion(EXECUTION_VERSION);

        return task;
    }

    private StorageObjectInfo createAudioInfo() {

        return new StorageObjectInfo(
                AUDIO_KEY,
                AUDIO_SHA256,
                AUDIO_BYTES.length
        );
    }

    private AnalysisTaskStageRecord createPendingStage() {

        AnalysisTaskStageRecord stage = new AnalysisTaskStageRecord();

        stage.setTaskId(TASK_ID);
        stage.setStageCode(ASR_STAGE_CODE);
        stage.setStatus(AnalysisTaskStageStatus.PENDING.getCode());
        stage.setExecutionVersion(EXECUTION_VERSION);

        return stage;
    }

    private AnalysisTaskStageRecord createHistoricalStage(
            String fingerprint,
            String objectKey
    ) {

        AnalysisTaskStageRecord stage = createPendingStage();

        stage.setStatus(AnalysisTaskStageStatus.SUCCESS.getCode());
        stage.setExecutionVersion(OLD_VERSION);
        stage.setAttemptId(OLD_ATTEMPT_ID);
        stage.setInputFingerprint(fingerprint);
        stage.setOutputObjectKey(objectKey);
        stage.setOutputSha256("historical-sha256");
        stage.setOutputSize(200L);

        return stage;
    }

    private List<TranscriptSegment> createSegments() {

        return List.of(
                new TranscriptSegment(
                        0, 0, 30000, "学习Java"
                ),
                new TranscriptSegment(
                        1, 30000, 50000, "学习MySQL"
                )
        );
    }

    private void mockClaimAndDownload() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(ASR_STAGE_CODE),
                eq(EXECUTION_VERSION),
                anyString()
        )).thenReturn(1);

        when(objectStorageService.download(AUDIO_KEY))
                .thenReturn(new ByteArrayInputStream(AUDIO_BYTES));
    }

    private String sha256(byte[] bytes) throws Exception {

        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(bytes)
        );
    }

    /**
     * 独立计算预期指纹
     */
    private String expectedFingerprint(boolean legacy)
            throws Exception {

        Map<String, String> parameters = new TreeMap<>();

        parameters.put("sourceSha256", AUDIO_SHA256);
        parameters.put("provider", "siliconFlow");
        parameters.put("baseUrl", BASE_URL);
        parameters.put("asrModel", ASR_MODEL);

        parameters.put(
                "pipelineVersion",
                legacy ? "asr-v1" : "asr-v2"
        );

        if (!legacy) {

            parameters.put(
                    "schemaVersion",
                    String.valueOf(
                            TranscriptDocument.CURRENT_SCHEMA_VERSION
                    )
            );

            parameters.put(
                    "segmentSeconds",
                    String.valueOf(SEGMENT_SECONDS)
            );

            parameters.put(
                    "audioTimelineVersion",
                    "timeline-v1"
            );
        }

        return sha256(
                objectMapper.writeValueAsBytes(parameters)
        );
    }

    /**
     * 测试1：新任务正常生成JSON
     * 测试2：历史TXT指纹失效后重新生成JSON
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldGenerateJsonArtifact(boolean legacy)
            throws Exception {

        AnalysisTaskStageRecord stage;

        if (legacy) {

            stage = createHistoricalStage(
                    expectedFingerprint(true),
                    "analysis/100/asr/1/old.txt"
            );

            when(analysisTaskStageMapper.invalidateStage(
                    TASK_ID,
                    ASR_STAGE_CODE,
                    EXECUTION_VERSION,
                    OLD_VERSION,
                    OLD_ATTEMPT_ID
            )).thenReturn(1);

        } else {
            stage = createPendingStage();
        }

        mockClaimAndDownload();

        List<TranscriptSegment> segments = createSegments();

        AtomicReference<Path> audioPath = new AtomicReference<>();
        AtomicReference<Path> jsonPath = new AtomicReference<>();

        // 模拟分段ASR
        when(segmentedASRService.transcribe(
                any(Path.class),
                eq(SEGMENT_SECONDS)
        )).thenAnswer(invocation -> {

            Path path = invocation.getArgument(0);

            assertArrayEquals(
                    AUDIO_BYTES,
                    Files.readAllBytes(path)
            );

            audioPath.set(path);

            return segments;
        });

        // 模拟MinIO上传
        when(objectStorageService.uploadWithChecksum(
                anyString(),
                any(Path.class),
                eq("application/json")
        )).thenAnswer(invocation -> {

            String key = invocation.getArgument(0);
            Path path = invocation.getArgument(1);

            jsonPath.set(path);

            assertTrue(key.endsWith(".json"));

            byte[] bytes = Files.readAllBytes(path);

            // 真实反序列化待上传文件
            TranscriptDocument document =
                    objectMapper.readValue(
                            bytes,
                            TranscriptDocument.class
                    );

            assertTrue(TranscriptDocument.isValid(document));

            assertEquals(segments, document.segments());

            assertEquals(
                    "学习Java\n学习MySQL",
                    document.toPlainText()
            );

            // 模拟存储服务返回文件元数据
            return new StorageObjectInfo(
                    key,
                    sha256(bytes),
                    bytes.length
            );
        });

        // 执行ASR阶段
        StorageObjectInfo result =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeAsrStage",
                        createTask(),
                        createAudioInfo(),
                        EXECUTION_VERSION,
                        stage
                );

        assertNotNull(result);

        // 获取本次attemptId
        ArgumentCaptor<String> attemptCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper).claimStage(
                eq(TASK_ID),
                eq(ASR_STAGE_CODE),
                eq(EXECUTION_VERSION),
                attemptCaptor.capture()
        );

        String attemptId = attemptCaptor.getValue();

        assertEquals(
                "analysis/100/asr/2/" + attemptId + ".json",
                result.objectKey()
        );

        // 验证阶段事务提交
        verify(analysisTaskTransactionService).completeAsrStage(
                TASK_ID,
                EXECUTION_VERSION,
                attemptId,
                expectedFingerprint(false),
                result
        );

        if (legacy) {

            verify(analysisTaskStageMapper).invalidateStage(
                    TASK_ID,
                    ASR_STAGE_CODE,
                    EXECUTION_VERSION,
                    OLD_VERSION,
                    OLD_ATTEMPT_ID
            );
        }

        // 指纹不同，不需要检查旧MinIO文件
        verifyNoInteractions(minioClient);

        // 验证临时产物已删除
        assertNotNull(audioPath.get());
        assertNotNull(jsonPath.get());

        assertFalse(Files.exists(audioPath.get()));
        assertFalse(Files.exists(jsonPath.get()));
    }

    /**
     * 测试3：新版JSON历史产物可复用
     */
    @Test
    void shouldReuseHistoricalJsonArtifact() throws Exception {

        String objectKey = "analysis/100/asr/1/old.json";

        AnalysisTaskStageRecord stage = createHistoricalStage(
                expectedFingerprint(false),
                objectKey
        );

        when(minioProperties.getBucket())
                .thenReturn("test-bucket");

        StatObjectResponse response =
                mock(StatObjectResponse.class);

        when(response.size())
                .thenReturn(200L);

        when(response.userMetadata())
                .thenReturn(
                        Map.of("sha256", "historical-sha256")
                );

        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenReturn(response);

        StorageObjectInfo result =
                ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeAsrStage",
                        createTask(),
                        createAudioInfo(),
                        EXECUTION_VERSION,
                        stage
                );

        assertEquals(
                new StorageObjectInfo(
                        objectKey,
                        "historical-sha256",
                        200L
                ),
                result
        );

        // 复用历史结果，不重新调用ASR
        verifyNoInteractions(
                segmentedASRService,
                objectStorageService,
                analysisTaskTransactionService,
                analysisTaskStageMapper
        );
    }

    /**
     * 测试4：非法ASR结果不能上传
     */
    @Test
    void shouldRejectInvalidTranscriptDocument() throws Exception {

        mockClaimAndDownload();

        when(segmentedASRService.transcribe(
                any(Path.class),
                eq(SEGMENT_SECONDS)
        )).thenReturn(List.of());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeAsrStage",
                        createTask(),
                        createAudioInfo(),
                        EXECUTION_VERSION,
                        createPendingStage()
                )
        );

        assertEquals(
                ErrorCode.ASR_INVALID_RESPONSE,
                exception.getErrorCode()
        );

        verify(objectStorageService, never())
                .uploadWithChecksum(
                        anyString(),
                        any(Path.class),
                        anyString()
                );

        verify(analysisTaskTransactionService, never())
                .completeAsrStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        any(StorageObjectInfo.class)
                );

        verify(analysisTaskTransactionService)
                .failStageExecution(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        eq(AnalysisTaskStageCode.ASR),
                        anyString(),
                        eq(ErrorCode.ASR_INVALID_RESPONSE.getCode()),
                        anyString()
                );
    }

    /**
     * 测试5：上传失败后清理临时文件
     */
    @Test
    void shouldCleanTemporaryFilesWhenUploadFails() {

        mockClaimAndDownload();

        AtomicReference<Path> audioPath = new AtomicReference<>();
        AtomicReference<Path> jsonPath = new AtomicReference<>();

        when(segmentedASRService.transcribe(
                any(Path.class),
                eq(SEGMENT_SECONDS)
        )).thenAnswer(invocation -> {

            audioPath.set(invocation.getArgument(0));

            return createSegments();
        });

        when(objectStorageService.uploadWithChecksum(
                anyString(),
                any(Path.class),
                eq("application/json")
        )).thenAnswer(invocation -> {

            jsonPath.set(invocation.getArgument(1));

            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        });

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ReflectionTestUtils.invokeMethod(
                        worker,
                        "executeAsrStage",
                        createTask(),
                        createAudioInfo(),
                        EXECUTION_VERSION,
                        createPendingStage()
                )
        );

        assertEquals(
                ErrorCode.STORAGE_ERROR,
                exception.getErrorCode()
        );

        assertNotNull(audioPath.get());
        assertNotNull(jsonPath.get());

        assertFalse(Files.exists(audioPath.get()));
        assertFalse(Files.exists(jsonPath.get()));

        verify(analysisTaskTransactionService, never())
                .completeAsrStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        any(StorageObjectInfo.class)
                );

        verify(analysisTaskTransactionService)
                .failStageExecution(
                        eq(TASK_ID),
                        eq(EXECUTION_VERSION),
                        eq(AnalysisTaskStageCode.ASR),
                        anyString(),
                        eq(ErrorCode.STORAGE_ERROR.getCode()),
                        anyString()
                );
    }
}