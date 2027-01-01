package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 批量删除待审原稿。
 * @param items 当前页选中的待审稿件，1 至 30 篇，标识不可重复
 */
public record BatchDeleteSubmissionDTO(
        @NotEmpty @Size(max = 30) List<@NotNull @Valid Item> items) {
    /**
     * @param id 投稿标识
     * @param version 选中时的稿件版本
     */
    public record Item(
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long id,
            @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version) {
    }
}
