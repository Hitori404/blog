package com.example.blog.article.vo;

import java.util.List;

/**
 * 同一只读事务中的公开阅读页数据。
 *
 * @param post 当前发布快照
 * @param neighbors 上下篇入口
 * @param shelf 公开书架
 * @param categoryPath 从顶层到直属分类的入口，未分类或所属分支未公开时为空
 * @param mentions 正文提到的其他公开文章
 * @param backlinks 引用本文的其他公开文章
 * @param html 已转义用户输入的正文 HTML
 */
public record ReaderPageVO(PublishedArticleVO post, ArticleNeighborsVO neighbors, List<ShelfCategoryVO> shelf,
                           List<ArticleCategoryVO> categoryPath, List<ArticleLinkVO> mentions,
                           List<ArticleLinkVO> backlinks, String html) {
}
