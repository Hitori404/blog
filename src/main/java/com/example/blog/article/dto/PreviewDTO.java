package com.example.blog.article.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 编辑器预览输入。
 * @param content Markdown 文本，允许空串，长度上限与文章相同
 */
public record PreviewDTO(@NotNull @Size(max = 100_000) String content) {
}
