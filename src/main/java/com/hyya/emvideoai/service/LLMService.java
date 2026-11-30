package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.VideoSummary;

public interface LLMService {

    VideoSummary summarize(String transcript);

}
