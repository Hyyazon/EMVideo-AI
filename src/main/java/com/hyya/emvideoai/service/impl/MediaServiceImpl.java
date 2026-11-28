package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.domain.vo.MediaPlayVO;
import com.hyya.emvideoai.domain.vo.MediaVO;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.MediaService;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.utils.SecurityUtils;
import io.minio.MinioClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaServiceImpl implements MediaService {

    private final MediaMapper mediaMapper;

    private final ObjectStorageService objectStorageService;

    private static final long MAX_FILE_SIZE =
            100L * 1024 * 1024;

    private static final int PLAY_URL_EXPIRY_SECONDS = 300;

    // 上传视频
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

    // 视频分页查询
    @Override
    public PageResult<MediaVO> pageQuery(Integer pageNum, Integer pageSize) {
        // 获取当前登录用户id
        Long userId = SecurityUtils.getCurrentUserId();

        // 校验分页查询参数
        if (pageNum == null || pageNum < 1
                || pageSize == null || pageSize < 1
                || pageSize > 100) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST);
        }

        // 查询当前用户的视频内容，可能有多个视频
        Page<Media> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<Media> wrapper = new LambdaQueryWrapper<Media>()
                .eq(Media::getUserId, userId)
                .ne(Media::getStatus, MediaStatus.DELETING.getCode())
                .orderByDesc(Media::getCreateTime, Media::getId);
        Page<Media> mediaPage = mediaMapper.selectPage(page, wrapper);

        // 封装为PageResult对象并返回
        List<MediaVO> mediaList = mediaPage.getRecords().stream()
                .map(this::convertToVO)
                .toList();

        return new PageResult<>(
                mediaPage.getTotal(),
                mediaPage.getCurrent(),
                mediaPage.getSize(),
                mediaList
        );
    }

    // 根据 id 获取视频
    @Override
    public MediaVO getById(Long mediaId) {
        // 1. 调用 getOwnedMedia()
        Media media = getOwnedMedia(mediaId);
        // 2. 判断资源是否处于 DELETING 状态
        if (Objects.equals(
                media.getStatus(),
                MediaStatus.DELETING.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_NOT_AVAILABLE);
        }
        // 3. 转换为 MediaVO 并返回
        return convertToVO(media);
    }

    // 获取视频播放地址
    @Override
    public MediaPlayVO getPlayUrl(Long mediaId) {
        // 1. 调用 getOwnedMedia()
        Media media = getOwnedMedia(mediaId);
        // 2. 判断资源是否处于 AVAILABLE 状态
        if (!Objects.equals(
                media.getStatus(),
                MediaStatus.AVAILABLE.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_NOT_AVAILABLE);
        }
        // 3. 生成预签名 URL，设置有效期
        int expireSecondTime = PLAY_URL_EXPIRY_SECONDS;
        String presignedUrl =
                objectStorageService.generatePresignedUrl(media.getObjectKey(), expireSecondTime);
        // 4. 返回 MediaPlayVO
        return new MediaPlayVO(presignedUrl, expireSecondTime);
    }

    // 主动删除视频
    @Override
    public void deleteById(Long mediaId) {
        // 1. 校验资源归属
        Media media = getOwnedMedia(mediaId);
        // 2. 校验资源状态
        if(Objects.equals(
                media.getStatus(),
                MediaStatus.UPLOADING.getCode())){
            throw new BusinessException(
                    ErrorCode.MEDIA_NOT_AVAILABLE);
        }
        // 3. 如果不是 DELETING，条件更新为 DELETING
        if (!Objects.equals(
                media.getStatus(),
                MediaStatus.DELETING.getCode())) {

            LambdaUpdateWrapper<Media> wrapper =
                    new LambdaUpdateWrapper<Media>()
                            .eq(Media::getId, mediaId)
                            .eq(Media::getUserId, media.getUserId())
                            .in(Media::getStatus,
                                    MediaStatus.AVAILABLE.getCode(),
                                    MediaStatus.FAILED.getCode())
                            .set(Media::getStatus,
                                    MediaStatus.DELETING.getCode());

            if (mediaMapper.update(null, wrapper) != 1) {
                throw new BusinessException(
                        ErrorCode.MEDIA_NOT_AVAILABLE);
            }
        }
        executeDeletion(media);
    }

    // 定时删除视频
    @Override
    public void recoverDeletingMedia() {
        // 查询状态为deleting，且十分钟还没删除的视频记录，每次最多100条
        LocalDateTime cutoffTime =
                LocalDateTime.now().minusMinutes(10);
//                LocalDateTime.now().minusMinutes(1); // 测试，1分钟
        LambdaQueryWrapper<Media> wrapper = new LambdaQueryWrapper<Media>()
                .eq(Media::getStatus, MediaStatus.DELETING.getCode())
                .lt(Media::getUpdateTime, cutoffTime)
                .orderByAsc(Media::getUpdateTime, Media::getId)
                .last("LIMIT 100");
        List<Media> deletingMediaList = mediaMapper.selectList(wrapper);
        // 删除视频
        for (Media media : deletingMediaList) {
            try {
                executeDeletion(media);
            } catch (Exception e) {
                log.error("异常媒体恢复失败，mediaId={}",
                        media.getId(), e);
            }
        }
    }

    // 删除视频逻辑
    private void executeDeletion(Media media) {
        Long mediaId = media.getId();
        // 1. 删除 MinIO 中的视频文件
        try {
            objectStorageService.delete(media.getObjectKey());
        } catch (Exception e) {
            log.error(
                    "视频文件删除失败，mediaId={}, objectKey={}",
                    mediaId, media.getObjectKey(), e);
            throw new BusinessException(
                    ErrorCode.STORAGE_ERROR);
        }
        // 2. 删除数据库中的媒体记录
        int rows = mediaMapper.deleteById(mediaId);
        if (rows == 0) {
            // 可能已经被其他线程删除
            Media existing = mediaMapper.selectById(mediaId);
            if (existing == null) {
                // 资源已经不存在，视为删除成功
                return;
            }
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);
        }
        // 处理异常及幂等性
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
    }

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
    }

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

    private Media getOwnedMedia(Long mediaId) {
        // 1. 校验 mediaId 是否合法
        if (mediaId == null || mediaId < 1) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 2. 获取当前登录用户 ID
        Long userId = SecurityUtils.getCurrentUserId();

        // 3. 根据 mediaId 和 userId 联合查询
        LambdaQueryWrapper<Media> wrapper = new LambdaQueryWrapper<Media>()
                .eq(Media::getId, mediaId)
                .eq(Media::getUserId, userId);
        Media media = mediaMapper.selectOne(wrapper);

        // 4. 如果查询结果为 null，抛出业务异常
        if (media == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 5. 返回 Media
        return media;
    }

}
