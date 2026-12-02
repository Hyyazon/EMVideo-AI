package com.hyya.emvideoai.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.domain.vo.MediaPlayVO;
import com.hyya.emvideoai.domain.vo.MediaVO;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFprobeService;
import com.hyya.emvideoai.infrastructure.media.MediaMetadata;
import com.hyya.emvideoai.mapper.MediaMapper;
import com.hyya.emvideoai.service.MediaService;
import com.hyya.emvideoai.service.ObjectStorageService;
import com.hyya.emvideoai.support.MediaDeletionTransactionService;
import com.hyya.emvideoai.utils.FileHashUtils;
import com.hyya.emvideoai.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaServiceImpl implements MediaService {

    private final MediaMapper mediaMapper;

    private final ObjectStorageService objectStorageService;

    private final FFprobeService fFprobeService;

    private final MediaDeletionTransactionService mediaDeletionTransactionService;

    private static final long MAX_FILE_SIZE = 100L * 1024 * 1024;

    private static final int PLAY_URL_EXPIRY_SECONDS = 300;

    private static final int DELETION_RECOVERY_DELAY_MINUTES = 10;

    public static final int MAX_DURATION_MS = 1000 * 60 * 5;

    /**
     * 上传媒体文件
     * @param file 媒体文件
     * @return 媒体文件信息
     */
    @Override
    public MediaVO upload(MultipartFile file) {

        Long userId = SecurityUtils.getCurrentUserId();

        validateFile(file);

        Path tempFile = null;

        try {
            // 1. 保存临时文件
            tempFile = Files.createTempFile("media-", ".mp4");
            file.transferTo(tempFile);

            // 2. 计算文件哈希
            String fileHash = FileHashUtils.calculateSha256(tempFile);

            // 3. 提前判断重复文件
            Media existingMedia = findByFileHash(userId, fileHash);

            if (existingMedia != null) {
                return handleExistingMedia(existingMedia, tempFile);
            }

            // 4. 获取并校验媒体信息
            MediaMetadata metadata =
                    fFprobeService.probe(tempFile);

            validateMediaMetadata(metadata);

            // 5. 生成 ObjectKey
            String objectKey = "videos/"
                    + userId + "/"
                    + UUID.randomUUID() + ".mp4";

            // 6. 构建媒体记录
            Media media = buildMedia(file, userId, objectKey);

            media.setFileHash(fileHash);
            media.setDurationMs(metadata.durationMs());
            media.setFileSize(Files.size(tempFile));
            media.setStatus(MediaStatus.UPLOADING.getCode());

            // 7. 插入媒体记录
            Media conflictMedia = insertMedia(media);

            if (conflictMedia != null) {
                return handleExistingMedia(conflictMedia, tempFile);
            }

            // 8. 上传 MinIO
            uploadToStorage(media, tempFile);

            // 9. 更新媒体状态
            markMediaAvailable(media);

            // 10. 查询并返回结果
            Media savedMedia =
                    mediaMapper.selectById(media.getId());

            if (savedMedia == null) {
                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR);
            }

            return convertToVO(savedMedia);

        } catch (IOException e) {

            log.error("临时视频文件处理失败", e);

            throw new BusinessException(
                    ErrorCode.STORAGE_ERROR);

        } finally {
            deleteTempFile(tempFile);
        }
    }


    /**
     * 根据用户id和文件哈希值查询是否有重复文件
     * @param userId 用户id
     * @param fileHash 文件哈希值
     * @return 媒体文件信息
     */

    private Media findByFileHash(Long userId, String fileHash){
        LambdaQueryWrapper<Media> queryWrapper = new LambdaQueryWrapper<Media>()
                .eq(Media::getUserId, userId)
                .eq(Media::getFileHash, fileHash);

        return mediaMapper.selectOne(queryWrapper);
    }

    /**
     * 处理已经存在的媒体
     * @param media 媒体文件信息
     * @param tempFile 临时文件
     * @return 媒体文件信息
     */
    private MediaVO handleExistingMedia(
            Media media, Path tempFile) {

        Integer status = media.getStatus();

        // 已经上传成功，直接返回
        if (Objects.equals(
                status, MediaStatus.AVAILABLE.getCode())) {

            return convertToVO(media);
        }

        // 正在上传
        if (Objects.equals(
                status, MediaStatus.UPLOADING.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_UPLOADING);
        }

        // 上一次上传失败
        if (Objects.equals(
                status, MediaStatus.FAILED.getCode())) {

            // 重试机制
            return retryUpload(media, tempFile);
        }

        // 正在删除
        if (Objects.equals(
                status, MediaStatus.DELETING.getCode())) {

            throw new BusinessException(
                    ErrorCode.MEDIA_DELETING);
        }

        // 未知状态
        log.error("未知媒体状态，mediaId={}, status={}",
                media.getId(), status);

        throw new BusinessException(
                ErrorCode.INTERNAL_SERVER_ERROR);
    }

    /**
     * 重试上传
     * @param media 媒体文件信息
     * @param tempFile 临时文件
     * @return 媒体文件信息
     */
    private MediaVO retryUpload(
            Media media, Path tempFile) {
        // 保存旧objectKey并生成新的objectKey
        String oldObjectKey = media.getObjectKey();
        String newObjectKey = "videos/"
                + media.getUserId() + "/"
                + UUID.randomUUID() + ".mp4";
        // 执行条件更新，确保更新的是旧objectKey对应的记录
        LambdaUpdateWrapper<Media> updateWrapper = new LambdaUpdateWrapper<Media>()
                .eq(Media::getId, media.getId())
                .eq(Media::getUserId, media.getUserId())
                .eq(Media::getObjectKey, oldObjectKey)
                .eq(Media::getStatus, MediaStatus.FAILED.getCode())
                .set(Media::getStatus, MediaStatus.UPLOADING.getCode())
                .set(Media::getObjectKey, newObjectKey);
        if(mediaMapper.update(null, updateWrapper) != 1){
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);
        }
        // 同步当前 Java 对象
        media.setObjectKey(newObjectKey);
        media.setStatus(MediaStatus.UPLOADING.getCode());
        // 尝试删除旧文件
        try {
            objectStorageService.delete(oldObjectKey);
        } catch (Exception e) {
            log.warn("旧媒体对象清理失败，mediaId={}, objectKey={}",
                    media.getId(), oldObjectKey, e);
        }
        // 上传新的文件
        uploadToStorage(media, tempFile);
        // 更新数据库状态
        markMediaAvailable(media);
        // 重新查询媒体记录
        Media savedMedia =
                mediaMapper.selectById(media.getId());
        if (savedMedia == null) {
            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);
        }
        // 返回媒体记录
        return convertToVO(savedMedia);
    }

    /**
     * 插入媒体记录到数据库
     * @param media 媒体文件信息
     * @return 媒体文件信息
     */
    private Media insertMedia(Media media) {
        try {

            if (mediaMapper.insert(media) != 1) {
                throw new BusinessException(
                        ErrorCode.INTERNAL_SERVER_ERROR);
            }
            return null;

        } catch (DuplicateKeyException e) {

            Media existingMedia = findByFileHash(
                    media.getUserId(),
                    media.getFileHash()
            );

            if (existingMedia != null) {
                return existingMedia;
            }

            log.error(
                    "媒体记录插入发生唯一键冲突，userId={}, fileHash={}",
                    media.getUserId(),
                    media.getFileHash(),
                    e
            );

            throw new BusinessException(
                    ErrorCode.DATA_CONFLICT);
        }
    }


    /**
     * 上传媒体文件到存储服务
     * @param media 媒体文件信息
     * @param tempFile 临时文件
     */
    private void uploadToStorage(Media media, Path tempFile) {

        try (InputStream inputStream =
                     Files.newInputStream(tempFile)) {

            objectStorageService.upload(
                    media.getObjectKey(),
                    inputStream,
                    media.getFileSize(),
                    "video/mp4"
            );

        } catch (Exception e) {

            handleUploadFailure(media);
            log.error(
                    "视频上传失败，mediaId={}",
                    media.getId(),
                    e
            );
            throw new BusinessException(
                    ErrorCode.STORAGE_ERROR);
        }
    }

    /**
     * 标记媒体为可用状态
     * @param media 媒体文件信息
     */
    private void markMediaAvailable(Media media) {

        try {

            LambdaUpdateWrapper<Media> updateWrapper =
                    new LambdaUpdateWrapper<Media>()
                            .eq(Media::getId, media.getId())
                            .eq(Media::getUserId, media.getUserId())
                            .eq(Media::getStatus, MediaStatus.UPLOADING.getCode())
                            .eq(Media::getObjectKey, media.getObjectKey())
                            .set(Media::getStatus,
                                    MediaStatus.AVAILABLE.getCode());

            if (mediaMapper.update(null, updateWrapper) != 1) {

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

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR);
        }
    }

    /**
     * 删除临时文件
     * @param tempFile 临时文件
     */
    private void deleteTempFile(Path tempFile) {

        if (tempFile == null) {
            return;
        }

        try {
            Files.deleteIfExists(tempFile);
        } catch (IOException e) {
            log.warn("临时文件删除失败，path={}", tempFile, e);
        }
    }


    /**
     * 校验视频信息
     * @param mediaMetadata 视频信息
     */
    private void validateMediaMetadata(MediaMetadata mediaMetadata) {
        // 校验媒体格式
        boolean supportedFormat = Arrays.asList(
                mediaMetadata.formatName().split(",")
        ).contains("mp4");
        if (!supportedFormat) {
            throw new BusinessException(ErrorCode.INVALID_FILE_FORMAT);
        }
        // 校验视频流，允许没有音轨的视频上传
        if (!mediaMetadata.hasVideo()) {
            throw new BusinessException(
                    ErrorCode.INVALID_FILE_NO_VIDEO_STREAM);
        }
        // 校验视频时长
        if (mediaMetadata.durationMs() > MAX_DURATION_MS) {
            throw new BusinessException(ErrorCode.INVALID_FILE_DURATION);
        }
    }

    /**
     * 视频分页查询
     * @param pageNum 页码
     * @param pageSize 页大小
     * @return 分页结果
     */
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

    /**
     * 根据 id 获取视频
     * @param mediaId 视频id
     * @return 视频信息
     */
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

    /**
     * 获取视频播放地址
     * @param mediaId 视频id
     * @return 播放地址
     */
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

    /**
     * 主动删除视频
     * @param mediaId 视频id
     */
    @Override
    public void deleteById(Long mediaId) {

        if (mediaId == null || mediaId <= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        Long userId = SecurityUtils.getCurrentUserId();

        // 申请删除资格
        Media media = mediaDeletionTransactionService.prepareDeletion(mediaId, userId);

        // 执行实际删除
        executeDeletion(media);
    }

    /**
     * 定时删除视频
     */
    @Override
    public void recoverDeletingMedia() {

        // 按数据库时间筛选删除中超过十分钟的媒体，每批最多处理 100 条
        LambdaQueryWrapper<Media> wrapper = new LambdaQueryWrapper<Media>()
                .eq(Media::getStatus, MediaStatus.DELETING.getCode())
                .apply("update_time < DATE_SUB(NOW(), INTERVAL {0} MINUTE)", DELETION_RECOVERY_DELAY_MINUTES)
                .orderByAsc(Media::getUpdateTime, Media::getId)
                .last("LIMIT 100");

        List<Media> deletingMediaList = mediaMapper.selectList(wrapper);

        // 删除视频
        for (Media media : deletingMediaList) {
            try {
                executeDeletion(media);
            } catch (Exception e) {
                log.error("异常媒体恢复失败，mediaId={}", media.getId(), e);
            }
        }

    }

    /**
     * 删除视频逻辑
     * @param media 媒体文件信息
     */
    private void executeDeletion(Media media) {

        Long mediaId = media.getId();
        String objectKey = media.getObjectKey();

        // 1. 删除 MinIO 对象
        try {
            objectStorageService.delete(objectKey);
        } catch (Exception e) {
            log.error("视频文件删除失败，mediaId={}", mediaId, e);
            throw new BusinessException(ErrorCode.STORAGE_ERROR);
        }

        // 2. 清理数据库记录
        mediaDeletionTransactionService.finalizeDeletion(mediaId, objectKey);

        // 此时数据库事务已经成功提交
        log.info("媒体及分析记录删除完成，mediaId={}", mediaId);
    }

    /**
     * 文件校验
     * @param file 文件
     */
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

    /**
     * 构建媒体记录
     * @param file 文件
     * @param userId 用户id
     * @param objectKey 对象存储的key
     * @return 媒体记录
     */
    private Media buildMedia(
            MultipartFile file, Long userId, String objectKey){
        Media media = new Media();
        media.setUserId(userId);
        media.setMediaName(file.getOriginalFilename());
        media.setObjectKey(objectKey);
        media.setFileSize(file.getSize());
        media.setContentType(file.getContentType());
        media.setStatus(MediaStatus.UPLOADING.getCode());
        return media;
    }

    /**
     * 上传失败后的处理
     * @param media 媒体文件信息
     */
    private void handleUploadFailure(Media media) {

        // 清理本次上传可能残留的对象
        try {

            objectStorageService.delete(
                    media.getObjectKey());

        } catch (Exception e) {

            log.error("残留文件清理失败，objectKey={}", media.getObjectKey(), e);
        }

        // 仅更新属于本次上传尝试的记录
        try {

            LambdaUpdateWrapper<Media> updateWrapper =
                    new LambdaUpdateWrapper<Media>()
                            .eq(Media::getId, media.getId())
                            .eq(Media::getUserId, media.getUserId())
                            .eq(Media::getObjectKey, media.getObjectKey())
                            .eq(Media::getStatus, MediaStatus.UPLOADING.getCode())
                            .set(Media::getStatus, MediaStatus.FAILED.getCode());

            if (mediaMapper.update(null, updateWrapper) != 1) {
                log.warn("失败状态更新未生效，mediaId={}, objectKey={}", media.getId(), media.getObjectKey());
            }

        } catch (Exception e) {
            log.error("失败状态更新异常，mediaId={}", media.getId(), e
            );
        }
    }

    /**
     * 实体转换
     * @param media 媒体文件信息
     * @return 媒体文件信息
     */
    private MediaVO convertToVO(Media media){
        MediaVO vo = new MediaVO();

        BeanUtils.copyProperties(media, vo);

        return vo;
    }

    /**
     * 校验媒体文件归属
     * @param mediaId 媒体文件ID
     * @return 媒体文件信息
     */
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
