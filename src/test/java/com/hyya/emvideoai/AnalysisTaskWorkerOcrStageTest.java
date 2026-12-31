package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.config.MinioProperties;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.OCRDocument;
import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.StorageObjectInfo;
import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import com.hyya.emvideoai.domain.pojo.AnalysisTaskStageRecord;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.AnalysisTaskStageCode;
import com.hyya.emvideoai.enums.AnalysisTaskStageStatus;
import com.hyya.emvideoai.enums.AnalysisTaskStatus;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.exception.TaskExecutionLostException;
import com.hyya.emvideoai.mapper.AnalysisTaskStageMapper;
import com.hyya.emvideoai.scheduler.AnalysisTaskWorker;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.service.VideoOCRService;
import com.hyya.emvideoai.support.AnalysisTaskTransactionService;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.ErrorResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AnalysisTaskWorkerOcrStageTest {

    private static final Long TASK_ID = 1001L;
    private static final Integer VERSION = 2;
    private static final int OCR_CODE =
            AnalysisTaskStageCode.OCR.getCode();

    private static final String SOURCE_KEY = "media/test.mp4";
    private static final String SOURCE_SHA256 = "a".repeat(64);

    private static final String OLD_KEY =
            "analysis/1001/ocr/1/old-attempt.json";

    private static final String OLD_SHA256 = "b".repeat(64);
    private static final String OLD_ATTEMPT_ID = "old-attempt";

    @Mock
    private AnalysisTaskStageMapper analysisTaskStageMapper;

    @Mock
    private AnalysisTaskTransactionService transactionService;

    @Mock
    private ObjectStorageService objectStorageService;

    @Mock
    private VideoOCRService videoOCRService;

    @Mock
    private MinioClient minioClient;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @Spy
    private SiliconFlowProperties siliconFlowProperties =
            new SiliconFlowProperties();

    @Spy
    private MinioProperties properties = new MinioProperties();

    @InjectMocks
    private AnalysisTaskWorker worker;

    private AnalysisTask task;
    private Media media;
    private AnalysisTaskStageRecord stageRecord;

    private Path tempVideo;
    private Path tempJson;

    private boolean downloadStreamClosed;

    @BeforeEach
    void setUp() {

        siliconFlowProperties.setBaseUrl(
                "https://test.example.com/v1"
        );
        siliconFlowProperties.setOcrModel(
                "deepseek-ai/DeepSeek-OCR"
        );
        siliconFlowProperties.setOcrMaxTokens(4096);

        properties.setBucket("emvideo");

        ReflectionTestUtils.setField(
                worker,
                "ffmpegVersion",
                "8.1.2"
        );

        task = new AnalysisTask();
        task.setId(TASK_ID);
        task.setMediaId(10L);
        task.setExecutionVersion(VERSION);
        task.setStatus(
                AnalysisTaskStatus.RUNNING.getCode()
        );

        media = new Media();
        media.setId(10L);
        media.setObjectKey(SOURCE_KEY);
        media.setFileHash(SOURCE_SHA256);

        stageRecord = new AnalysisTaskStageRecord();
        stageRecord.setTaskId(TASK_ID);
        stageRecord.setStageCode(OCR_CODE);
        stageRecord.setExecutionVersion(0);
        stageRecord.setAttemptCount(0);
        stageRecord.setStatus(
                AnalysisTaskStageStatus.PENDING.getCode()
        );

        downloadStreamClosed = false;
    }

    /**
     * 调用 Worker 中的私有 OCR 阶段方法
     */
    private StorageObjectInfo executeOcrStage() {

        return ReflectionTestUtils.invokeMethod(
                worker,
                "executeOcrStage",
                task,
                media,
                VERSION,
                stageRecord
        );
    }

    /**
     * 独立计算预期输入指纹
     */
    private String expectedFingerprint() throws Exception {

        Map<String, String> parameters = Map.of(
                "sourceSha256", SOURCE_SHA256,
                "provider", "siliconFlow",
                "baseUrl", "https://test.example.com/v1",
                "ocrModel", "deepseek-ai/DeepSeek-OCR",
                "ocrMaxTokens", "4096",
                "ffmpegVersion", "8.1.2",
                "intervalSeconds", "5",
                "promptVersion", "ocr-prompt-v1",
                "pipelineVersion", "video-ocr-v1",
                "schemaVersion",
                String.valueOf(OCRDocument.CURRENT_SCHEMA_VERSION)
        );

        byte[] bytes = objectMapper.writeValueAsBytes(
                new TreeMap<>(parameters)
        );

        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256")
                        .digest(bytes)
        );
    }

    /**
     * 模拟阶段抢占成功
     */
    private void mockClaimSuccess() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(OCR_CODE),
                eq(VERSION),
                anyString()
        )).thenReturn(1);
    }

    /**
     * 模拟视频下载及 OCR 识别
     */
    private void mockDownloadAndRecognize(
            List<OCRFrame> frames
    ) throws Exception {

        ByteArrayInputStream stream =
                new ByteArrayInputStream(
                        new byte[]{1, 2, 3, 4}
                ) {
                    @Override
                    public void close() throws IOException {
                        downloadStreamClosed = true;
                        super.close();
                    }
                };

        when(objectStorageService.download(SOURCE_KEY))
                .thenReturn(stream);

        when(videoOCRService.recognize(
                any(Path.class),
                eq(5)
        )).thenAnswer(invocation -> {

            tempVideo = invocation.getArgument(0);

            assertTrue(Files.isRegularFile(tempVideo));
            assertEquals(4, Files.size(tempVideo));

            // OCR 开始前，下载流应该已经关闭
            assertTrue(downloadStreamClosed);

            return frames;
        });
    }

    /**
     * 模拟 JSON 文件上传成功
     */
    private void mockUploadSuccess(
            List<OCRFrame> expectedFrames
    ) throws Exception {

        when(objectStorageService.uploadWithChecksum(
                anyString(),
                any(Path.class),
                eq("application/json")
        )).thenAnswer(invocation -> {

            String objectKey = invocation.getArgument(0);
            tempJson = invocation.getArgument(1);

            assertTrue(Files.isRegularFile(tempJson));

            // 使用真实 ObjectMapper 验证上传的 JSON
            OCRDocument document = objectMapper.readValue(
                    tempJson.toFile(),
                    OCRDocument.class
            );

            assertTrue(OCRDocument.isValid(document));
            assertEquals(expectedFrames, document.frames());

            byte[] bytes = Files.readAllBytes(tempJson);

            String sha256 = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(bytes)
            );

            return new StorageObjectInfo(
                    objectKey,
                    sha256,
                    bytes.length
            );
        });
    }

    /**
     * 构造历史成功阶段记录
     */
    private void prepareHistoricalSuccess(
            String fingerprint
    ) {

        stageRecord.setStatus(
                AnalysisTaskStageStatus.SUCCESS.getCode()
        );

        stageRecord.setExecutionVersion(1);
        stageRecord.setAttemptCount(1);
        stageRecord.setAttemptId(OLD_ATTEMPT_ID);

        stageRecord.setInputFingerprint(fingerprint);
        stageRecord.setOutputObjectKey(OLD_KEY);
        stageRecord.setOutputSha256(OLD_SHA256);
        stageRecord.setOutputSize(1024L);
    }

    private List<OCRFrame> normalFrames() {

        return List.of(
                new OCRFrame(0, 0, "MySQL事务"),
                new OCRFrame(1, 5048, "ACID")
        );
    }

    /**
     * 验证临时文件已经被删除
     */
    private void assertTemporaryFilesDeleted() {

        assertNotNull(tempVideo);
        assertFalse(Files.exists(tempVideo));

        assertNotNull(tempJson);
        assertFalse(Files.exists(tempJson));
    }

    /**
     * 1. 正常执行 OCR 阶段
     */
    @Test
    void shouldExecuteOcrStageSuccessfully() throws Exception {

        List<OCRFrame> frames = normalFrames();

        mockClaimSuccess();
        mockDownloadAndRecognize(frames);
        mockUploadSuccess(frames);

        StorageObjectInfo result = executeOcrStage();

        assertNotNull(result);

        ArgumentCaptor<String> attemptCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(analysisTaskStageMapper).claimStage(
                eq(TASK_ID),
                eq(OCR_CODE),
                eq(VERSION),
                attemptCaptor.capture()
        );

        String attemptId = attemptCaptor.getValue();

        assertEquals(
                "analysis/1001/ocr/2/" + attemptId + ".json",
                result.objectKey()
        );

        assertEquals(64, result.sha256().length());
        assertTrue(result.size() > 0);

        String fingerprint = expectedFingerprint();

        verify(transactionService).completeOcrStage(
                TASK_ID,
                VERSION,
                attemptId,
                fingerprint,
                result
        );

        verifyNoMoreInteractions(transactionService);

        assertTrue(downloadStreamClosed);
        assertTemporaryFilesDeleted();
    }

    /**
     * 2. 历史 OCR 结果有效，直接复用
     */
    @Test
    void shouldReuseValidHistoricalOcrResult() throws Exception {

        prepareHistoricalSuccess(expectedFingerprint());

        StatObjectResponse response =
                mock(StatObjectResponse.class);

        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenReturn(response);

        when(response.size()).thenReturn(1024L);

        when(response.userMetadata()).thenReturn(
                Map.of("sha256", OLD_SHA256)
        );

        StorageObjectInfo result = executeOcrStage();

        assertEquals(
                new StorageObjectInfo(
                        OLD_KEY,
                        OLD_SHA256,
                        1024L
                ),
                result
        );

        verifyNoInteractions(
                videoOCRService,
                objectStorageService,
                transactionService,
                analysisTaskStageMapper
        );
    }

    /**
     * 3. 指纹变化，失效旧阶段并重新执行
     */
    @Test
    void shouldReexecuteWhenFingerprintChanged() throws Exception {

        prepareHistoricalSuccess("c".repeat(64));

        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                OCR_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        )).thenReturn(1);

        List<OCRFrame> frames = normalFrames();

        mockClaimSuccess();
        mockDownloadAndRecognize(frames);
        mockUploadSuccess(frames);

        StorageObjectInfo result = executeOcrStage();

        assertNotEquals(OLD_KEY, result.objectKey());

        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                OCR_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        );

        verify(videoOCRService).recognize(
                any(Path.class),
                eq(5)
        );

        String fingerprint = expectedFingerprint();

        verify(transactionService).completeOcrStage(
                eq(TASK_ID),
                eq(VERSION),
                anyString(),
                eq(fingerprint),
                eq(result)
        );

        assertTemporaryFilesDeleted();
    }

    /**
     * 4. 历史 MinIO 对象不存在，重新执行
     */
    @Test
    void shouldReexecuteWhenHistoricalObjectMissing()
            throws Exception {

        prepareHistoricalSuccess(expectedFingerprint());

        ErrorResponseException exception =
                mock(ErrorResponseException.class);

        ErrorResponse errorResponse =
                mock(ErrorResponse.class);

        when(exception.errorResponse())
                .thenReturn(errorResponse);

        when(errorResponse.code())
                .thenReturn("NoSuchKey");

        when(minioClient.statObject(any(StatObjectArgs.class)))
                .thenThrow(exception);

        when(analysisTaskStageMapper.invalidateStage(
                TASK_ID,
                OCR_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        )).thenReturn(1);

        List<OCRFrame> frames = normalFrames();

        mockClaimSuccess();
        mockDownloadAndRecognize(frames);
        mockUploadSuccess(frames);

        StorageObjectInfo result = executeOcrStage();

        assertNotEquals(OLD_KEY, result.objectKey());

        verify(analysisTaskStageMapper).invalidateStage(
                TASK_ID,
                OCR_CODE,
                VERSION,
                1,
                OLD_ATTEMPT_ID
        );

        verify(videoOCRService).recognize(
                any(Path.class),
                eq(5)
        );

        assertTemporaryFilesDeleted();
    }

    /**
     * 5. 抢占失败，不执行 OCR
     */
    @Test
    void shouldStopWhenClaimFailed() {

        when(analysisTaskStageMapper.claimStage(
                eq(TASK_ID),
                eq(OCR_CODE),
                eq(VERSION),
                anyString()
        )).thenReturn(0);

        assertThrows(
                TaskExecutionLostException.class,
                this::executeOcrStage
        );

        verifyNoInteractions(
                videoOCRService,
                objectStorageService,
                transactionService
        );
    }

    /**
     * 6. OCR 返回非法文档，不允许上传
     */
    @Test
    void shouldRejectInvalidOcrDocument() throws Exception {

        mockClaimSuccess();
        mockDownloadAndRecognize(List.of());

        BusinessException exception = assertThrows(
                BusinessException.class,
                this::executeOcrStage
        );

        assertEquals(
                ErrorCode.OCR_INVALID_RESPONSE,
                exception.getErrorCode()
        );

        verify(objectStorageService, never())
                .uploadWithChecksum(
                        anyString(),
                        any(Path.class),
                        anyString()
                );

        verify(transactionService).failStageExecution(
                eq(TASK_ID),
                eq(VERSION),
                eq(AnalysisTaskStageCode.OCR),
                anyString(),
                eq(ErrorCode.OCR_INVALID_RESPONSE.getCode()),
                eq(ErrorCode.OCR_INVALID_RESPONSE.getMessage())
        );

        verify(transactionService, never())
                .completeOcrStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        any(StorageObjectInfo.class)
                );

        assertNotNull(tempVideo);
        assertFalse(Files.exists(tempVideo));
    }

    /**
     * 7. 无文字视频仍然可以成功完成 OCR
     */
    @Test
    void shouldAcceptAllBlankOcrFrames() throws Exception {

        List<OCRFrame> frames = List.of(
                new OCRFrame(0, 0, ""),
                new OCRFrame(1, 5000, "")
        );

        mockClaimSuccess();
        mockDownloadAndRecognize(frames);
        mockUploadSuccess(frames);

        StorageObjectInfo result = executeOcrStage();

        assertNotNull(result);

        String fingerprint = expectedFingerprint();

        verify(transactionService).completeOcrStage(
                eq(TASK_ID),
                eq(VERSION),
                anyString(),
                eq(fingerprint),
                eq(result)
        );

        assertTemporaryFilesDeleted();
    }

    /**
     * 8. MinIO 上传失败，标记阶段失败
     */
    @Test
    void shouldFailStageWhenUploadFailed() throws Exception {

        mockClaimSuccess();
        mockDownloadAndRecognize(normalFrames());

        when(objectStorageService.uploadWithChecksum(
                anyString(),
                any(Path.class),
                eq("application/json")
        )).thenAnswer(invocation -> {

            tempJson = invocation.getArgument(1);

            throw new BusinessException(
                    ErrorCode.STORAGE_ERROR
            );
        });

        BusinessException exception = assertThrows(
                BusinessException.class,
                this::executeOcrStage
        );

        assertEquals(
                ErrorCode.STORAGE_ERROR,
                exception.getErrorCode()
        );

        verify(transactionService).failStageExecution(
                eq(TASK_ID),
                eq(VERSION),
                eq(AnalysisTaskStageCode.OCR),
                anyString(),
                eq(ErrorCode.STORAGE_ERROR.getCode()),
                eq(ErrorCode.STORAGE_ERROR.getMessage())
        );

        verify(transactionService, never())
                .completeOcrStage(
                        anyLong(),
                        anyInt(),
                        anyString(),
                        anyString(),
                        any(StorageObjectInfo.class)
                );

        assertTemporaryFilesDeleted();
    }

    /**
     * 9. 提交阶段结果时失去执行权
     */
    @Test
    void shouldNotMarkFailedWhenExecutionLost()
            throws Exception {

        List<OCRFrame> frames = normalFrames();

        mockClaimSuccess();
        mockDownloadAndRecognize(frames);
        mockUploadSuccess(frames);

        doThrow(new TaskExecutionLostException(
                "任务执行权丢失"
        )).when(transactionService).completeOcrStage(
                eq(TASK_ID),
                eq(VERSION),
                anyString(),
                anyString(),
                any(StorageObjectInfo.class)
        );

        assertThrows(
                TaskExecutionLostException.class,
                this::executeOcrStage
        );

        // 失去执行权后，不能覆盖新线程的状态
        verify(transactionService, never())
                .failStageExecution(
                        anyLong(),
                        anyInt(),
                        any(AnalysisTaskStageCode.class),
                        anyString(),
                        anyInt(),
                        anyString()
                );

        assertTemporaryFilesDeleted();
    }

    /**
     * 10. 拒绝未来版本的阶段记录
     */
    @Test
    void shouldRejectFutureStageVersion() throws Exception {

        prepareHistoricalSuccess(expectedFingerprint());
        stageRecord.setExecutionVersion(VERSION + 1);

        BusinessException exception = assertThrows(
                BusinessException.class,
                this::executeOcrStage
        );

        assertEquals(
                ErrorCode.INTERNAL_SERVER_ERROR,
                exception.getErrorCode()
        );

        verifyNoInteractions(
                analysisTaskStageMapper,
                videoOCRService,
                objectStorageService,
                transactionService,
                minioClient
        );
    }

    /**
     * 11. 当前版本已经成功但指纹不匹配，
     * 不允许失效或重新执行
     */
    @Test
    void shouldNotInvalidateCurrentSuccessfulStage() {

        prepareHistoricalSuccess("c".repeat(64));
        stageRecord.setExecutionVersion(VERSION);

        BusinessException exception = assertThrows(
                BusinessException.class,
                this::executeOcrStage
        );

        assertEquals(
                ErrorCode.INTERNAL_SERVER_ERROR,
                exception.getErrorCode()
        );

        verifyNoInteractions(
                analysisTaskStageMapper,
                videoOCRService,
                objectStorageService,
                transactionService
        );

    }

}