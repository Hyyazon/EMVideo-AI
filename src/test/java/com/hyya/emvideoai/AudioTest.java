package com.hyya.emvideoai;

import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.service.MediaProcessingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
public class AudioTest {

    @Autowired
    private MediaProcessingService mediaProcessingService;

    @Test
    @EnabledIfSystemProperty(
            named = "emvideo.manual-smoke",
            matches = "true"
    )
    void testExtractAudio() throws IOException {

        ProcessExecutor processExecutor =
                new ProcessExecutor();

        FFmpegService ffmpegService =
                new FFmpegService(processExecutor);

        Path videoPath = Path.of("E:\\hyya\\fftest.mp4");

        Path audioPath = Files.createTempFile("audio-", ".wav");

        try {

            ffmpegService.extractAudio(
                    videoPath, audioPath);

            assertTrue(Files.isRegularFile(audioPath));

            assertTrue(Files.size(audioPath) > 0);

            System.out.println("音频提取成功");

            System.out.println(
                    "音频大小：" + Files.size(audioPath));

            System.out.println(
                    "音频路径：" + audioPath);

        } finally {

            Files.deleteIfExists(audioPath);
        }
    }

    @Test
    @EnabledIfSystemProperty(
            named = "emvideo.manual-smoke",
            matches = "true"
    )
    void testExtractAudioFromMinIO(){
        mediaProcessingService.prepareAudio(
                "videos/4/3b0d7aab-c535-4342-a529-3751df238515.mp4",
                Path.of("E:\\hyya\\fftest.wav"));
    }

}
