package com.hyya.emvideoai.service;

import com.hyya.emvideoai.domain.vo.MediaVO;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

public interface MediaService {

    // 主业务方法
    MediaVO upload(MultipartFile file);

}
