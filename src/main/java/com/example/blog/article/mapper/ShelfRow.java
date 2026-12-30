package com.example.blog.article.mapper;

/**
 * 公开书架按分类和发布时间排序的查询行。
 *
 * @param id 公开分类标识
 * @param parentId 公开父分类标识，顶层为空
 * @param name 分类名
 * @param articleId 直属已发布文章标识，分类无直属文章时为空
 * @param title 公开标题，分类无直属文章时为空
 */
public record ShelfRow(long id, Long parentId, String name, Long articleId, String title) {
}
