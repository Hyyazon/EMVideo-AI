package com.hyya.emvideoai.controller;

import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.domain.vo.MediaVO;
import com.hyya.emvideoai.service.MediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "媒体资源管理")
@RestController
@RequestMapping("/media")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class MediaController {

    private final MediaService mediaService;

    @Operation(summary = "上传视频")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<MediaVO> upload(
            @RequestParam("file") MultipartFile file) {
        return Result.success(mediaService.upload(file));
    }
}