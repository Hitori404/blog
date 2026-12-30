package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotNull;

/**
 * 设置后台星标。
 *
 * @param starred true 添加星标，false 取消星标，不能为空
 */
public record ArticleStarDTO(
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class)
        @NotNull(message = "缺少星标状态") Boolean starred) {
}
