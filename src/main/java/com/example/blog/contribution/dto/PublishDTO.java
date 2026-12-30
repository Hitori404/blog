package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * @param version 管理员预览时的稿件版本
 * @param categoryId 由管理员选定的分类，允许未分类
 */
public record PublishDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @Positive Long categoryId) {
}
