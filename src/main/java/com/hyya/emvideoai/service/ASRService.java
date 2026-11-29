package com.hyya.emvideoai.service;

import java.nio.file.Path;

public interface ASRService {

    String transcribe(Path audioPath);

}
