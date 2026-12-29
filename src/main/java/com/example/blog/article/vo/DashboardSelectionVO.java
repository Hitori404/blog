package com.example.blog.article.vo;

/**
 * 全选时记录的移动依据，提交时必须携带原归属。
 *
 * @param id 草稿标识
 * @param categoryId 原分类标识，未分类为 null
 */
public record DashboardSelectionVO(long id, Long categoryId) {
}
