package com.hyya.emvideoai.service.impl;

import com.hyya.emvideoai.domain.dto.AudioSegment;
import com.hyya.emvideoai.domain.dto.TranscriptDocument;
import com.hyya.emvideoai.domain.dto.TranscriptSegment;
import com.hyya.emvideoai.enums.ErrorCode;
import com.hyya.emvideoai.exception.BusinessException;
import com.hyya.emvideoai.infrastructure.media.FFmpegService;
import com.hyya.emvideoai.service.ASRService;
import com.hyya.emvideoai.service.SegmentedASRService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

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
public class SegmentedASRServiceImpl
        implements SegmentedASRService {

    private final FFmpegService ffmpegService;

    private final ASRService asrService;

    @Override
    public List<TranscriptSegment> transcribe(
            Path audioPath,
            int segmentSeconds
    ) {

        // 参数校验
        if (audioPath == null
                || !Files.isRegularFile(audioPath)
                || !Files.isReadable(audioPath)) {
            throw new IllegalArgumentException("音频文件不存在或不可读");
        }

        if(segmentSeconds <= 0){
            throw new IllegalArgumentException("分段时长必须大于0");
        }

        // 创建临时目录
        Path segmentDirectory = null;
        try {
            segmentDirectory =
                    Files.createTempDirectory("asr-segments-");

            // 音频切分
            List<AudioSegment> audioSegments =
                    ffmpegService.splitAudio(
                            audioPath,
                            segmentDirectory,
                            segmentSeconds
                    );

            // 逐个ASR
            List<TranscriptSegment> transcriptSegments = new ArrayList<>();
            for (AudioSegment segment : audioSegments) {

                // ASR
                String text = asrService.transcribe(
                        segment.audioPath()
                );

                // 校验ASR结果
                if (text == null) {
                    throw new BusinessException(ErrorCode.ASR_INVALID_RESPONSE);
                }

                text = text.strip();

                // 校验并构造 TranscriptSegment
                TranscriptSegment transcriptSegment =
                        new TranscriptSegment(
                                segment.index(),
                                segment.startMs(),
                                segment.endMs(),
                                text
                        );
                transcriptSegments.add(transcriptSegment);
            }

            // 校验ASR结果
            boolean allBlank = transcriptSegments.stream()
                    .allMatch(segment -> segment.text().isBlank());

            // 如果所有分段的ASR结果都是空的，则认为ASR请求失败
            if (allBlank) {
                throw new BusinessException(ErrorCode.ASR_REQUEST_FAILED);
            }

            return transcriptSegments;

        } catch (IOException e) {
            log.error("创建分段ASR临时目录失败，audioPath={}",
                    audioPath, e);

            throw new BusinessException(
                    ErrorCode.INTERNAL_SERVER_ERROR
            );
        } finally {
            deleteSegmentDirectory(segmentDirectory);
        }

    }

    /**
     * 删除分段ASR临时目录
     * @param directory 临时目录
     */
    private void deleteSegmentDirectory(Path directory) {

        if (directory == null) {
            return;
        }

        try {
            List<Path> paths;

            try (Stream<Path> stream = Files.walk(directory)) {
                paths = stream
                        .sorted(Comparator.reverseOrder())
                        .toList();
            }

            for (Path path : paths) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException | SecurityException e) {
                    log.warn("删除ASR临时文件失败，path={}", path, e);
                }
            }

        } catch (IOException | UncheckedIOException | SecurityException e) {
            log.warn("清理ASR临时目录失败，path={}", directory, e);
        }
    }

}