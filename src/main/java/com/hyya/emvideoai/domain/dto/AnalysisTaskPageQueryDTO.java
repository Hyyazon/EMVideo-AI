package com.hyya.emvideoai.domain.dto;

import lombok.Data;

@Data
public class AnalysisTaskPageQueryDTO {

    private Integer page = 1;

    private Integer pageSize = 10;

    private Long mediaId;

    private Integer status;
}
