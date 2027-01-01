package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationBooleanDeserializer;
import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量审核通过，按请求顺序发布。
 * @param items 当前页选中的待审稿件，1 至 30 篇，标识不可重复
 */
public record BatchPublishDTO(
        @NotEmpty @Size(max = 30) List<@NotNull @Valid Item> items) {
    /**
     * @param id 投稿标识
     * @param version 选中时的稿件版本
     * @param categoryId 管理员为此稿选择的分类，显式 null 表示未分类
     * @param privateArticle 此稿是否私密发布，缺省时公开
     */
    public record Item(
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long id,
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
            @JsonDeserialize(using = OrganizationLongDeserializer.class)
            @JsonProperty(required = true) @Positive Long categoryId,
            @JsonDeserialize(using = OrganizationBooleanDeserializer.class) Boolean privateArticle) {
    }
}
