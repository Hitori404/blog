package com.example.blog.contribution.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 由管理员分配的作者账号。
 * @param username 小写字母开头的登录名，保留 admin
 * @param displayName 公开署名，最多 40 字符
 * @param password 初始密码，至少 10 字符，UTF-8 最多 72 字节
 */
public record AuthorCreateDTO(
        @NotBlank @Pattern(regexp = "(?!admin$)[a-z][a-z0-9_-]{2,31}", message = "请填写有效的作者账号，admin 为保留名")
        String username,
        @NotBlank(message = "请填写公开署名") @Size(max = 40) String displayName,
        @NotBlank @Size(min = 10, max = 72, message = "密码至少 10 个字符，最多 72 字节") String password) {
    /** 署名去除首尾空白。 */
    public AuthorCreateDTO {
        displayName = displayName == null ? null : displayName.strip();
    }

    /** 禁止记录初始密码。 */
    @Override
    public String toString() {
        return "AuthorCreateDTO[username=" + username + "]";
    }
}
