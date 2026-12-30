package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationBooleanDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;

/** @param enabled 是否启用该作者，禁用时撤销访问令牌 */
public record AuthorEnabledDTO(
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) @NotNull Boolean enabled) {
}
