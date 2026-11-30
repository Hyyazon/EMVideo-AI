package com.hyya.emvideoai.domain.dto;

import dev.langchain4j.model.output.structured.Description;

import java.util.List;

public record VideoSummary(

        @Description("概括视频核心内容的摘要，不超过200字")
        String summary,

        @Description("视频中最重要的3到5个关键词")
        List<String> keywords,

        @Description("视频中明确提到的主要知识点")
        List<String> keyPoints

) {
}
