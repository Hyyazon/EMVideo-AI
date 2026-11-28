package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.domain.vo.MediaVO;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.MediaService;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaServiceImpl implements MediaService {

    private final MediaMapper mediaMapper;

    private final ObjectStorageService objectStorageService;

    private static final long MAX_FILE_SIZE =
            100L * 1024 * 1024;

    // 主业务方法
    @Override
    public MediaVO upload(MultipartFile file) {
        // 获取当前用户id
        Long userId = SecurityUtils.getCurrentUserId();
        // 校验文件
        validateFile(file);
        // 生成objectKey
        String objectKey = "videos/"
                + userId + "/"
                + UUID.randomUUID() + ".mp4";
        // 保存到数据库，状态为上传中
        // todo 获取视频时长，哈希值
        Media media = buildMedia(file, userId, objectKey);
        if (mediaMapper.insert(media) != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        // 上传视频
        try (InputStream inputStream = file.getInputStream()) {

            objectStorageService.upload(
                    objectKey,
                    inputStream,
                    file.getSize(),
                    file.getContentType()
            );
        } catch (Exception e) {
            handleUploadFailure(media);

            log.error("视频上传失败，mediaId={}", media.getId(), e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }
        // 更新数据库状态
        Media updateMedia = new Media();

        updateMedia.setId(media.getId());
        updateMedia.setStatus(MediaStatus.AVAILABLE.getCode());

        try {
            if (mediaMapper.updateById(updateMedia) != 1) {
                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR);
            }
        } catch (Exception e) {

            log.error(
                    "视频已上传，但状态更新失败，mediaId={}, objectKey={}",
                    media.getId(),
                    media.getObjectKey(),
                    e
            );
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        // 返回视频信息
        Media savedMedia = mediaMapper.selectById(media.getId());
        if (savedMedia == null) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);
        }
        return convertToVO(savedMedia);
    }

    // 文件校验
    private void validateFile(MultipartFile file){
        // 判断文件是否为空
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        // 判断文件大小是否超过限制
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        // 判断文件名是否合法
        String filename = file.getOriginalFilename();
        if (filename == null
                || filename.isBlank()
                || filename.length() > 255
                || !filename.toLowerCase(Locale.ROOT)
                .endsWith(".mp4")) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
        // 判断文件类型是否为mp4
        if (!"video/mp4".equalsIgnoreCase(
                file.getContentType())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }
    };

    // 构建媒体记录
    private Media buildMedia(
            MultipartFile file,
            Long userId,
            String objectKey){
        Media media = new Media();
        media.setUserId(userId);
        media.setMediaName(file.getOriginalFilename());
        media.setObjectKey(objectKey);
        media.setFileSize(file.getSize());
        media.setContentType(file.getContentType());
        media.setStatus(MediaStatus.UPLOADING.getCode());
        return media;
    };

    // 上传失败后的处理
    private void handleUploadFailure(Media media) {
        // 尝试清理 MinIO 中可能残留的文件
        try {
            objectStorageService.delete(
                    media.getObjectKey());

        } catch (Exception e) {
            log.error("残留文件清理失败，objectKey={}",
                    media.getObjectKey(), e);
        }
        // 尝试更新数据库状态
        try {
            Media updateMedia = new Media();

            updateMedia.setId(media.getId());
            updateMedia.setStatus(
                    MediaStatus.FAILED.getCode());

            if (mediaMapper.updateById(updateMedia) != 1) {
                log.error("失败状态更新未生效，mediaId={}",
                        media.getId());
            }
        } catch (Exception e) {
            log.error("失败状态更新异常，mediaId={}",
                    media.getId(), e);
        }
    }

    // 实体转换
    private MediaVO convertToVO(Media media){
        MediaVO vo = new MediaVO();

        BeanUtils.copyProperties(media, vo);

        return vo;
    }

}
