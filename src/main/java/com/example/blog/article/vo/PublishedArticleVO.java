package com.example.blog.article.vo;

import java.time.LocalDateTime;

/**
 * 当前读者获准阅读的发布快照详情。
 *
 * @param id 文章标识
 * @param title 发布标题
 * @param summary 摘要，无摘要时为空字符串
 * @param content Markdown 正文
 * @param publishedAt 最近一次发布时间
 * @param privateArticle 是否仅管理员和原投稿作者可读
 */
public record PublishedArticleVO(
        long id,
        String title,
        String summary,
        String content,
        LocalDateTime publishedAt,
        boolean privateArticle) {
    /** 保留原有公开快照的构造方式。 */
    public PublishedArticleVO(long id, String title, String summary, String content, LocalDateTime publishedAt) {
        this(id, title, summary, content, publishedAt, false);
    }
}
