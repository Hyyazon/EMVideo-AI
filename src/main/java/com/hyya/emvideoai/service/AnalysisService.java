package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.VideoAnalysisResult;

public interface AnalysisService {

    String transcribeMedia(Long mediaId);

    VideoAnalysisResult analyzeMedia(Long mediaId);

}