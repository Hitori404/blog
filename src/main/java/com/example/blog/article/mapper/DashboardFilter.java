package com.example.blog.article.mapper;

import java.util.List;

/**
 * 供计数、分页和跨页全选共用的查询条件。
 *
 * @param scope 后台范围
 * @param status 发布状态
 * @param pattern 已转义的包含匹配表达式，空值不限制
 * @param categoryIds 所选分类及后代标识，空列表表示未指定分类范围
 */
public record DashboardFilter(String scope, String status, String pattern, List<Long> categoryIds) {
}
