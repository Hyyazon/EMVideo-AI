package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.domain.dto.OCRFrame;
import com.hyya.emvideoai.domain.dto.VideoFrame;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.service.OCRService;
import com.hyya.emvideoai.service.VideoOCRService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class VideoOCRServiceImpl implements VideoOCRService {

    private final FFmpegService ffmpegService;

    private final OCRService ocrService;

    private static final int MAX_FRAMES = 120;

    @Override
    public List<OCRFrame> recognize(Path videoPath, int intervalSeconds) {

        //  参数校验
        if (videoPath == null
                || !Files.exists(videoPath)
                || !Files.isRegularFile(videoPath)
                || !Files.isReadable(videoPath)
                || intervalSeconds <= 0){
            throw new BusinessException(ErrorCode.INVALID_REQUEST);
        }

        // 创建临时目录处理
        Path tempDirectory = null;
        try {
            tempDirectory = Files.createTempDirectory("ocr-frames-");

            // 调用ffmpeg
            List<VideoFrame> videoFrames = ffmpegService.extractFrames(videoPath, tempDirectory, intervalSeconds);
            if (videoFrames == null || videoFrames.isEmpty()){
                throw new BusinessException(ErrorCode.VIDEO_FRAME_EXTRACT_FAILED);
            }

            // 检查帧数
            if (videoFrames.size() > MAX_FRAMES) {

                log.warn(
                        "视频帧数量超过限制，actual={}, max={}",
                        videoFrames.size(),
                        MAX_FRAMES
                );

                throw new BusinessException(
                        ErrorCode.INVALID_REQUEST
                );
            }

            // 调用OCR服务
            List<OCRFrame> ocrFrames = new ArrayList<>();
            for(VideoFrame videoFrame : videoFrames){
                String text = ocrService.recognize(videoFrame.imagePath());

                // 校验text
                if (text == null) {
                    throw new BusinessException(
                            ErrorCode.OCR_INVALID_RESPONSE
                    );
                }

                ocrFrames.add(
                        new OCRFrame(
                                videoFrame.index(),
                                videoFrame.timestampMs(),
                                text.strip()
                        )
                );

            }

            return ocrFrames;

        } catch (IOException e) {

            log.error("创建OCR临时目录失败", e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );

        } finally {
            cleanupTempDirectory(tempDirectory);
        }

    }

    /**
     * 清理临时目录
     *
     * @param tempDirectory 临时目录
     */
    private void cleanupTempDirectory(Path tempDirectory) {

        if (tempDirectory == null) {
            return;
        }

        List<Path> paths;

        // 先遍历文件，将路径保存下来
        try (Stream<Path> stream = Files.walk(tempDirectory)) {

            paths = stream
                    .sorted(Comparator.reverseOrder())
                    .toList();

        } catch (IOException | UncheckedIOException | SecurityException e) {

            log.warn(
                    "遍历临时目录失败，path={}",
                    tempDirectory,
                    e
            );

            return;
        }

        // 此时Stream已经关闭，再执行删除
        for (Path path : paths) {

            try {

                Files.deleteIfExists(path);

            } catch (IOException | SecurityException e) {

                log.warn(
                        "临时文件删除失败，path={}",
                        path,
                        e
                );
            }
        }
    }

}