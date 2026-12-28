package com.example.blog.article.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 创建草稿，服务器分配标识和初始版本。
 *
 * @param title 文章标题，去除首尾空白后须有内容，最长 200 字符
 * @param summary 可选摘要，最长 500 字符，未填写时保存为空字符串
 * @param content Markdown 正文，最长 100000 字符，草稿可为空
 */
public record ArticleCreateDTO(
        @NotBlank(message = "请填写文章标题") @Size(max = 200, message = "标题不能超过 200 字符") String title,
        @Size(max = 500, message = "摘要不能超过 500 字符") String summary,
        @Size(max = 100_000, message = "正文不能超过 100000 字符") String content) {
    /** 校验前去除全角空格等 Unicode 空白，避免只含空白的标题通过校验。 */
    public ArticleCreateDTO {
        title = title == null ? null : title.strip();
    }
}
