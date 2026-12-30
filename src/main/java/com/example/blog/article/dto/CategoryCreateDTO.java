package com.example.blog.article.dto;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 新建后台分类。
 *
 * @param name 去除首尾空白后的非空名称，最多 50 字符
 * @param parentId 可选父分类标识，null 表示顶层
 * @param visible 是否向访客公开，省略或 null 时默认关闭
 */
public record CategoryCreateDTO(
        @NotBlank(message = "请填写分类名称") @Size(max = 50, message = "分类名称不能超过 50 字符") String name,
        @JsonDeserialize(using = OrganizationLongDeserializer.class)
        @Positive(message = "父分类标识无效") Long parentId,
        @JsonDeserialize(using = OrganizationBooleanDeserializer.class) Boolean visible) {
    /** 在校验和检查重名前清理首尾空白。 */
    public CategoryCreateDTO {
        name = name == null ? null : name.strip();
        visible = Boolean.TRUE.equals(visible);
    }

    /** 未指定公开状态时保留私有分类的创建方式。 */
    public CategoryCreateDTO(String name, Long parentId) {
        this(name, parentId, false);
    }
}
