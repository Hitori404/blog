package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 仅按管理员显式勾选的标识导出草稿。
 *
 * @param ids 1 至 30 个不重复的正整数标识
 */
public record MarkdownExportDTO(
        @NotEmpty(message = "请先选择文章") @Size(max = 30, message = "每批最多导出 30 篇")
        @JsonDeserialize(contentUsing = OrganizationLongDeserializer.class)
        List<@NotNull @Positive Long> ids) {
}
