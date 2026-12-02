package com.hyya.emvideoai.controller;

import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.common.Result;
import com.hyya.emvideoai.domain.dto.AnalysisTaskPageQueryDTO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskListVO;
import com.hyya.emvideoai.domain.vo.AnalysisTaskVO;
import com.hyya.emvideoai.service.AnalysisTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

@Tag(name = "视频分析", description = "视频分析相关接口")
@Slf4j
@RestController
@RequestMapping("/analysis/tasks")
@RequiredArgsConstructor
public class AnalysisTaskController {

    private final AnalysisTaskService analysisTaskService;

    /**
     * 提交视频分析任务
     * @param mediaId 视频ID
     * @return 任务ID
     */
    @Operation(summary = "提交视频分析任务")
    @PostMapping
    public Result<Long> submitTask(@RequestParam Long mediaId) {

        Long taskId = analysisTaskService.submitTask(mediaId);

        return Result.success(taskId);
    }

    @Operation(summary = "获取任务状态")
    @GetMapping("/taskId")
    public Result<Long> getTaskStatus() {
        return null;
    }

    @Operation(summary = "重试任务")
    @PostMapping("/{taskId}/retry")
    public Result<Void> retryTask(@PathVariable Long taskId) {

        analysisTaskService.retryTask(taskId);

        return Result.success();
    }

    @Operation(summary = "获取任务详情")
    @GetMapping("/{taskId}")
    public Result<AnalysisTaskVO> getTaskDetail(
            @PathVariable Long taskId) {

        return Result.success(analysisTaskService.getTaskDetail(taskId));
    }

//    @Operation(summary = "分页查询任务列表")
//    @GetMapping
//    public Result<PageResult<AnalysisTaskListVO>> pageQuery(
//            AnalysisTaskPageQueryDTO query) {
//
//        return Result.success(
//                analysisTaskService.pageQuery(query)
//        );
//    }

    @Operation(summary = "分页查询任务列表")
    @GetMapping
    public Result<PageResult<AnalysisTaskListVO>> pageQuery(
            AnalysisTaskPageQueryDTO query,
            HttpServletRequest request) {

        log.info("请求参数：{}", request.getQueryString());
        log.info("绑定结果：{}", query);

        return Result.success(
                analysisTaskService.pageQuery(query)
        );
    }

}