package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.VideoFrame;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.service.OCRService;
import com.hyya.emvideoai.service.impl.VideoOCRServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VideoOCRServiceTest {

    @TempDir
    Path tempDirectory;

    private Path videoPath;

    private Path capturedFrameDirectory;

    private FFmpegService ffmpegService;

    private OCRService ocrService;

    private VideoOCRServiceImpl videoOCRService;

    @BeforeEach
    void setUp() throws IOException {

        ffmpegService = mock(FFmpegService.class);

        ocrService = mock(OCRService.class);

        videoOCRService = new VideoOCRServiceImpl(
                ffmpegService,
                ocrService
        );

        videoPath = tempDirectory.resolve("test.mp4");

        Files.write(videoPath, new byte[]{1, 2, 3});
    }

    /**
     * 模拟FFmpeg提取指定数量的视频帧
     */
    private void mockExtractFrames(int count) {

        when(ffmpegService.extractFrames(
                eq(videoPath),
                any(Path.class),
                eq(5)
        )).thenAnswer(invocation -> {

            capturedFrameDirectory =
                    invocation.getArgument(1);

            assertTrue(
                    Files.isDirectory(capturedFrameDirectory)
            );

            List<VideoFrame> frames = new ArrayList<>();

            for (int i = 0; i < count; i++) {

                Path imagePath = capturedFrameDirectory.resolve(
                        String.format(
                                Locale.ROOT,
                                "frame-%03d.jpg",
                                i
                        )
                );

                Files.write(imagePath, new byte[]{1, 2, 3});

                frames.add(
                        new VideoFrame(
                                i,
                                imagePath,
                                i * 5048L
                        )
                );
            }

            return frames;
        });
    }

    /**
     * 校验临时目录已被清理
     */
    private void assertTempDirectoryCleaned() {

        assertNotNull(capturedFrameDirectory);

        assertTrue(
                Files.notExists(capturedFrameDirectory),
                "临时目录未被清理：" + capturedFrameDirectory
        );

        // 原始视频不能被误删
        assertTrue(Files.isRegularFile(videoPath));
    }

    /**
     * 1. 正常识别多帧，并保留空帧
     */
    @Test
    void shouldRecognizeFramesSuccessfully() {

        mockExtractFrames(3);

        when(ocrService.recognize(any(Path.class)))
                .thenReturn("MySQL事务", "", "ACID特性");

        List<OCRFrame> result =
                videoOCRService.recognize(videoPath, 5);

        assertEquals(
                List.of(
                        new OCRFrame(0, 0L, "MySQL事务"),
                        new OCRFrame(1, 5048L, ""),
                        new OCRFrame(2, 10096L, "ACID特性")
                ),
                result
        );

        // 校验识别顺序
        InOrder inOrder = inOrder(
                ffmpegService,
                ocrService
        );

        inOrder.verify(ffmpegService).extractFrames(
                videoPath,
                capturedFrameDirectory,
                5
        );

        inOrder.verify(ocrService).recognize(
                capturedFrameDirectory.resolve("frame-000.jpg")
        );

        inOrder.verify(ocrService).recognize(
                capturedFrameDirectory.resolve("frame-001.jpg")
        );

        inOrder.verify(ocrService).recognize(
                capturedFrameDirectory.resolve("frame-002.jpg")
        );

        inOrder.verifyNoMoreInteractions();

        assertTempDirectoryCleaned();
    }

    /**
     * 2. 所有图片均没有文字
     */
    @Test
    void shouldAllowAllBlankFrames() {

        mockExtractFrames(3);

        when(ocrService.recognize(any(Path.class)))
                .thenReturn("");

        List<OCRFrame> result =
                videoOCRService.recognize(videoPath, 5);

        assertEquals(3, result.size());

        assertTrue(
                result.stream()
                        .allMatch(frame -> frame.text().isEmpty())
        );

        verify(ocrService, times(3))
                .recognize(any(Path.class));

        assertTempDirectoryCleaned();
    }

    /**
     * 3. 帧数恰好达到上限
     */
    @Test
    void shouldAllowMaximumFrameCount() {

        mockExtractFrames(120);

        when(ocrService.recognize(any(Path.class)))
                .thenReturn("");

        List<OCRFrame> result =
                videoOCRService.recognize(videoPath, 5);

        assertEquals(120, result.size());

        verify(ocrService, times(120))
                .recognize(any(Path.class));

        assertTempDirectoryCleaned();
    }

    /**
     * 4. 帧数超过限制
     */
    @Test
    void shouldRejectExcessiveFrames() {

        mockExtractFrames(121);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 5)
        );

        assertEquals(
                ErrorCode.INVALID_REQUEST,
                exception.getErrorCode()
        );

        // 超限后不能继续调用OCR
        verifyNoInteractions(ocrService);

        assertTempDirectoryCleaned();
    }

    /**
     * 5. OCR返回null
     */
    @Test
    void shouldRejectNullOcrResult() {

        mockExtractFrames(3);

        when(ocrService.recognize(any(Path.class)))
                .thenReturn((String) null);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 5)
        );

        assertEquals(
                ErrorCode.OCR_INVALID_RESPONSE,
                exception.getErrorCode()
        );

        // 第一帧失败后，不能识别剩余两帧
        verify(ocrService, times(1))
                .recognize(any(Path.class));

        assertTempDirectoryCleaned();
    }

    /**
     * 6. OCR中途失败
     */
    @Test
    void shouldStopWhenOcrFails() {

        mockExtractFrames(3);

        BusinessException originalException =
                new BusinessException(
                        ErrorCode.OCR_RATE_LIMITED
                );

        when(ocrService.recognize(any(Path.class)))
                .thenReturn("第一帧识别成功")
                .thenThrow(originalException);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 5)
        );

        // 确认原始异常没有被重新包装
        assertSame(originalException, exception);

        // 第二帧失败，不再执行第三帧
        verify(ocrService, times(2))
                .recognize(any(Path.class));

        assertTempDirectoryCleaned();
    }

    /**
     * 7. FFmpeg提取失败，并产生部分文件
     */
    @Test
    void shouldCleanupWhenFfmpegFails() {

        BusinessException originalException =
                new BusinessException(
                        ErrorCode.VIDEO_FRAME_EXTRACT_FAILED
                );

        when(ffmpegService.extractFrames(
                eq(videoPath),
                any(Path.class),
                eq(5)
        )).thenAnswer(invocation -> {

            capturedFrameDirectory =
                    invocation.getArgument(1);

            // 模拟FFmpeg失败前已经生成部分图片
            Files.write(
                    capturedFrameDirectory.resolve("frame-000.jpg"),
                    new byte[]{1, 2, 3}
            );

            throw originalException;
        });

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 5)
        );

        assertSame(originalException, exception);

        verifyNoInteractions(ocrService);

        assertTempDirectoryCleaned();
    }

    /**
     * 8. FFmpeg返回空列表或null
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRejectMissingFrames(boolean returnNull) {

        when(ffmpegService.extractFrames(
                eq(videoPath),
                any(Path.class),
                eq(5)
        )).thenAnswer(invocation -> {

            capturedFrameDirectory =
                    invocation.getArgument(1);

            return returnNull ? null : List.<VideoFrame>of();
        });

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 5)
        );

        assertEquals(
                ErrorCode.VIDEO_FRAME_EXTRACT_FAILED,
                exception.getErrorCode()
        );

        verifyNoInteractions(ocrService);

        assertTempDirectoryCleaned();
    }

    /**
     * 9. 非法参数
     */
    @Test
    void shouldRejectInvalidArguments() {

        assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(null, 5)
        );

        assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(
                        tempDirectory.resolve("missing.mp4"),
                        5
                )
        );

        assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(
                        tempDirectory,
                        5
                )
        );

        assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, 0)
        );

        assertThrows(
                BusinessException.class,
                () -> videoOCRService.recognize(videoPath, -1)
        );

        verifyNoInteractions(ffmpegService, ocrService);
    }
}