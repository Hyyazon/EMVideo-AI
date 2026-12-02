package com.hyya.emvideoai.domain.dto;

import com.hyya.emvideoai.domain.pojo.AnalysisTask;
import lombok.Data;

@Data
public class AnalysisTaskDetailDTO extends AnalysisTask {

    private Integer mediaStatus;

    private Boolean hasActiveTask;
}