package com.hyya.emvideoai.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.hyya.emvideoai.domain.dto.UserLoginDTO;
import com.hyya.emvideoai.domain.dto.UserRegisterDTO;
import com.hyya.emvideoai.domain.pojo.User;
import com.hyya.emvideoai.domain.vo.UserLoginVO;

public interface AuthService extends IService<User> {

    void register(UserRegisterDTO userRegisterDTO);

    UserLoginVO login(UserLoginDTO dto);

}
