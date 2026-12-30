package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 送审时可按名称指定直属子分类，不能提供父分类或发布权限。
 * @param version 当前正整数稿件版本
 * @param categoryName 可选的单级分类名，留空沿用普通投稿流程
 */
public record SubmissionSubmitDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
        @Size(max = 50) @Pattern(regexp = AuthorCategoryCreateDTO.NAME_PATTERN) String categoryName) {
    /** 同表单去除首尾空白，空名称不创建分类。 */
    public SubmissionSubmitDTO {
        categoryName = categoryName == null || categoryName.isBlank() ? null : categoryName.strip();
    }
}
