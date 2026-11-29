package com.hyya.emvideoai.infrastructure.media;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class FFprobeService {

    private final ProcessExecutor processExecutor;

    private final ObjectMapper objectMapper;

    private static final long TIMEOUT_SECONDS = 30;

    private final Semaphore semaphore = new Semaphore(5);

    public MediaMetadata probe(Path inputPath) {

        // 1. 构建 FFprobe 命令
        List<String> command = List.of(
                "ffprobe",
                "-v", "error",
                "-show_entries",
                "format=duration,format_name:stream=codec_type",
                "-of", "json",
                inputPath.toAbsolutePath().toString()
        );

        // 2. 执行外部进程
        if (!semaphore.tryAcquire()) {
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }
        ProcessResult result = null;
        try {
            // 执行 FFprobe
            result = processExecutor.execute(command, TIMEOUT_SECONDS);
        } catch (Exception e) {
            log.error("FFprobe 执行失败", e);
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        } finally {
            semaphore.release();
        }

        // 3. 判断执行是否成功
        if (!result.isSuccess()) {
            log.warn("媒体信息读取失败，stderr={}", result.stderr());
            throw new BusinessException(
                    ErrorCode.MEDIA_PROBE_FAILED);
        }

        // 4. 解析媒体信息
        return parseMetadata(result.stdout());

    }

    private MediaMetadata parseMetadata(String json) {

        try {
            JsonNode root = objectMapper.readTree(json);

            // 获取容器信息
            JsonNode format = root.path("format");

            String formatName =
                    format.path("format_name").asText();

            double duration =
                    format.path("duration").asDouble(-1);

            if (!Double.isFinite(duration)
                    || duration <= 0
                    || formatName.isBlank()) {

                throw new BusinessException(
                        ErrorCode.MEDIA_PROBE_FAILED);
            }

            long durationMs = Math.round(duration * 1000);

            // 获取音视频流信息
            JsonNode streams = root.path("streams");

            boolean hasVideo = false;
            boolean hasAudio = false;

            for (JsonNode stream : streams) {

                String codecType =
                        stream.path("codec_type").asText();

                if ("video".equals(codecType)) {
                    hasVideo = true;
                }

                if ("audio".equals(codecType)) {
                    hasAudio = true;
                }
            }

            // 封装解析结果
            return new MediaMetadata(
                    durationMs,
                    formatName,
                    hasVideo,
                    hasAudio
            );

        } catch (JsonProcessingException e) {

            log.error("FFprobe JSON 解析失败", e);

            throw new BusinessException(
                    ErrorCode.MEDIA_PROBE_FAILED);
        }
    }
}