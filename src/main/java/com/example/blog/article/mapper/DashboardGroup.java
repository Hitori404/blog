package com.example.blog.article.mapper;

/**
 * 文章按直接归属分组的统计结果。
 *
 * @param categoryId 分类标识，未分类为 null
 * @param total 该分类直接包含的文章数量
 * @param starred 其中已加星标的文章数量
 */
public record DashboardGroup(Long categoryId, long total, long starred) {
}
