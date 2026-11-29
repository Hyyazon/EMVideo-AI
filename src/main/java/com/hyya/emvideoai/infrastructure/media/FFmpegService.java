package com.hyya.emvideoai.infrastructure.media;

import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.process.ProcessExecutor;
import com.hyya.emvideoai.infrastructure.process.ProcessResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class FFmpegService {

    private final ProcessExecutor processExecutor;

    private final Semaphore semaphore = new Semaphore(3);

    private static final long TIMEOUT_SECONDS = 120;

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

}
