package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.ASRService;
import com.hyya.emvideoai.service.AnalysisService;
import com.hyya.emvideoai.service.MediaProcessingService;
import com.hyya.emvideoai.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisServiceImpl implements AnalysisService {

    private final MediaMapper mediaMapper;

    private final MediaProcessingService mediaProcessingService;

    private final ASRService asrService;

    private final Semaphore semaphore = new Semaphore(3);

    @Override
    public String transcribeMedia(Long mediaId) {

        // 1. 校验请求参数
        if (mediaId == null || mediaId <= 0) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 2. 获取当前用户 ID
        Long userId = SecurityUtils.getCurrentUserId();

        // 3. 查询当前用户所属媒体
        LambdaQueryWrapper<Media> wrapper =
                new LambdaQueryWrapper<Media>()
                        .eq(Media::getUserId, userId)
                        .eq(Media::getId, mediaId);

        Media media = mediaMapper.selectOne(wrapper);

        // 4. 校验媒体
        if (media == null) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND);
        }

        if (!Objects.equals(
                media.getStatus(),
                MediaStatus.AVAILABLE.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_NOT_AVAILABLE);
        }

        // 5. 获取整体分析许可证
        if (!semaphore.tryAcquire()) {
            throw new BusinessException(
                    ErrorCode.SERVER_BUSY);
        }

        Path audioPath = null;

        try {

            // 6. 创建临时音频文件
            audioPath = Files.createTempFile("analysis-", ".wav");

            // 7. 下载视频并提取音频
            mediaProcessingService.prepareAudio(
                    media.getObjectKey(), audioPath);

            // 8. 执行语音识别
            return asrService.transcribe(audioPath);

        } catch (IOException e) {

            log.error("临时音频创建失败，mediaId={}",
                    mediaId, e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);

        } finally {

            // 9. 清理临时音频
            try {

                if (audioPath != null) {
                    Files.deleteIfExists(audioPath);
                }

            } catch (IOException e) {

                log.warn("临时音频删除失败，path={}",
                        audioPath, e);

            } finally {

                // 10. 释放许可证
                semaphore.release();
            }
        }
    }
}