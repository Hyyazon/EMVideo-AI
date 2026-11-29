package com.hyya.emvideoai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFprobeService;
import com.hyya.emvideoai.infrastructure.media.MediaMetadata;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import com.hyya.emvideoai.utils.FileHashUtils;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
public class FFmpegTest {

    @Test
    void testFFmpeg() throws IOException, InterruptedException {

        ProcessBuilder builder =
                new ProcessBuilder("ffmpeg", "-version");

        builder.redirectErrorStream(true);

        Process process = builder.start();

        try (InputStream inputStream = process.getInputStream()) {

            String output = new String(
                    inputStream.readAllBytes(),
                    StandardCharsets.UTF_8
            );

            System.out.println(output);
        }

        int exitCode = process.waitFor();

        System.out.println("退出码：" + exitCode);

        assertEquals(0, exitCode);
    }

    @Test
    void testAudioExtract(){
        String inputPath = "E:\\photos\\一加视频\\lv_0_20260615221048.mp4";
        String outputPath = "E:\\photos\\一加视频\\output.wav";
        ProcessBuilder builder = new ProcessBuilder(
                "ffmpeg",
                "-y",
                "-i", inputPath,
                "-vn",
                "-ac", "1",
                "-ar", "16000",
                "-c:a", "pcm_s16le",
                outputPath
        );
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            try (InputStream inputStream = process.getInputStream()) {
                String output = new String(
                        inputStream.readAllBytes(),
                        StandardCharsets.UTF_8
                );
                System.out.println(output);
            }
            int exitCode = process.waitFor();
            System.out.println("退出码：" + exitCode);
        } catch (IOException | InterruptedException e) {
            e.printStackTrace();
        }
        // 检查生成的 WAV 文件是否存在
        assert new java.io.File(outputPath).exists();

    }

    @Test
    void testProbe() {

        FFprobeService service = new FFprobeService(
                new ProcessExecutor(),
                new ObjectMapper()
        );

        MediaMetadata metadata = service.probe(
                Path.of("E:\\photos\\一加视频\\lv_0_20260615221048.mp4")
        );

        System.out.println(metadata);

        assertTrue(metadata.durationMs() > 0);
        assertTrue(metadata.hasVideo());
        assertTrue(metadata.hasAudio());
    }

    @Test
    void testProbeConcurrency() throws Exception {

        ProcessExecutor processExecutor =
                mock(ProcessExecutor.class);

        FFprobeService ffprobeService =
                new FFprobeService(
                        processExecutor,
                        new ObjectMapper()
                );

        ExecutorService executor =
                Executors.newFixedThreadPool(10);

        // 确认所有工作线程已经准备好
        CountDownLatch readyLatch = new CountDownLatch(10);
        // 由主线程统一放行
        CountDownLatch startLatch = new CountDownLatch(1);
        // 确认5个任务进入执行逻辑
        CountDownLatch enteredLatch = new CountDownLatch(5);
        // 确认另外5个任务被拒绝
        CountDownLatch rejectedLatch = new CountDownLatch(5);
        // 确认所有线程任务结束
        CountDownLatch releaseLatch = new CountDownLatch(1);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();

        when(processExecutor.execute(anyList(), anyLong()))
                .thenAnswer(invocation -> {

                    enteredLatch.countDown();

                    if (!releaseLatch.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "测试等待超时");
                    }

                    return new ProcessResult(
                            0,
                            """
                            {
                                "format": {
                                    "duration": "36.46",
                                    "format_name": "mp4"
                                },
                                "streams": [
                                    {"codec_type": "video"},
                                    {"codec_type": "audio"}
                                ]
                            }
                            """,
                            ""
                    );
                });

        try {
            // 1. 提交10个任务
            for (int i = 0; i < 10; i++) {

                futures.add(executor.submit(() -> {

                    readyLatch.countDown();

                    if (!startLatch.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "启动等待超时");
                    }

                    try {
                        ffprobeService.probe(
                                Path.of("test.mp4"));

                        successCount.incrementAndGet();

                    } catch (BusinessException e) {

                        if (e.getErrorCode() != ErrorCode.SERVER_BUSY) {
                            throw e;
                        }

                        rejectedCount.incrementAndGet();
                        rejectedLatch.countDown();
                    }

                    return null;
                }));
            }

            // 2. 等待10个任务准备就绪
            assertTrue(
                    readyLatch.await(5, TimeUnit.SECONDS));

            // 3. 统一放行
            startLatch.countDown();

            // 4. 确认5个任务进入执行逻辑
            assertTrue(
                    enteredLatch.await(5, TimeUnit.SECONDS));

            // 5. 确认另外5个任务被拒绝
            assertTrue(
                    rejectedLatch.await(5, TimeUnit.SECONDS));

            // 6. 允许正在执行的任务结束
            releaseLatch.countDown();

            // 7. 等待所有线程任务结束
            for (Future<?> future : futures) {
                future.get(5, TimeUnit.SECONDS);
            }

            // 8. 验证执行结果
            assertEquals(5, successCount.get());
            assertEquals(5, rejectedCount.get());

            verify(processExecutor, times(5))
                    .execute(anyList(), anyLong());

            // 9. 验证许可证是否归还
            assertNotNull(
                    ffprobeService.probe(Path.of("test.mp4")));

        } finally {

            startLatch.countDown();
            releaseLatch.countDown();

            executor.shutdownNow();
        }
    }

    @Test
    void testThreadPool() throws Exception {

        ExecutorService executor =
                Executors.newFixedThreadPool(2);

        try {
            List<Future<Integer>> futures = new ArrayList<>();

            for (int i = 0; i < 5; i++) {

                int taskId = i;

                Future<Integer> future = executor.submit(() -> {

                    System.out.println(
                            Thread.currentThread().getName()
                                    + " 开始执行任务 " + taskId
                    );

                    Thread.sleep(1000);

                    return taskId;
                });

                futures.add(future);
            }

            System.out.println("主线程提交任务完毕");

            for (Future<Integer> future : futures) {
                System.out.println("获取结果：" + future.get());
            }

        } finally {
            executor.shutdown();
        }
    }

    @Test
    void testFileHashUtils() throws IOException {
        String hash = FileHashUtils.calculateSha256(Path.of("E:\\photos\\一加视频\\lv_0_20260615221048.mp4"));
        System.out.println("File hash: " + hash);
    }

}
