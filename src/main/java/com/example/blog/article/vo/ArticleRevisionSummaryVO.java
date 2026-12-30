package com.example.blog.article.vo;

import java.time.LocalDateTime;

/**
 * 后台版本选择项，不加载正文。
 * @param version 该文章内递增的版本号
 * @param savedAt 写入该版本的本地时间
 */
public record ArticleRevisionSummaryVO(long version, LocalDateTime savedAt) {
}
