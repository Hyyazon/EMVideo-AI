package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.AudioSegment;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(
        named = "emvideo.ffmpeg-smoke",
        matches = "true"
)
class FFmpegAudioSegmentIntegrationTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldSplitRealAudioFile() throws Exception {

        // 1. 准备真实 WAV 音频
        Path audioPath = tempDir.resolve("input.wav");

        createSilentAudio(audioPath, 25);

        // 2. 创建切分输出目录
        Path outputDirectory = Files.createDirectory(
                tempDir.resolve("segments")
        );

        // 3. 使用真实进程执行器
        FFmpegService ffmpegService =
                new FFmpegService(new ProcessExecutor());

        // 4. 执行音频切分
        List<AudioSegment> segments =
                ffmpegService.splitAudio(
                        audioPath,
                        outputDirectory,
                        10
                );

        // 5. 验证片段数量
        assertEquals(3, segments.size());

        // 6. 验证首个片段的开始时间
        assertEquals(0L, segments.getFirst().startMs());

        for (int i = 0; i < segments.size(); i++) {

            AudioSegment segment = segments.get(i);

            assertEquals(i, segment.index());

            assertTrue(
                    Files.isRegularFile(segment.audioPath())
            );

            assertTrue(
                    Files.size(segment.audioPath()) > 0
            );

            assertTrue(
                    segment.endMs() > segment.startMs()
            );

            // 验证相邻片段的时间连续性
            if (i > 0) {
                AudioSegment previous = segments.get(i - 1);

                assertEquals(
                        previous.endMs(),
                        segment.startMs()
                );
            }

            System.out.println(segment);
        }

        // 7. 验证最终时间范围，允许少量误差
        long finalEndMs = segments.getLast().endMs();

        assertTrue(
                Math.abs(finalEndMs - 25000L) <= 10L,
                "最终时间与原音频时长不一致"
        );
    }

    /**
     * 创建指定时长的静音 WAV 音频。
     */
    private void createSilentAudio(
            Path outputPath,
            int durationSeconds
    ) throws Exception {

        int sampleRate = 16000;

        AudioFormat format = new AudioFormat(
                sampleRate,
                16,
                1,
                true,
                false
        );

        int frameCount = sampleRate * durationSeconds;

        byte[] pcmData = new byte[
                frameCount * format.getFrameSize()
                ];

        try (AudioInputStream stream = new AudioInputStream(
                new ByteArrayInputStream(pcmData),
                format,
                frameCount
        )) {

            AudioSystem.write(
                    stream,
                    AudioFileFormat.Type.WAVE,
                    outputPath.toFile()
            );
        }
    }
}