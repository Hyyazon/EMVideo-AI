package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hyya.emvideoai.domain.dto.VideoAnalysisResult;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.ASRService;
import com.hyya.emvideoai.service.AnalysisService;
import com.hyya.emvideoai.service.LLMService;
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

    private final LLMService llmService;

    private final Semaphore semaphore = new Semaphore(3);

    /**
     * 对外提供视频转录能力
     * @param mediaId 媒体ID
     * @return 转录结果
     */
    @Override
    public String transcribeMedia(Long mediaId) {

        // 校验媒体是否存在且可用
        Media media = getAvailableMedia(mediaId);

        // 获取整体分析许可证
        if (!semaphore.tryAcquire()) {
            log.warn("Server busy, mediaId={}", mediaId);
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        try {
            // 执行转录
            return doTranscribe(media);
        }finally {
            // 释放许可证
            semaphore.release();
        }

    }

    /**
     * 对外提供完整分析能力
     * @param mediaId 媒体ID
     * @return 视频分析结果
     */
    @Override
    public VideoAnalysisResult analyzeMedia(Long mediaId) {
        // 校验媒体是否存在且可用
        Media media = getAvailableMedia(mediaId);

        // 获取许可证
        if (!semaphore.tryAcquire()) {
            log.warn("Server busy, mediaId={}", mediaId);
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        try {
            // 执行转录
            String transcribeResult = doTranscribe(media);

            // 验证转录结果
            if (transcribeResult.isBlank()) {
                throw new BusinessException(ErrorCode.NO_VALID_TRANSCRIPT);
            }


            // 调用LLM进行总结
            VideoSummary summary = llmService.summarize(transcribeResult);

            // 构建结果并返回
            return new VideoAnalysisResult(mediaId, transcribeResult, summary);

        }finally {
            // 释放许可证
            semaphore.release();
        }

    }

    /**
     * 对媒体的权限、资源存在性及状态校验
     * @param mediaId 媒体ID
     * @return 媒体文件
     */
    private Media getAvailableMedia(Long mediaId) {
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
        return media;
    }

    /**
     * 音频提取、ASR、临时文件清理
     * @param media 媒体文件
     * @return 转录结果
     */
    private String doTranscribe(Media media) {
        Path audioPath = null;
        try {

            // 创建临时音频文件
            audioPath = Files.createTempFile("analysis-", ".wav");

            // 下载视频并提取音频
            mediaProcessingService.prepareAudio(
                    media.getObjectKey(), audioPath);

            // 执行语音识别
            return asrService.transcribe(audioPath);

        } catch (IOException e) {

            log.error("临时音频创建失败，mediaId={}",
                    media.getId(), e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);

        } finally {

            // 清理临时音频
            try {

                if (audioPath != null) {
                    Files.deleteIfExists(audioPath);
                }

            } catch (IOException e) {

                log.warn("临时音频删除失败，path={}",
                        audioPath, e);

            }
        }
    }


}