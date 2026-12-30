package com.example.blog.contribution.dto;

import com.example.blog.article.dto.OrganizationLongDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * @param version 管理员预览时的稿件版本
 * @param reason 仅作者和管理员可见的退回原因，最长 500 字符
 */
public record ReturnDTO(
        @JsonDeserialize(using = OrganizationLongDeserializer.class) @NotNull @Positive Long version,
        @NotBlank(message = "请填写修改意见") @Size(max = 500) String reason) {
}
