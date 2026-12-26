package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.dto.TranscriptSegment;

import java.nio.file.Path;
import java.util.List;

public interface SegmentedASRService {

    List<TranscriptSegment> transcribe(
            Path audioPath,
            int segmentSeconds
    );
}