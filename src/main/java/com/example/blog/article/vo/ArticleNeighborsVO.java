package com.example.blog.article.vo;

/**
 * 与公开列表使用同一顺序的相邻文章。
 * @param previous 较新的公开文章，已到首篇时为空
 * @param next 较早的公开文章，已到末篇时为空
 */
public record ArticleNeighborsVO(PublishedArticleSummaryVO previous, PublishedArticleSummaryVO next) {
}
