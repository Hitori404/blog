package com.example.blog.article.vo;

import java.util.Map;

/**
 * 侧边栏统计，独立于关键词、状态和页码。
 *
 * @param total 文章总数
 * @param starred 星标文章总数
 * @param unclassified 未分类文章总数
 * @param categories 各分类及其全部后代的合计篇数，未列出的分类为零
 */
public record DashboardCountsVO(long total, long starred, long unclassified, Map<Long, Long> categories) {
    /** 统计快照对外只读。 */
    public DashboardCountsVO {
        categories = Map.copyOf(categories);
    }
}
