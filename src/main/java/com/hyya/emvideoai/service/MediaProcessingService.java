package com.hyya.emvideoai.service;

import java.nio.file.Path;

public interface MediaProcessingService {

    /**
     * 准备音频
     * @param objectKey 对象存储中的视频文件路径
     * @param audioPath 音频文件保存路径
     */
    void prepareAudio(String objectKey, Path audioPath);
}