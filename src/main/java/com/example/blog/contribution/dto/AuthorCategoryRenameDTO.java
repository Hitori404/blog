package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * @param name 仅允许单级分类名称，最多 50 字符
 * @param version 读取到的分类版本，防止覆盖其他窗口的修改
 */
public record AuthorCategoryRenameDTO(
        @NotBlank @Size(max = 50) @Pattern(regexp = AuthorCategoryCreateDTO.NAME_PATTERN) String name,
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version) {
    /** 与创建时使用相同的名称规范。 */
    public AuthorCategoryRenameDTO {
        name = name == null ? null : name.strip();
    }
}
