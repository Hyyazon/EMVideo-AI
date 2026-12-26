package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.AudioSegment;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.service.ASRService;
import com.hyya.emvideoai.service.impl.SegmentedASRServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SegmentedASRServiceTest {

    @TempDir
    Path tempDir;

    private FFmpegService ffmpegService;

    private ASRService asrService;

    private SegmentedASRServiceImpl segmentedASRService;

    private Path audioPath;

    // 记录业务方法内部创建的临时目录
    private Path segmentDirectory;

    @BeforeEach
    void setUp() throws IOException {

        ffmpegService = mock(FFmpegService.class);

        asrService = mock(ASRService.class);

        segmentedASRService = new SegmentedASRServiceImpl(
                ffmpegService,
                asrService
        );

        audioPath = tempDir.resolve("input.wav");

        Files.write(audioPath, new byte[]{1, 2, 3});
    }

    /**
     * 模拟 FFmpeg 切分三个音频片段。
     */
    private void mockAudioSegments() {

        when(ffmpegService.splitAudio(
                eq(audioPath),
                any(Path.class),
                eq(10)
        )).thenAnswer(invocation -> {

            segmentDirectory = invocation.getArgument(1);

            List<AudioSegment> segments = new ArrayList<>();

            for (int i = 0; i < 3; i++) {

                Path file = segmentDirectory.resolve(
                        "segment-%03d.wav".formatted(i)
                );

                Files.write(file, new byte[]{1, 2, 3});

                segments.add(new AudioSegment(
                        i,
                        file,
                        i * 10000L,
                        (i + 1) * 10000L
                ));
            }

            Files.writeString(
                    segmentDirectory.resolve("segments.csv"),
                    """
                    segment-000.wav,0,10
                    segment-001.wav,10,20
                    segment-002.wav,20,30
                    """
            );

            return segments;
        });
    }

    /**
     * 验证临时目录已删除，但原始音频仍然存在。
     */
    private void assertResourcesCleaned() {

        assertNotNull(segmentDirectory);

        assertFalse(
                Files.exists(segmentDirectory),
                "ASR 临时目录应该被清理"
        );

        assertTrue(
                Files.exists(audioPath),
                "原始音频不应该被删除"
        );
    }

    /**
     * 正常转录三个片段。
     */
    @Test
    void shouldTranscribeAllSegments() {

        mockAudioSegments();

        when(asrService.transcribe(any(Path.class)))
                .thenReturn(
                        "  Java基础  ",
                        "Spring Boot",
                        "RocketMQ"
                );

        List<TranscriptSegment> result =
                segmentedASRService.transcribe(
                        audioPath,
                        10
                );

        assertEquals(3, result.size());

        assertEquals(
                new TranscriptSegment(
                        0, 0L, 10000L, "Java基础"
                ),
                result.get(0)
        );

        assertEquals(
                new TranscriptSegment(
                        1, 10000L, 20000L, "Spring Boot"
                ),
                result.get(1)
        );

        assertEquals(
                new TranscriptSegment(
                        2, 20000L, 30000L, "RocketMQ"
                ),
                result.get(2)
        );

        // 验证调用顺序
        InOrder order = inOrder(asrService);

        order.verify(asrService).transcribe(
                segmentDirectory.resolve("segment-000.wav")
        );

        order.verify(asrService).transcribe(
                segmentDirectory.resolve("segment-001.wav")
        );

        order.verify(asrService).transcribe(
                segmentDirectory.resolve("segment-002.wav")
        );

        order.verifyNoMoreInteractions();

        assertResourcesCleaned();
    }

    /**
     * 单个空文本片段应该被保留。
     */
    @Test
    void shouldKeepBlankSegment() {

        mockAudioSegments();

        when(asrService.transcribe(any(Path.class)))
                .thenReturn("Java基础", "   ", "RocketMQ");

        List<TranscriptSegment> result =
                segmentedASRService.transcribe(
                        audioPath,
                        10
                );

        assertEquals(3, result.size());

        assertEquals("", result.get(1).text());

        assertEquals(10000L, result.get(1).startMs());

        assertEquals(20000L, result.get(1).endMs());

        assertResourcesCleaned();
    }

    /**
     * 所有片段没有有效文本时，整体失败。
     */
    @Test
    void shouldRejectAllBlankSegments() {

        mockAudioSegments();

        when(asrService.transcribe(any(Path.class)))
                .thenReturn("", "   ", "");

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> segmentedASRService.transcribe(
                        audioPath,
                        10
                )
        );

        assertEquals(
                ErrorCode.ASR_REQUEST_FAILED,
                exception.getErrorCode()
        );

        verify(asrService, times(3))
                .transcribe(any(Path.class));

        assertResourcesCleaned();
    }

    /**
     * ASR 返回 null 时，抛出业务异常并停止后续处理。
     */
    @Test
    void shouldRejectNullResponse() {

        mockAudioSegments();

        when(asrService.transcribe(any(Path.class)))
                .thenReturn((String) null);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> segmentedASRService.transcribe(
                        audioPath,
                        10
                )
        );

        assertEquals(
                ErrorCode.ASR_INVALID_RESPONSE,
                exception.getErrorCode()
        );

        verify(asrService, times(1))
                .transcribe(any(Path.class));

        assertResourcesCleaned();
    }

    /**
     * 第二个片段转录失败，应保留原异常并停止后续调用。
     */
    @Test
    void shouldStopWhenSegmentTranscriptionFails() {

        mockAudioSegments();

        BusinessException originalException =
                new BusinessException(
                        ErrorCode.ASR_RATE_LIMITED
                );

        when(asrService.transcribe(any(Path.class)))
                .thenReturn("第一段")
                .thenThrow(originalException);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> segmentedASRService.transcribe(
                        audioPath,
                        10
                )
        );

        // 验证原业务异常没有被重新包装
        assertSame(originalException, exception);

        assertEquals(
                ErrorCode.ASR_RATE_LIMITED,
                exception.getErrorCode()
        );

        // 第二段失败后，不执行第三段
        verify(asrService, times(2))
                .transcribe(any(Path.class));

        assertResourcesCleaned();
    }

    /**
     * FFmpeg 切分中途失败时，
     * 已经生成的部分文件也需要被清理。
     */
    @Test
    void shouldCleanResourcesWhenSplitFails() {

        BusinessException originalException =
                new BusinessException(
                        ErrorCode.AUDIO_SEGMENT_FAILED
                );

        when(ffmpegService.splitAudio(
                eq(audioPath),
                any(Path.class),
                eq(10)
        )).thenAnswer(invocation -> {

            segmentDirectory = invocation.getArgument(1);

            Files.write(
                    segmentDirectory.resolve("partial.wav"),
                    new byte[]{1, 2, 3}
            );

            throw originalException;
        });

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> segmentedASRService.transcribe(
                        audioPath,
                        10
                )
        );

        assertSame(originalException, exception);

        verifyNoInteractions(asrService);

        assertResourcesCleaned();
    }

    /**
     * 非法切分时长。
     */
    @Test
    void shouldRejectInvalidSegmentSeconds() {

        assertThrows(
                IllegalArgumentException.class,
                () -> segmentedASRService.transcribe(
                        audioPath,
                        0
                )
        );

        verifyNoInteractions(ffmpegService, asrService);
    }

    /**
     * 输入文件不存在。
     */
    @Test
    void shouldRejectMissingAudio() {

        assertThrows(
                IllegalArgumentException.class,
                () -> segmentedASRService.transcribe(
                        tempDir.resolve("missing.wav"),
                        10
                )
        );

        verifyNoInteractions(ffmpegService, asrService);
    }
}