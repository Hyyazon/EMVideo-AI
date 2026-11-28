package com.hyya.emvideoai.service;

import com.hyya.emvideoai.common.PageResult;
import com.hyya.emvideoai.domain.vo.MediaPlayVO;
import com.hyya.emvideoai.domain.vo.MediaVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface MediaService {

    // 主业务方法
    MediaVO upload(MultipartFile file);

    PageResult<MediaVO> pageQuery(Integer pageNum, Integer pageSize);

    MediaVO getById(Long mediaId);

    MediaPlayVO getPlayUrl(Long mediaId);

    void deleteById(Long mediaId);

    void recoverDeletingMedia();

}
