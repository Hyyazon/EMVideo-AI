package com.hyya.emvideoai.task;

import com.hyya.emvideoai.service.MediaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class MediaRecoveryTask {

    private final int fixedMsTime = 60 * 60 * 1000; // 间隔1小时执行1次
//    private final int fixedTime = 10000; // 间隔10秒执行1次
    private final MediaService mediaService;

    @Scheduled(fixedDelay = fixedMsTime)
    public void recoverDeletingMedia() {

        log.info("开始恢复异常删除的媒体资源");

        mediaService.recoverDeletingMedia();
    }
}