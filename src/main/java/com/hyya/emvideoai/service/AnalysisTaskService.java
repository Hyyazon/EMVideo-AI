package com.hyya.emvideoai.service;

public interface AnalysisTaskService {

    Long submitTask(Long mediaId);

    void retryTask(Long taskId);

}
