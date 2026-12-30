package com.example.blog.article.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 完整修改分类名称与位置。
 *
 * @param name 同级唯一的非空名称，最多 50 字符
 * @param parentId 目标父分类标识，显式 null 表示顶层
 * @param version 编辑前的分类版本
 * @param visible 是否向访客公开，省略或 null 时保持原值
 */
public record CategoryUpdateDTO(
        @NotBlank(message = "请填写分类名称") @Size(max = 50, message = "分类名称不能超过 50 字符") String name,
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @JsonProperty(required = true) @Positive(message = "父分类标识无效") Long parentId,
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @NotNull(message = "缺少分类版本") @Positive(message = "分类版本无效") Long version,
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) Boolean visible) {
    /** 在校验和检查重名前清理首尾空白。 */
    public CategoryUpdateDTO {
        name = name == null ? null : name.strip();
    }

    /** 仅调整名称与层级时保留原有公开状态。 */
    public CategoryUpdateDTO(String name, Long parentId, Long version) {
        this(name, parentId, version, null);
    }
}
