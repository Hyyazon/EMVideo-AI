package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.ai.VideoAssistant;
import com.hyya.emvideoai.domain.dto.VideoSummary;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.service.LLMService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.Semaphore;

@Slf4j
@Service
@RequiredArgsConstructor
public class LLMServiceImpl implements LLMService {

    private final VideoAssistant videoAssistant;

    private final Semaphore semaphore = new Semaphore(3);

    private static final int MAX_INPUT_LENGTH = 10000;

    @Override
    public VideoSummary summarize(String transcript) {

        // 校验输入内容
        validateInput(transcript);

        // 尝试获取许可证
        if(!semaphore.tryAcquire()){
            log.error("服务器繁忙，请稍后再试");
            throw new BusinessException(ErrorCode.SERVER_BUSY);
        }

        try {

            // 调用LLM进行内容分析
            VideoSummary summary = callModel(transcript);

            // 校验输出内容
            validateSummary(summary);

            return summary;
        }
        finally {
            semaphore.release();
        }
    }

    private VideoSummary callModel(String transcript) {

        try {
            return videoAssistant.summarize(transcript);

        } catch (Exception e) {
            log.error("LLM调用异常，exceptionType={}",
                    e.getClass().getName());

            throw new BusinessException(ErrorCode.LLM_REQUEST_FAILED);
        }
    }

    private void validateInput(String transcript) {
        if(transcript == null || transcript.isBlank()){
            log.error("输入内容为空");
            throw new BusinessException(ErrorCode.LLM_INVALID_INPUT);
        }
        if(transcript.length() > MAX_INPUT_LENGTH){
            log.error("输入内容过长");
            throw new BusinessException(ErrorCode.LLM_INPUT_TOO_LONG);
        }
    }

    private void validateSummary(VideoSummary summary) {
        if (summary == null
                || summary.summary() == null
                || summary.summary().isBlank()
                || summary.keywords() == null
                || summary.keyPoints() == null) {
            log.error("LLM返回内容为空");
            throw new BusinessException(ErrorCode.LLM_INVALID_RESPONSE);
        }

        if (containsInvalidElement(summary.keywords())
                || containsInvalidElement(summary.keyPoints())) {

            throw new BusinessException(
                    ErrorCode.LLM_INVALID_RESPONSE);
        }

    }

    private boolean containsInvalidElement(List<String> values) {
        return values.stream()
                .anyMatch(value ->
                        value == null || value.isBlank());
    }


}