package com.hyya.emvideoai;

import com.hyya.emvideoai.domain.dto.VideoFrame;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(
        named = "emvideo.ffmpeg-smoke",
        matches = "true"
)
class FFmpegVideoFrameIntegrationTest {

    @TempDir
    Path tempDirectory;

    private final ProcessExecutor processExecutor =
            new ProcessExecutor();

    private final FFmpegService ffmpegService =
            new FFmpegService(processExecutor);

    /**
     * 生成一段真实的12秒测试视频
     */
    private Path createTestVideo() throws IOException {

        Path videoPath =
                tempDirectory.resolve("test-video.mp4");

        List<String> command = List.of(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel", "error",
                "-n",
                "-f", "lavfi",
                "-i", "testsrc2=size=160x120:rate=10",
                "-t", "12",
                "-an",
                "-c:v", "mpeg4",
                "-q:v", "3",
                "-pix_fmt", "yuv420p",
                videoPath.toAbsolutePath().toString()
        );

        ProcessResult result =
                processExecutor.execute(command, 30);

        assertTrue(
                result.isSuccess(),
                "生成测试视频失败：" + result.stderr()
        );

        assertTrue(Files.isRegularFile(videoPath));
        assertTrue(Files.size(videoPath) > 0);

        return videoPath;
    }

    /**
     * 真实执行视频帧提取
     */
    @Test
    void shouldExtractRealVideoFrames() throws IOException {

        // 1. 生成测试视频
        Path videoPath = createTestVideo();

        // 2. 创建独立的输出目录
        Path outputDirectory = Files.createDirectory(
                tempDirectory.resolve("frames")
        );

        // 3. 真实执行视频帧提取
        List<VideoFrame> frames =
                ffmpegService.extractFrames(
                        videoPath,
                        outputDirectory,
                        5
                );

        // 4. 校验帧数量
        assertNotNull(frames);
        assertEquals(3, frames.size());

        long[] expectedTimestamps = {
                0L,
                5000L,
                10000L
        };

        // 5. 逐个校验视频帧
        for (int i = 0; i < frames.size(); i++) {

            VideoFrame frame = frames.get(i);

            // 校验帧序号
            assertEquals(i, frame.index());

            // 校验时间戳，允许100毫秒误差
            assertTrue(
                    Math.abs(
                            frame.timestampMs()
                                    - expectedTimestamps[i]
                    ) <= 100,
                    "帧时间戳异常：" + frame.timestampMs()
            );

            // 校验文件
            assertTrue(Files.isRegularFile(frame.imagePath()));
            assertTrue(Files.isReadable(frame.imagePath()));
            assertTrue(Files.size(frame.imagePath()) > 0);

            // 校验图片是否能够真正解码
            BufferedImage image = ImageIO.read(
                    frame.imagePath().toFile()
            );

            assertNotNull(image, "图片无法解码");

            assertEquals(160, image.getWidth());
            assertEquals(120, image.getHeight());

            System.out.printf(
                    "index=%d, timestampMs=%d, "
                            + "width=%d, height=%d, size=%d%n",
                    frame.index(),
                    frame.timestampMs(),
                    image.getWidth(),
                    image.getHeight(),
                    Files.size(frame.imagePath())
            );
        }

        // 6. 校验实际产物数量
        try (var files = Files.list(outputDirectory)) {

            assertEquals(
                    frames.size(),
                    files.count()
            );
        }
    }
}