package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * 仅改变阅读范围，不发布当前草稿。
 *
 * @param version 当前文章的正整数版本号
 * @param privateArticle 必填，true 表示仅管理员和原投稿作者可读
 */
public record ArticlePrivacyDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) @NotNull Boolean privateArticle) {
}
