package com.example.blog.article.vo;

/**
 * 同一读取快照中的分类信息和文章列表。
 *
 * @param category 访客可浏览的分类
 * @param posts 按发布时间和文章标识倒序排列的公开文章
 */
public record PublicCategoryPageVO(PublicCategoryVO category, ArticlePageVO posts) {
}
