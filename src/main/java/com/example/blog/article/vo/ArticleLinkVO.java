package com.example.blog.article.vo;

/**
 * 文章间跳转与悬停预览，仅取自已发布快照。
 *
 * @param id 文章标识
 * @param title 公开标题
 * @param summary 公开摘要，未填写时为空字符串
 */
public record ArticleLinkVO(long id, String title, String summary) {
}
