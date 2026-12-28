package com.example.blog.article.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 完整替换草稿，发布内容保持不变。
 *
 * @param title 文章标题，去除首尾空白后须有内容，最长 200 字符
 * @param summary 可选摘要，最长 500 字符，未填写时保存为空字符串
 * @param content Markdown 正文，最长 100000 字符，草稿可为空
 * @param version 编辑开始时取得的正整数版本号
 */
public record ArticleUpdateDTO(
        @NotBlank(message = "请填写文章标题") @Size(max = 200, message = "标题不能超过 200 字符") String title,
        @Size(max = 500, message = "摘要不能超过 500 字符") String summary,
        @Size(max = 100_000, message = "正文不能超过 100000 字符") String content,
        @NotNull(message = "缺少版本号") @Positive(message = "版本号必须为正整数") Long version) {
    /** 与创建时保持一致，按去除 Unicode 空白后的标题校验。 */
    public ArticleUpdateDTO {
        title = title == null ? null : title.strip();
    }
}
