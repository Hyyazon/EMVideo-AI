package com.hyya.emvideoai.support;

import com.hyya.emvideoai.domain.pojo.Media;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.enums.MediaStatus;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.mapper.AnalysisTaskMapper;
import com.hyya.emvideoai.mapper.MediaMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class MediaDeletionTransactionService {

    private final MediaMapper mediaMapper;

    private final AnalysisTaskMapper analysisTaskMapper;

    @Transactional(
            isolation = Isolation.READ_COMMITTED,
            rollbackFor = Exception.class
    )
    public Media prepareDeletion(
            Long mediaId,
            Long userId) {

        // 1：获取媒体行锁并校验归属
        Media media = mediaMapper.selectOwnedMediaForUpdate(mediaId, userId);
        if (media == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        // 2：判断媒体是否允许删除
        Integer status = media.getStatus();
        if (Objects.equals(status, MediaStatus.UPLOADING.getCode())) {
            throw new BusinessException(ErrorCode.MEDIA_UPLOADING);
        }

        if (Objects.equals(status, MediaStatus.DELETING.getCode())) {
            throw new BusinessException(ErrorCode.MEDIA_DELETING);
        }

        // 防御性校验
        if (!Objects.equals(status, MediaStatus.AVAILABLE.getCode())
                && !Objects.equals(status, MediaStatus.FAILED.getCode())) {
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 3：检查是否存在活动分析任务
        if (analysisTaskMapper.selectActiveTask(mediaId) != null) {
            throw new BusinessException(ErrorCode.MEDIA_HAS_ACTIVE_TASK);
        }

        // 4：条件更新为 DELETING
        if (mediaMapper.markDeleting(mediaId, userId) != 1){
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 5：同步 Java 对象中的状态
        media.setStatus(MediaStatus.DELETING.getCode());
        log.info("媒体已进入删除状态，mediaId={}, userId={}", mediaId, userId);

        // 6：返回媒体对象
        return media;
    }

    @Transactional(
            isolation = Isolation.READ_COMMITTED,
            rollbackFor = Exception.class
    )
    public void finalizeDeletion(
            Long mediaId,
            String objectKey) {

        // 1. 获取媒体行锁
        Media media = mediaMapper.selectByIdForUpdate(mediaId);

        // 2. 如果媒体记录不存在，直接返回
        //    视为已经删除成功
        if (media == null) {
            return;
        }

        // 3. 校验媒体是否处于 DELETING 状态
        if (!Objects.equals(media.getStatus(), MediaStatus.DELETING.getCode())) {
            log.error("媒体删除状态异常，mediaId={}, status={}", mediaId, media.getStatus());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 4. 校验 objectKey 是否与数据库中的一致
        if (!Objects.equals(media.getObjectKey(), objectKey)) {
            log.error("媒体删除对象标识不一致，mediaId={}", mediaId);
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 5. 防御性检查是否存在活动分析任务
        if (analysisTaskMapper.selectActiveTask(mediaId) != null) {
            log.error("删除阶段发现活动分析任务，mediaId={}", mediaId);
            throw new BusinessException(ErrorCode.MEDIA_HAS_ACTIVE_TASK);
        }

        // 6. 删除全部历史分析任务
        int deletedTasks = analysisTaskMapper.deleteByMediaId(mediaId);

        // 7. 删除媒体记录
        if (mediaMapper.deleteById(mediaId) != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }

        // 8. 记录处理结果
        log.info("媒体数据库清理完成，mediaId={}, deletedTasks={}", mediaId, deletedTasks);

    }

}
