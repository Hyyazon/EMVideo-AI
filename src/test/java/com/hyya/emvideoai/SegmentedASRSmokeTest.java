package com.hyya.emvideoai;

import com.hyya.emvideoai.config.SiliconFlowConfig;
import com.hyya.emvideoai.config.SiliconFlowProperties;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.service.impl.ASRServiceImpl;
import com.hyya.emvideoai.service.impl.SegmentedASRServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(
        named = "emvideo.asr-smoke",
        matches = "true"
)
class SegmentedASRSmokeTest {

    @Test
    void shouldTranscribeRealAudioSegments() {

        // 1. 获取测试参数
        String apiKey =
                System.getenv("SILICONFLOW_API_KEY");

        String audioFile =
                System.getenv("EMVIDEO_ASR_SMOKE_AUDIO_PATH");

        assertNotNull(apiKey, "请配置 SILICONFLOW_API_KEY");
        assertFalse(apiKey.isBlank());

        assertNotNull(audioFile, "请配置测试音频路径");
        assertFalse(audioFile.isBlank());

        Path audioPath = Path.of(audioFile);

        assertTrue(
                Files.isRegularFile(audioPath),
                "测试音频不存在"
        );

        // 2. 构造模型配置
        SiliconFlowProperties properties =
                new SiliconFlowProperties();

        properties.setApiKey(apiKey);

        properties.setBaseUrl(
                "https://api.siliconflow.cn/v1"
        );

        properties.setAsrModel(
                "Qwen/Qwen3-ASR-1.7B"
        );

        // 3. 构造 RestClient
        properties.setConnectTimeout(Duration.ofSeconds(10));
        properties.setReadTimeout(Duration.ofSeconds(120));

        RestClient restClient =
                new SiliconFlowConfig(properties)
                        .siliconFlowRestClient();

        // 4. 创建真实业务组件
        FFmpegService ffmpegService =
                new FFmpegService(new ProcessExecutor());

        ASRServiceImpl asrService =
                new ASRServiceImpl(
                        restClient,
                        properties
                );

        SegmentedASRServiceImpl segmentedASRService =
                new SegmentedASRServiceImpl(
                        ffmpegService,
                        asrService
                );

        // 5. 执行真实分段 ASR
        List<TranscriptSegment> segments =
                segmentedASRService.transcribe(
                        audioPath,
                        10
                );

        // 6. 校验转录结果
        assertNotNull(segments);

        assertTrue(
                segments.size() >= 2,
                "测试音频应至少切分为两个片段"
        );

        assertTrue(
                segments.stream()
                        .anyMatch(s -> !s.text().isBlank()),
                "至少应存在一个非空转录片段"
        );

        for (int i = 0; i < segments.size(); i++) {

            TranscriptSegment segment = segments.get(i);

            assertEquals(i, segment.index());

            assertTrue(segment.startMs() >= 0);

            assertTrue(
                    segment.endMs() > segment.startMs()
            );

            assertNotNull(segment.text());

            if (i > 0) {

                assertTrue(
                        segment.startMs() >=
                                segments.get(i - 1).endMs()
                );
            }

            System.out.printf(
                    "片段=%d, 开始=%dms, 结束=%dms, 文本长度=%d%n",
                    segment.index(),
                    segment.startMs(),
                    segment.endMs(),
                    segment.text().length()
            );
        }

        assertTrue(
                Files.isRegularFile(audioPath),
                "原始音频不应该被删除"
        );
    }
}