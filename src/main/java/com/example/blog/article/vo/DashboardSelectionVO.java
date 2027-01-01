package com.example.blog.article.vo;

/**
 * 全选时记录原归属和草稿版本，分别供移动与删除操作校验。
 *
 * @param id 草稿标识
 * @param categoryId 原分类标识，未分类为 null
 * @param version 草稿版本，从 1 开始
 */
public record DashboardSelectionVO(long id, Long categoryId, long version) {
}
