package com.hyya.emvideoai.domain.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.ToString;

@Data
@Schema(title = "用户注册")
public class UserRegisterDTO {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 4, max = 32, message = "用户名长度必须为4~32个字符")
    @Schema(description  = "用户名", example = "testuser")
    private String username;

    @ToString.Exclude
    @NotBlank(message = "密码不能为空")
    @Size(min = 8, max = 32, message = "密码长度必须为8~32个字符")
    @Schema(description  = "用户密码", accessMode = Schema.AccessMode.WRITE_ONLY)
    private String password;

}
