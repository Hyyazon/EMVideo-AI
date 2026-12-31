package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.VideoFrame;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FFmpegVideoFrameTest {

    @TempDir
    Path tempDirectory;

    private Path videoPath;

    private Path outputDirectory;

    private ProcessExecutor processExecutor;

    private FFmpegService ffmpegService;

    @BeforeEach
    void setUp() throws IOException {

        processExecutor = mock(ProcessExecutor.class);

        ffmpegService = new FFmpegService(processExecutor);

        // 创建模拟视频文件
        videoPath = tempDirectory.resolve("test.mp4");

        Files.write(videoPath, new byte[]{1, 2, 3});

        // 创建独立输出目录
        outputDirectory = Files.createDirectory(
                tempDirectory.resolve("frames")
        );
    }

    /**
     * 创建模拟图片文件
     */
    private Path createFrame(int index) throws IOException {

        Path framePath = outputDirectory.resolve(
                String.format(
                        Locale.ROOT,
                        "frame-%03d.jpg",
                        index
                )
        );

        Files.write(framePath, new byte[]{1, 2, 3});

        return framePath;
    }

    /**
     * 构造模拟的 FFmpeg showinfo 日志
     */
    private String frameLog(int index, String timestamp) {

        return String.format(
                Locale.ROOT,
                "[Parsed_showinfo_1 @ 000001] "
                        + "n: %d pts: 100 pts_time:%s "
                        + "duration: 512%n",
                index,
                timestamp
        );
    }

    /**
     * 校验视频帧提取失败
     */
    private void assertFrameExtractionFailed() {

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        5
                )
        );

        assertEquals(
                ErrorCode.VIDEO_FRAME_EXTRACT_FAILED,
                exception.getErrorCode()
        );
    }

    /**
     * 1. 正常提取视频帧
     */
    @Test
    void shouldExtractFramesSuccessfully() throws IOException {

        when(processExecutor.execute(
                anyList(),
                anyLong()
        )).thenAnswer(invocation -> {

            List<String> command =
                    invocation.getArgument(0);

            // 校验关键 FFmpeg 参数
            assertEquals("ffmpeg", command.getFirst());

            assertTrue(command.contains("-vf"));
            assertTrue(command.contains("passthrough"));
            assertTrue(command.contains("-start_number"));

            assertTrue(command.contains(
                    "select='isnan(prev_selected_t)"
                            + "+gte(t-prev_selected_t,5)',showinfo"
            ));

            // 模拟 FFmpeg 生成图片
            createFrame(0);
            createFrame(1);
            createFrame(2);

            String stderr =
                    "普通的FFmpeg运行日志\n"
                            + frameLog(0, "0.000")
                            + frameLog(1, "5.048")
                            + frameLog(2, "10.096");

            return new ProcessResult(
                    0,
                    "",
                    stderr
            );
        });

        List<VideoFrame> frames =
                ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        5
                );

        assertEquals(3, frames.size());

        assertEquals(0, frames.get(0).index());
        assertEquals(1, frames.get(1).index());
        assertEquals(2, frames.get(2).index());

        assertEquals(0L, frames.get(0).timestampMs());
        assertEquals(5048L, frames.get(1).timestampMs());
        assertEquals(10096L, frames.get(2).timestampMs());

        assertEquals(
                outputDirectory.resolve("frame-000.jpg")
                        .toAbsolutePath(),
                frames.get(0).imagePath()
        );

        assertTrue(
                Files.isRegularFile(frames.get(1).imagePath())
        );

        verify(processExecutor, times(1))
                .execute(anyList(), anyLong());
    }

    /**
     * 2. 非法参数
     */
    @Test
    void shouldRejectInvalidArguments() throws IOException {

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        null,
                        outputDirectory,
                        5
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        tempDirectory.resolve("missing.mp4"),
                        outputDirectory,
                        5
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        videoPath,
                        null,
                        5
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        videoPath,
                        tempDirectory.resolve("missing-directory"),
                        5
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        0
                )
        );

        Path emptyVideo = Files.createFile(
                tempDirectory.resolve("empty.mp4")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        emptyVideo,
                        outputDirectory,
                        5
                )
        );

        verifyNoInteractions(processExecutor);
    }

    /**
     * 3. 输出目录非空
     */
    @Test
    void shouldRejectNonEmptyOutputDirectory()
            throws IOException {

        createFrame(0);

        assertThrows(
                IllegalArgumentException.class,
                () -> ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        5
                )
        );

        verifyNoInteractions(processExecutor);
    }

    /**
     * 4. FFmpeg 执行失败
     */
    @Test
    void shouldFailWhenProcessExecutionFails() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenReturn(
                        new ProcessResult(
                                1,
                                "",
                                "模拟FFmpeg执行失败"
                        )
                );

        assertFrameExtractionFailed();
    }

    /**
     * 5. 非法帧日志
     */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "普通日志，没有帧信息",
            "[Parsed_showinfo_1 @ test] n: 0",
            "[Parsed_showinfo_1 @ test] n: 1 pts_time:0",
            "[Parsed_showinfo_1 @ test] n: 0 pts_time:-1",
            "[Parsed_showinfo_1 @ test] n: 0 pts_time:NaN",
            "[Parsed_showinfo_1 @ test] n: 0 pts_time:Infinity",
            "[Parsed_showinfo_1 @ test] n: 0 pts_time:abc"
    })
    void shouldRejectInvalidFrameLogs(String stderr) {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    createFrame(0);

                    return new ProcessResult(
                            0,
                            "",
                            stderr
                    );
                });

        assertFrameExtractionFailed();
    }

    /**
     * 6. 帧时间戳倒退
     */
    @Test
    void shouldRejectDecreasingTimestamps() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    createFrame(0);
                    createFrame(1);

                    return new ProcessResult(
                            0,
                            "",
                            frameLog(0, "5.0")
                                    + frameLog(1, "3.0")
                    );
                });

        assertFrameExtractionFailed();
    }

    /**
     * 7. 帧时间戳重复
     */
    @Test
    void shouldRejectDuplicateTimestamps() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    createFrame(0);
                    createFrame(1);

                    return new ProcessResult(
                            0,
                            "",
                            frameLog(0, "5.0")
                                    + frameLog(1, "5.0")
                    );
                });

        assertFrameExtractionFailed();
    }

    /**
     * 8. 日志对应的图片不存在
     */
    @Test
    void shouldRejectMissingFrameFile() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenReturn(
                        new ProcessResult(
                                0,
                                "",
                                frameLog(0, "0")
                        )
                );

        assertFrameExtractionFailed();
    }

    /**
     * 9. 图片文件为空
     */
    @Test
    void shouldRejectEmptyFrameFile() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    Files.createFile(
                            outputDirectory.resolve("frame-000.jpg")
                    );

                    return new ProcessResult(
                            0,
                            "",
                            frameLog(0, "0")
                    );
                });

        assertFrameExtractionFailed();
    }

    /**
     * 10. 实际图片数量与帧日志数量不一致
     */
    @Test
    void shouldRejectMismatchedFrameCount() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    createFrame(0);
                    createFrame(1);

                    // 存在两张图片，却只有一条帧记录
                    return new ProcessResult(
                            0,
                            "",
                            frameLog(0, "0")
                    );
                });

        assertFrameExtractionFailed();
    }

    /**
     * 11. 进程失败后必须释放许可证
     */
    @Test
    void shouldReleasePermitAfterProcessFailure() {

        when(processExecutor.execute(anyList(), anyLong()))
                .thenReturn(
                        new ProcessResult(
                                1,
                                "",
                                "模拟FFmpeg执行失败"
                        )
                );

        // 当前 Semaphore 有3个许可证
        // 连续失败4次，不能因为许可证泄漏而变成SERVER_BUSY
        for (int i = 0; i < 4; i++) {
            assertFrameExtractionFailed();
        }

        verify(processExecutor, times(4))
                .execute(anyList(), anyLong());

        // 模拟后续恢复正常
        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    createFrame(0);

                    return new ProcessResult(
                            0,
                            "",
                            frameLog(0, "0")
                    );
                });

        List<VideoFrame> frames =
                ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        5
                );

        assertEquals(1, frames.size());
    }
}