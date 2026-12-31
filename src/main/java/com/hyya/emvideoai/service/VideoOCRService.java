package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.OCRFrame;

import java.nio.file.Path;
import java.util.List;

public interface VideoOCRService {

    /**
     * 对视频进行帧采样及文字识别
     *
     * @param videoPath 视频文件路径
     * @param intervalSeconds 采样间隔
     * @return 视频帧文字识别结果
     */
    List<OCRFrame> recognize(
            Path videoPath,
            int intervalSeconds
    );
}