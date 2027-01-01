package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 创建草稿，服务器分配标识和初始版本。
 *
 * @param title 文章标题，去除首尾空白后须有内容，最长 200 字符
 * @param summary 可选摘要，最长 500 字符，未填写时保存为空字符串
 * @param content Markdown 正文，最长 100000 字符，草稿可为空
 * @param categoryId 可选的后台分类标识，未指定时归入未分类
 * @param privateArticle 是否私密发布，未指定时沿用公开发布
 */
public record ArticleCreateDTO(
        @NotBlank(message = "请填写文章标题") @Size(max = 200, message = "标题不能超过 200 字符") String title,
        @Size(max = 500, message = "摘要不能超过 500 字符") String summary,
        @Size(max = 100_000, message = "正文不能超过 100000 字符") String content,
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @Positive(message = "分类标识无效") Long categoryId,
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) Boolean privateArticle) {
    /** 按原有方式指定分类，首次发布时默认公开。 */
    public ArticleCreateDTO(String title, String summary, String content, Long categoryId) {
        this(title, summary, content, categoryId, false);
    }

    /** 按原有方式创建未分类草稿。 */
    public ArticleCreateDTO(String title, String summary, String content) {
        this(title, summary, content, null);
    }

    /** 校验前去除全角空格等 Unicode 空白，避免只含空白的标题通过校验。 */
    public ArticleCreateDTO {
        title = title == null ? null : title.strip();
    }
}
