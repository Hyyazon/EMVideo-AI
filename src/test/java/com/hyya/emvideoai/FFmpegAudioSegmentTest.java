package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.AudioSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FFmpegAudioSegmentTest {

    @TempDir
    Path tempDir;

    private ProcessExecutor processExecutor;

    private FFmpegService ffmpegService;

    private Path audioPath;

    private Path outputDirectory;

    @BeforeEach
    void setUp() throws IOException {

        processExecutor = mock(ProcessExecutor.class);

        ffmpegService = new FFmpegService(processExecutor);

        audioPath = tempDir.resolve("input.wav");

        Files.write(audioPath, new byte[]{1, 2, 3});

        outputDirectory =
                Files.createDirectory(tempDir.resolve("segments"));
    }

    /**
     * 模拟 FFmpeg 正常执行并生成音频片段及 CSV。
     */
    private void mockSuccessfulExecution(
            String csv,
            String... filenames
    ) {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    Files.writeString(
                            outputDirectory.resolve("segments.csv"),
                            csv
                    );

                    for (String filename : filenames) {
                        Files.write(
                                outputDirectory.resolve(filename),
                                new byte[]{1, 2, 3}
                        );
                    }

                    return new ProcessResult(0, "", "");
                });
    }

    /**
     * 正常切分并解析实际的时间范围。
     */
    @Test
    void shouldSplitAndParseAudioSegments() {

        mockSuccessfulExecution(
                """
                segment-000.wav,0.000000,10.048000
                segment-001.wav,10.048000,20.032000
                segment-002.wav,20.032000,30.000187
                """,
                "segment-000.wav",
                "segment-001.wav",
                "segment-002.wav"
        );

        List<AudioSegment> segments =
                ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                );

        assertEquals(3, segments.size());

        AudioSegment first = segments.get(0);

        assertEquals(0, first.index());
        assertEquals(0L, first.startMs());
        assertEquals(10048L, first.endMs());
        assertEquals(
                outputDirectory.resolve("segment-000.wav"),
                first.audioPath()
        );

        AudioSegment second = segments.get(1);

        assertEquals(1, second.index());
        assertEquals(10048L, second.startMs());
        assertEquals(20032L, second.endMs());

        AudioSegment third = segments.get(2);

        assertEquals(2, third.index());
        assertEquals(20032L, third.startMs());
        assertEquals(30000L, third.endMs());

        verify(processExecutor, times(1))
                .execute(anyList(), anyLong());
    }

    /**
     * 拒绝不存在的音频文件。
     */
    @Test
    void shouldRejectMissingAudio() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.splitAudio(
                        tempDir.resolve("missing.wav"),
                        outputDirectory,
                        10
                )
        );

        verifyNoInteractions(processExecutor);
    }

    /**
     * 拒绝非法切分时长。
     */
    @Test
    void shouldRejectInvalidSegmentSeconds() {

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        0
                )
        );

        verifyNoInteractions(processExecutor);
    }

    /**
     * 拒绝空音频文件。
     */
    @Test
    void shouldRejectEmptyAudio() throws IOException {

        Files.write(audioPath, new byte[0]);

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                )
        );

        verifyNoInteractions(processExecutor);
    }

    /**
     * 拒绝非空输出目录，并验证许可证未泄漏。
     */
    @Test
    void shouldRejectNonEmptyDirectoryWithoutPermitLeak()
            throws IOException {

        Path existingFile =
                outputDirectory.resolve("existing.txt");

        Files.writeString(existingFile, "existing");

        // Semaphore 初始许可证数量为 3。
        // 连续进行 4 次非法请求。
        for (int i = 0; i < 4; i++) {

            assertThrows(
                    IllegalArgumentException.class,
                    () -> ffmpegService.splitAudio(
                            audioPath,
                            outputDirectory,
                            10
                    )
            );
        }

        verifyNoInteractions(processExecutor);

        Files.delete(existingFile);

        mockSuccessfulExecution(
                "segment-000.wav,0,10\n",
                "segment-000.wav"
        );

        List<AudioSegment> segments =
                ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                );

        assertEquals(1, segments.size());
    }

    /**
     * FFmpeg 执行失败时，应抛出业务异常，
     * 且连续失败不会耗尽许可证。
     */
    @Test
    void shouldReleasePermitWhenExecutionFails() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenReturn(
                        new ProcessResult(1, "", "mock failure")
                );

        for (int i = 0; i < 4; i++) {

            BusinessException exception = assertThrows(
                    BusinessException.class,
                    () -> ffmpegService.splitAudio(
                            audioPath,
                            outputDirectory,
                            10
                    )
            );

            assertEquals(
                    ErrorCode.AUDIO_SEGMENT_FAILED,
                    exception.getErrorCode()
            );
        }

        verify(processExecutor, times(4))
                .execute(anyList(), anyLong());
    }

    /**
     * 拒绝非法 CSV 内容。
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "segment-000.wav,0",
            "segment-001.wav,0,10",
            "segment-000.wav,abc,10",
            "segment-000.wav,NaN,10",
            "segment-000.wav,-1,10",
            "segment-000.wav,10,5",
            "segment-000.wav,10,10",
            "segment-000.wav,0,Infinity"
    })
    void shouldRejectInvalidCsv(String csv) {

        mockSuccessfulExecution(
                csv,
                "segment-000.wav"
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                )
        );

        assertEquals(
                ErrorCode.AUDIO_SEGMENT_FAILED,
                exception.getErrorCode()
        );
    }

    /**
     * CSV 引用的音频文件不存在。
     */
    @Test
    void shouldRejectMissingSegmentFile() {

        mockSuccessfulExecution(
                "segment-000.wav,0,10\n"
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                )
        );

        assertEquals(
                ErrorCode.AUDIO_SEGMENT_FAILED,
                exception.getErrorCode()
        );
    }

    /**
     * 拒绝时间范围重叠的片段。
     */
    @Test
    void shouldRejectOverlappingSegments() {

        mockSuccessfulExecution(
                """
                segment-000.wav,0,10
                segment-001.wav,9,20
                """,
                "segment-000.wav",
                "segment-001.wav"
        );

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                )
        );

        assertEquals(
                ErrorCode.AUDIO_SEGMENT_FAILED,
                exception.getErrorCode()
        );
    }
}