package com.hyya.emvideoai.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class MediaPlayVO {

    private String url;

    private Integer expirySeconds;

}