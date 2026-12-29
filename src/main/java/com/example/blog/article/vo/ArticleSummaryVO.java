package com.example.blog.article.vo;

import java.time.LocalDateTime;

/**
 * 管理员当前草稿列表项，不加载正文。
 *
 * @param id 文章标识
 * @param title 草稿标题
 * @param summary 摘要，无摘要时为空字符串
 * @param version 当前草稿版本号，从 1 递增
 * @param createdAt 首次创建时间
 * @param updatedAt 最近一次保存、发布或撤回的时间
 * @param publishedAt 最近一次发布时间，无快照时为 null
 * @param published 是否有公开快照
 * @param modified 是否在发布后保存了新版本，未发布时为 false
 * @param categoryId 所属后台分类，未分类时为 null
 * @param starred 是否已加星标
 */
public record ArticleSummaryVO(
        long id,
        String title,
        String summary,
        long version,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime publishedAt,
        boolean published,
        boolean modified,
        Long categoryId,
        boolean starred) {
}
