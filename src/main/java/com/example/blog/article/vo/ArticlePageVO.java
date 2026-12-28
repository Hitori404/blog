package com.example.blog.article.vo;

import java.util.List;

/**
 * 公开文章分页结果，按发布时间、文章标识倒序排列。
 *
 * @param items 当前页的公开文章，越界时为空列表
 * @param total 匹配的已发布文章总数
 * @param page 请求的页码，从 1 开始
 * @param pageSize 每页条数，取值 1 至 100
 * @param totalPages 总页数，无匹配文章时为 0
 */
public record ArticlePageVO(
        List<PublishedArticleSummaryVO> items,
        long total,
        int page,
        int pageSize,
        int totalPages) {
}
