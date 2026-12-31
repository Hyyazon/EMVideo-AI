package com.hyya.emvideoai.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
@AllArgsConstructor
public enum ErrorCode {

    // ==================== 通用与用户认证 1xxx ====================

    INVALID_REQUEST(
            1000, "请求参数错误", HttpStatus.BAD_REQUEST),

    USER_ALREADY_EXISTS(
            1001, "用户名已存在", HttpStatus.CONFLICT),

    USER_NOT_FOUND(
            1002, "用户不存在", HttpStatus.NOT_FOUND),

    INVALID_CREDENTIALS(
            1003, "用户名或密码错误", HttpStatus.UNAUTHORIZED),

    DATA_CONFLICT(
            1004, "数据状态冲突", HttpStatus.CONFLICT),

    UNAUTHORIZED(
            1005, "未授权", HttpStatus.UNAUTHORIZED),

    RESOURCE_NOT_FOUND(
            1006, "请求资源不存在", HttpStatus.NOT_FOUND),


    // ==================== 媒体与文件处理 2xxx ====================

    MEDIA_NOT_AVAILABLE(
            2001, "当前视频资源不可用", HttpStatus.CONFLICT),

    MEDIA_UPLOADING(
            2002, "媒体上传中", HttpStatus.CONFLICT),

    MEDIA_UPLOAD_FAILED(
            2003, "媒体上传失败", HttpStatus.CONFLICT),

    MEDIA_DELETING(
            2004, "媒体删除中", HttpStatus.CONFLICT),

    INVALID_FILE_FORMAT(
            2101, "文件格式无效", HttpStatus.BAD_REQUEST),

    INVALID_FILE_DURATION(
            2102, "文件时长不符合限制", HttpStatus.BAD_REQUEST),

    INVALID_FILE_NO_VIDEO_STREAM(
            2103, "文件不存在视频流", HttpStatus.BAD_REQUEST),

    INVALID_FILE_SIZE(
            2104, "文件大小超出限制", HttpStatus.BAD_REQUEST),

    MEDIA_PROCESS_TIMEOUT(
            2201, "媒体处理超时", HttpStatus.INTERNAL_SERVER_ERROR),

    MEDIA_PROBE_FAILED(
            2202, "媒体信息探测失败", HttpStatus.INTERNAL_SERVER_ERROR),

    AUDIO_EXTRACT_FAILED(
            2203, "音频提取失败", HttpStatus.INTERNAL_SERVER_ERROR),

    MEDIA_HAS_ACTIVE_TASK(2204, "媒体存在正在等待或执行的分析任务，暂时无法删除", HttpStatus.CONFLICT),

    AUDIO_SEGMENT_FAILED(2205, "音频切分失败", HttpStatus.INTERNAL_SERVER_ERROR),

    VIDEO_FRAME_EXTRACT_FAILED(2207, "视频帧提取失败", HttpStatus.INTERNAL_SERVER_ERROR),


    // ==================== ASR 语音识别 3xxx ====================

    ASR_REQUEST_FAILED(
            3001, "语音识别服务调用失败", HttpStatus.BAD_GATEWAY),

    ASR_RATE_LIMITED(
            3002, "语音识别服务暂时繁忙", HttpStatus.SERVICE_UNAVAILABLE),

    ASR_TIMEOUT(
            3003, "语音识别服务超时", HttpStatus.GATEWAY_TIMEOUT),

    ASR_INVALID_RESPONSE(
            3004, "语音识别服务响应异常", HttpStatus.BAD_GATEWAY),

    ASR_INVALID_AUDIO(
            3005, "音频文件无效", HttpStatus.BAD_REQUEST),

    // ==================== LLM 大语言模型 4xxx ====================

    LLM_REQUEST_FAILED(4001, "大语言模型调用失败", HttpStatus.BAD_GATEWAY),

    LLM_RATE_LIMITED(4002, "大语言模型服务暂时繁忙", HttpStatus.SERVICE_UNAVAILABLE),

    LLM_TIMEOUT(4003, "大语言模型调用超时", HttpStatus.GATEWAY_TIMEOUT),

    LLM_INVALID_RESPONSE(4004, "大语言模型响应异常", HttpStatus.BAD_GATEWAY),

    LLM_INVALID_INPUT(4005, "模型输入文本无效", HttpStatus.BAD_REQUEST),

    LLM_INPUT_TOO_LONG(4006, "模型输入文本超出长度限制", HttpStatus.BAD_REQUEST),

    // ==================== 系统与基础设施 5xxx ====================

    INTERNAL_SERVER_ERROR(
            5000, "服务器内部错误", HttpStatus.INTERNAL_SERVER_ERROR),

    STORAGE_ERROR(
            5001, "对象存储操作失败", HttpStatus.INTERNAL_SERVER_ERROR),

    // ==================== 语音转文字 6xxx ====================

    NO_VALID_TRANSCRIPT(6001, "视频中未识别到有效语音内容", HttpStatus.UNPROCESSABLE_ENTITY),


    // ==================== 资源限制 7xxx ====================

    SERVER_BUSY(
            7001, "服务器繁忙", HttpStatus.SERVICE_UNAVAILABLE),

    TASK_STATE_CONFLICT(7002, "任务状态冲突", HttpStatus.CONFLICT),

    TASK_NOT_RETRYABLE(7003, "任务不可重试", HttpStatus.CONFLICT),

    TASK_RETRY_LIMIT_EXCEEDED(7004, "任务重试次数超出限制", HttpStatus.CONFLICT),

    ACTIVE_TASK_EXISTS(7005, "存在未完成的任务", HttpStatus.CONFLICT),

    TASK_INTERRUPTED(7006, "任务异常中断，已达到自动恢复次数上限", HttpStatus.CONFLICT),

    TASK_EXECUTION_TIMEOUT(7007, "任务执行超时", HttpStatus.CONFLICT),

    // ==================== OCR 图像文字识别 8xxx ====================

    OCR_REQUEST_FAILED(
            8001, "图像识别服务调用失败", HttpStatus.BAD_GATEWAY),

    OCR_RATE_LIMITED(
            8002, "图像识别服务暂时繁忙", HttpStatus.SERVICE_UNAVAILABLE),

    OCR_TIMEOUT(
            8003, "图像识别服务超时", HttpStatus.GATEWAY_TIMEOUT),

    OCR_INVALID_RESPONSE(
            8004, "图像识别服务响应异常", HttpStatus.BAD_GATEWAY),

    OCR_INVALID_IMAGE(
            8005, "图像文件无效", HttpStatus.BAD_REQUEST);


    private final int code;

    private final String message;

    private final HttpStatus httpStatus;
}
