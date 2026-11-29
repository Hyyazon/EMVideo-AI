package com.hyya.emvideoai.service;

import java.nio.file.Path;

public interface MediaProcessingService {

    void prepareAudio(String objectKey, Path audioPath);
}