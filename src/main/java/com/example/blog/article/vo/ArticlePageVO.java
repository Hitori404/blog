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
 * @param previousCursor 上一页的定位边界，没有上一页或没有结果时为 null
 * @param nextCursor 下一页的定位边界，没有下一页或没有结果时为 null
 */
public record ArticlePageVO(
        List<PublishedArticleSummaryVO> items,
        long total,
        int page,
        int pageSize,
        int totalPages,
        String previousCursor,
        String nextCursor) {
    /** 防止调用方修改共享的分页结果。 */
    public ArticlePageVO {
        items = List.copyOf(items);
    }

    /** 保留只使用页码的构造入口，未指定游标时链接仍按页码定位。 */
    public ArticlePageVO(List<PublishedArticleSummaryVO> items, long total, int page, int pageSize, int totalPages) {
        this(items, total, page, pageSize, totalPages, null, null);
    }
}
