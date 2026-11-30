package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.service.MediaProcessingService;
import com.hyya.emvideoai.service.ObjectStorageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaProcessingServiceImpl implements MediaProcessingService {

    private final ObjectStorageService objectStorageService;

    private final FFmpegService ffmpegService;

    private final Semaphore semaphore = new Semaphore(3);

    /**
     * 准备音频
     * @param objectKey 对象存储中的视频文件路径
     * @param audioPath 音频文件保存路径
     */
    @Override
    public void prepareAudio(String objectKey, Path audioPath) {
        // 尝试获取许可证
        if (!semaphore.tryAcquire()){
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        // 尝试创建本地临时文件获取视频
        Path tempFile = null;
        try {

            tempFile = Files.createTempFile("video-", ".mp4");
            // 下载视频
            try(InputStream inputStream = objectStorageService.download(objectKey)){
                Files.copy(inputStream, tempFile, StandardCopyOption.REPLACE_EXISTING);
            }
            // 提取音频
            ffmpegService.extractAudio(tempFile, audioPath);

        } catch (IOException e){

            log.error("临时视频文件处理失败，objectKey={}", objectKey, e);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);

        } finally {

            // 删除临时文件并释放许可证
            try {
                if (tempFile != null) {
                    Files.deleteIfExists(tempFile);
                }
            } catch (IOException e) {
                log.warn("临时文件删除失败，path={}", tempFile, e);
            } finally {
                semaphore.release();
            }

        }
    }


}