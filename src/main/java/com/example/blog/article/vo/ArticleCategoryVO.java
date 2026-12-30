package com.example.blog.article.vo;

/**
 * 文章卡片及详情页的公开分类入口。
 *
 * @param articleId 已发布文章标识
 * @param id 分类标识
 * @param name 分类名称
 */
public record ArticleCategoryVO(long articleId, long id, String name) {
}
