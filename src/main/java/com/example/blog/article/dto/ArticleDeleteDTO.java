package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;

/**
 * 按勾选时的版本永久删除文章，禁止按提交时的查询条件重新展开范围。
 *
 * @param articles 非空的待删除文章列表，文章标识不能重复
 */
public record ArticleDeleteDTO(
        @NotEmpty(message = "请先选择文章") List<@NotNull @Valid Target> articles) {
    /**
     * 一篇待删除文章。
     *
     * @param id 文章标识，必须为正整数
     * @param version 选择时的草稿版本，从 1 开始
     */
    public record Target(
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long id,
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version) {
    }
}
