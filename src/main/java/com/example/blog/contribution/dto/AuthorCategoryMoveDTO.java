package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * @param previousId 页面读取到的文章原分类，未分类时显式传 null
 * @param targetId 要移入的直属子分类，不能指定其他目录
 */
public record AuthorCategoryMoveDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @JsonProperty(required = true) @Positive Long previousId,
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long targetId) {
}
