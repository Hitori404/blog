package com.example.blog.article.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;

/**
 * 原子移动一批文章。
 *
 * @param articles 非空的文章和原分类列表
 * @param targetId 目标分类标识，显式 null 表示移回未分类
 */
public record ArticleMoveDTO(
        @NotEmpty(message = "请先选择文章") List<@NotNull @Valid Source> articles,
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @JsonProperty(required = true) @Positive(message = "目标分类无效") Long targetId) {
    /**
     * 移动前读到的归属，用于防止覆盖其他窗口的操作。
     *
     * @param id 文章标识
     * @param categoryId 原分类标识，未分类时为 null
     */
    public record Source(
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long id,
            @JsonDeserialize(using = OrganizationLongDeserializer.class)
            @JsonProperty(required = true) @Positive Long categoryId) {
    }
}
