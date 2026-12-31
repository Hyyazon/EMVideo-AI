package com.hyya.emvideoai;

import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FFmpegTimelineIntegrationTest {

    @TempDir
    Path tempDirectory;

    private final ProcessExecutor processExecutor =
            new ProcessExecutor();

    private final FFmpegService ffmpegService =
            new FFmpegService(processExecutor);

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void shouldPreserveAudioTimeline(int audioOffsetSeconds)
            throws Exception {

        Path videoPath = tempDirectory.resolve("source.mov");
        Path audioPath = tempDirectory.resolve("audio.wav");

        // 1. 生成具有指定音轨偏移的测试视频
        createTestVideo(videoPath, audioOffsetSeconds);

        // 2. 调用真实的音频提取服务
        ffmpegService.extractAudio(videoPath, audioPath);

        assertTrue(Files.isRegularFile(audioPath));
        assertTrue(Files.size(audioPath) > 0);

        // 3. 读取实际 WAV 文件
        try (AudioInputStream stream =
                     AudioSystem.getAudioInputStream(
                             audioPath.toFile()
                     )) {

            // 校验音频格式
            assertEquals(
                    16000.0f,
                    stream.getFormat().getSampleRate(),
                    0.01f
            );

            assertEquals(1, stream.getFormat().getChannels());
            assertEquals(16, stream.getFormat().getSampleSizeInBits());
            assertFalse(stream.getFormat().isBigEndian());

            byte[] audioBytes = stream.readAllBytes();

            // 4. 将字节数组转换成 PCM 采样值
            ShortBuffer samples = ByteBuffer.wrap(audioBytes)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .asShortBuffer();

            // 5. 校验音频总时长
            double durationSeconds =
                    samples.remaining() / 16000.0;

            assertEquals(8.0, durationSeconds, 0.05);

            // 6. 找到第一个具有明显信号的采样点
            int firstSignalIndex = -1;

            for (int i = 0; i < samples.limit(); i++) {

                if (Math.abs((int) samples.get(i)) > 100) {
                    firstSignalIndex = i;
                    break;
                }
            }

            assertTrue(
                    firstSignalIndex >= 0,
                    "没有检测到音频信号"
            );

            // 7. 将采样点下标转换为时间
            double actualStartSeconds =
                    firstSignalIndex / 16000.0;

            assertEquals(
                    audioOffsetSeconds,
                    actualStartSeconds,
                    0.02,
                    "音频起始时间发生偏移"
            );
        }

        // 8. 验证 OCR 抽帧所使用的视频时间基准
        Path frameDirectory =
                Files.createDirectory(
                        tempDirectory.resolve("frames")
                );

        var frames = ffmpegService.extractFrames(
                videoPath,
                frameDirectory,
                5
        );

        assertEquals(2, frames.size());
        assertEquals(0L, frames.get(0).timestampMs());
        assertEquals(5000L, frames.get(1).timestampMs());
    }

    /**
     * 生成8秒视频，音轨可以指定延迟时间。
     */
    private void createTestVideo(
            Path videoPath,
            int audioOffsetSeconds
    ) {

        int audioDuration = 8 - audioOffsetSeconds;

        List<String> command = List.of(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel", "error",
                "-n",

                // 生成8秒蓝色画面
                "-f", "lavfi",
                "-i", "color=c=blue:s=320x240:r=25:d=8",

                // 设置音轨起始偏移
                "-itsoffset",
                String.valueOf(audioOffsetSeconds),

                // 生成用于检测时间的测试信号
                "-f", "lavfi",
                "-i", "sine=frequency=1000:sample_rate=16000:duration="
                        + audioDuration,

                "-map", "0:v:0",
                "-map", "1:a:0",
                "-c:v", "mpeg4",
                "-c:a", "pcm_s16le",

                videoPath.toAbsolutePath().toString()
        );

        ProcessResult result =
                processExecutor.execute(command, 30);

        assertTrue(result.isSuccess(), result.stderr());
    }
}