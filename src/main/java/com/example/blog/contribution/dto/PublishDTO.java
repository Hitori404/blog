package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationBooleanDeserializer;
import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * @param version 管理员预览时的稿件版本
 * @param categoryId 由管理员选定的分类，允许未分类
 * @param privateArticle 是否仅管理员和原作者可读，缺省时公开
 */
public record PublishDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @Positive Long categoryId,
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) Boolean privateArticle) {
    /** 保留只传入稿件版本和分类时的公开发布行为。 */
    public PublishDTO(Long version, Long categoryId) {
        this(version, categoryId, false);
    }
}
