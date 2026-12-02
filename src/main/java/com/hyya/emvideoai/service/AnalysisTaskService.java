package com.hyya.emvideoai.service;

import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.domain.dto.AnalysisTaskPageQueryDTO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskListVO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskVO;

public interface AnalysisTaskService {

    Long submitTask(Long mediaId);

    void retryTask(Long taskId);

    AnalysisTaskVO getTaskDetail(Long taskId);

    PageResult<AnalysisTaskListVO> pageQuery(AnalysisTaskPageQueryDTO query);


}
