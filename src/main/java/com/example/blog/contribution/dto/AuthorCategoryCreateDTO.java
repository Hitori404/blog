package com.example.blog.contribution.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** @param name 单级分类名，去除首尾空白后为 1 至 50 个字符。 */
public record AuthorCategoryCreateDTO(
        @NotBlank @Size(max = 50) @Pattern(regexp = NAME_PATTERN) String name) {
    /** 禁止控制字符和路径分隔符，保证管理页展示的层级与实际归属一致。 */
    static final String NAME_PATTERN = "[^/\\\\\\p{Cntrl}]+";

    /** 与后台的同级重名校验一致。 */
    public AuthorCategoryCreateDTO {
        name = name == null ? null : name.strip();
    }
}
