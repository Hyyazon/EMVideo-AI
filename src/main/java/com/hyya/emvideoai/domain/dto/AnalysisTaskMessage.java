package com.hyya.emvideoai.domain.dto;

public record AnalysisTaskMessage(
        Long eventId,
        Long taskId,
        Integer expectedExecutionVersion,
        Integer schemaVersion
) {



}
