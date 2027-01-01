package com.example.blog.article.vo;

import java.time.LocalDateTime;

/**
 * 管理员当前草稿详情。
 *
 * @param id 文章标识
 * @param title 草稿标题
 * @param summary 摘要，无摘要时为空字符串
 * @param content Markdown 正文
 * @param version 当前草稿版本号，从 1 递增
 * @param createdAt 首次创建时间
 * @param updatedAt 最近一次保存、发布或撤回的时间
 * @param publishedAt 最近一次发布时间，无快照时为 null
 * @param published 是否有发布快照，包括私密发布
 * @param modified 是否在发布后保存了新版本，未发布时为 false
 * @param categoryId 所属后台分类，未分类时为 null
 * @param starred 是否已加星标
 * @param privateArticle 是否限制发布后的阅读范围
 * @param categoryHidden 分类或其任一上级是否未公开
 * @param legacyPublic 是否仅旧快照保留公开访问
 */
public record ArticleVO(
        long id,
        String title,
        String summary,
        String content,
        long version,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime publishedAt,
        boolean published,
        boolean modified,
        Long categoryId,
        boolean starred,
        boolean privateArticle,
        boolean categoryHidden,
        boolean legacyPublic) {
}
