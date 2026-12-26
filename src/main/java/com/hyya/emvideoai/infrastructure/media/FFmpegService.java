package com.hyya.emvideoai.infrastructure.media;

import com.hyya.emvideoai.domain.dto.AudioSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class FFmpegService {

    private final ProcessExecutor processExecutor;

    private final Semaphore semaphore = new Semaphore(3);

    private static final long TIMEOUT_SECONDS = 120;

    /**
     * 从视频中提取音频
     *
     * @param videoPath 视频文件路径
     * @param audioPath 音频文件路径
     */
    public void extractAudio(Path videoPath, Path audioPath){
        // 构建 FFmpeg 命令
        List<String> command = List.of(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel", "error",
                "-y",
                "-i", videoPath.toAbsolutePath().toString(),
                "-map", "0:a:0",
                "-vn",
                "-ac", "1",
                "-ar", "16000",
                "-c:a", "pcm_s16le",
                "-f", "wav",
                audioPath.toAbsolutePath().toString()
        );
        // 尝试获取许可证
        if (!semaphore.tryAcquire()) {
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }
        // 尝试执行ffmpeg
        try {
            ProcessResult result = processExecutor.execute(command, TIMEOUT_SECONDS);
            // 判断是否执行正常执行
            if (!result.isSuccess()) {
                log.warn("音频提取失败，stderr={}", result.stderr());
                throw new BusinessException(ErrorCode.AUDIO_EXTRACT_FAILED);
            }
            // 检查音频文件是否存在且大小>0
            if (!Files.isRegularFile(audioPath) || Files.size(audioPath) <= 0L) {
                log.warn("音频文件不存在或大小为0，path={}", audioPath);
                throw new BusinessException(ErrorCode.AUDIO_EXTRACT_FAILED);
            }
        } catch (IOException e) {
            log.error("音频文件检查失败，path={}", audioPath, e);
            throw new BusinessException(ErrorCode.AUDIO_EXTRACT_FAILED);
        } finally {
            semaphore.release();
        }
    }

    /**
     * 将音频文件分割成多个片段
     *
     * @param audioPath 音频文件路径
     * @param outputDirectory 输出目录
     * @param segmentSeconds 每个片段的时长（秒）
     * @return 音频片段列表
     */
    public List<AudioSegment> splitAudio(
            Path audioPath,
            Path outputDirectory,
            int segmentSeconds
    ) {

        // 参数校验
        if (audioPath == null
                || !Files.isRegularFile(audioPath)
                || !Files.isReadable(audioPath)) {
            throw new IllegalArgumentException("音频文件不存在或不可读");
        }

        if (outputDirectory == null
                || !Files.isDirectory(outputDirectory)
                || !Files.isWritable(outputDirectory)) {
            throw new IllegalArgumentException("输出目录不存在或不可写");
        }

        if (segmentSeconds <= 0) {
            log.warn("片段时长必须大于0，segmentSeconds={}", segmentSeconds);
            throw new IllegalArgumentException("片段时长必须大于0");
        }

        // 构造ffmpeg命令
        List<String> command = List.of(
                "ffmpeg",
                "-nostdin",
                "-hide_banner",
                "-loglevel", "error",
                "-n",
                "-i", audioPath.toAbsolutePath().toString(),
                "-map", "0:a:0",
                "-ac", "1",
                "-ar", "16000",
                "-c:a", "pcm_s16le",
                "-f", "segment",
                "-segment_time", String.valueOf(segmentSeconds),
                "-segment_list", outputDirectory.resolve("segments.csv").toAbsolutePath().toString(),
                "-segment_list_type", "csv",
                "-reset_timestamps", "1",
                outputDirectory.resolve("segment-%03d.wav").toAbsolutePath().toString()
        );

        // 补充文件大小和目录校验
        try {
            if (Files.size(audioPath) <= 0) {
                throw new IllegalArgumentException("音频文件为空");
            }

            try (Stream<Path> files = Files.list(outputDirectory)) {
                if (files.findAny().isPresent()) {
                    throw new IllegalArgumentException("输出目录必须为空");
                }
            }

        } catch (IOException e) {
            log.error("音频切分参数检查失败", e);
            throw new BusinessException(ErrorCode.AUDIO_SEGMENT_FAILED);
        }

        // 尝试获取许可证
        if (!semaphore.tryAcquire()) {
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        // 尝试执行
        try {
            ProcessResult result = processExecutor.execute(command, TIMEOUT_SECONDS);
            // 判断是否执行正常执行
            if (!result.isSuccess()) {
                log.warn("音频分割失败，stderr={}", result.stderr());
                throw new BusinessException(ErrorCode.AUDIO_SEGMENT_FAILED);
            }
            return parseSegments(outputDirectory);
        } catch (IOException e) {
            log.error("音频分割失败，path={}", audioPath, e);
            throw new BusinessException(ErrorCode.AUDIO_SEGMENT_FAILED);
        } finally {
            semaphore.release();
        }

    }

    /**
     * 解析音频片段
     *
     * @param outputDirectory 输出目录
     * @return 音频片段列表
     */
    private List<AudioSegment> parseSegments(
            Path outputDirectory
    ) throws IOException {

        Path csvPath = outputDirectory.resolve("segments.csv");

        List<String> lines = Files.readAllLines(
                csvPath,
                StandardCharsets.UTF_8
        );

        // 校验CSV不为空
        if (lines.isEmpty()) {
            throw new IOException("CSV为空");
        }

        List<AudioSegment> segments = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {

            String[] parts = lines.get(i).split(",", -1);

            // 检查字段数量及文件名
            if (parts.length != 3) {
                throw new IOException("CSV格式错误");
            }

            // 与当前序号对应的 segment-%03d.wav 比较
            String expectedSegmentName =
                    String.format(Locale.ROOT, "segment-%03d.wav", i);
            if (!parts[0].equals(expectedSegmentName)) {
                throw new IOException("CSV文件名错误");
            }

            double startSeconds;
            double endSeconds;

            // 解析时间字段
            try {
                startSeconds = Double.parseDouble(parts[1]);
                endSeconds = Double.parseDouble(parts[2]);
            } catch (NumberFormatException e) {
                throw new IOException("CSV时间字段格式错误", e);
            }

            // 检查时间是否合法
            if (!Double.isFinite(startSeconds)
                    || !Double.isFinite(endSeconds)
                    || startSeconds < 0
                    || endSeconds <= startSeconds) {
                throw new IOException("CSV时间范围不合法");
            }

            long startMs = Math.round(startSeconds * 1000);
            long endMs = Math.round(endSeconds * 1000);

            if (endMs <= startMs) {
                throw new IOException("转换后的时间范围不合法");
            }

            // 检查音频片段是否存在及非空
            Path segmentPath = outputDirectory.resolve(parts[0]);
            if (!Files.isRegularFile(segmentPath) || Files.size(segmentPath) <= 0) {
                throw new IOException("音频片段不存在或大小为0");
            }

            // 检查时间范围是否重叠
            if (!segments.isEmpty()) {
                AudioSegment previous = segments.getLast();

                if (startMs < previous.endMs()) {
                    throw new IOException("音频片段时间范围重叠");
                }
            }

            segments.add(
                    new AudioSegment(
                            i,
                            segmentPath,
                            startMs,
                            endMs
                    )
            );

        }

        return segments;
    }

}
