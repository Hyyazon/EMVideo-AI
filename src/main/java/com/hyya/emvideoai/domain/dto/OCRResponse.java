package com.hyya.emvideoai.domain.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

// 表示忽略 Java 对象中没有定义的 JSON 字段，例如 id、usage
@JsonIgnoreProperties(ignoreUnknown = true)
public record OCRResponse(
        List<Choice> choices
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Choice(
            Message message,

            // 表示将 JSON 中的 finish_reason 映射为 Java 对象中的 finishReason
            @JsonProperty("finish_reason")
            String finishReason
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            String content
    ) {
    }
}