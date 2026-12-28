package com.example.blog.article.vo;

import java.time.LocalDateTime;

/**
 * 访客可见的发布快照列表项，不加载正文。
 *
 * @param id 文章标识
 * @param title 发布标题
 * @param summary 摘要，无摘要时为空字符串
 * @param publishedAt 最近一次发布时间
 */
public record PublishedArticleSummaryVO(
        long id,
        String title,
        String summary,
        LocalDateTime publishedAt) {
}
