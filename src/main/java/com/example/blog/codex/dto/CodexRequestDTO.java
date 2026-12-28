package com.example.blog.codex.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 编辑器显式提交的写作素材。
 * @param content 非空正文或选区，长度按 UTF-16 代码单元计算，与浏览器一致
 */
public record CodexRequestDTO(
        @NotBlank(message = "请先填写正文")
        @Size(max = MAX_LENGTH, message = "单次最多处理 32000 个字符，请选取部分内容")
        String content) {

    /** 限制单次请求的正文长度。 */
    public static final int MAX_LENGTH = 32_000;
}
