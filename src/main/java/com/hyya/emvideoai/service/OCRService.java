package com.hyya.emvideoai.service;

import java.nio.file.Path;

public interface OCRService {

    /**
     * 识别图片中的文字
     *
     * @param imagePath 图片路径
     * @return 识别结果，无文字时允许返回空字符串
     */
    String recognize(Path imagePath);
}