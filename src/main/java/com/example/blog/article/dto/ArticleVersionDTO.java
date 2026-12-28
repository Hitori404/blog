package com.example.blog.article.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 发布、撤回或删除时校验操作对应的草稿版本。
 *
 * @param version 后台读取到的正整数版本号
 */
public record ArticleVersionDTO(
        @NotNull(message = "缺少版本号") @Positive(message = "版本号必须为正整数") Long version) {
}
