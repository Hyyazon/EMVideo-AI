package com.hyya.emvideoai.controller;

import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.domain.vo.MediaPlayVO;
import com.hyya.emvideoai.domain.vo.MediaVO;
import com.hyya.emvideoai.service.MediaService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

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

    @Operation(summary = "分页查询媒体资源")
    @GetMapping
    public Result<PageResult<MediaVO>> pageQuery(
            @RequestParam(defaultValue = "1") Integer pageNum,
            @RequestParam(defaultValue = "10") Integer pageSize) {

        return Result.success(
                mediaService.pageQuery(pageNum, pageSize)
        );
    }

    @Operation(summary = "根据ID查看视频详细")
    @GetMapping("/{id}")
    public Result<MediaVO> getById(
            @PathVariable("id") Long mediaId) {
        return Result.success(mediaService.getById(mediaId));
    }

    @Operation(summary = "根据ID获取媒体播放地址")
    @GetMapping("/{id}/play-url")
    public Result<MediaPlayVO> getPlayUrl(
            @PathVariable("id") Long mediaId) {
        return Result.success(mediaService.getPlayUrl(mediaId));
    }

    @Operation(summary = "根据ID删除媒体资源")
    @DeleteMapping("/{id}")
    public Result<Void> deleteById(
            @PathVariable("id") Long mediaId) {
        mediaService.deleteById(mediaId);
        return Result.success();
    }

}